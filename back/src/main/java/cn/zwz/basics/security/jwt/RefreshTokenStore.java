package cn.zwz.basics.security.jwt;

import com.google.gson.Gson;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/**
 * refresh token 存储（有状态、可撤销）
 *
 * key 设计：
 *   ZWZ_REFRESH:<refresh>        → JSON{username, ver, saveLogin}，TTL 1 天 / 7 天
 *   ZWZ_USER_REFRESH:<username>  → 该用户当前的 refresh，用于单点登录与"踢人下线"
 *   ZWZ_REFRESH_GRACE:<old>      → 新 refresh，TTL 10 秒，用于多标签页并发刷新的宽限
 */
@Slf4j
@Component
public class RefreshTokenStore {

    public static final String REFRESH_PRE = "ZWZ_REFRESH:";

    public static final String USER_REFRESH_PRE = "ZWZ_USER_REFRESH:";

    public static final String GRACE_PRE = "ZWZ_REFRESH_GRACE:";

    /** 复用宽限窗口：多标签页几乎同时刷新时，旧 refresh 在 10 秒内仍可换到同一个新 refresh */
    private static final long GRACE_SECONDS = 10L;

    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired
    private StringRedisTemplate redisTemplate;

    private final Gson gson = new Gson();

    @Value("${jwt.refresh-ttl-hours:24}")
    private long refreshTtlHours;

    @Value("${jwt.save-login-refresh-ttl-days:7}")
    private long saveLoginRefreshTtlDays;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RefreshInfo {
        private String username;
        private Integer ver;
        private Boolean saveLogin;
    }

    public long ttlSeconds(boolean saveLogin) {
        return saveLogin ? TimeUnit.DAYS.toSeconds(saveLoginRefreshTtlDays) : TimeUnit.HOURS.toSeconds(refreshTtlHours);
    }

    /**
     * 生成 refresh（128 bit 随机，不透明串，不携带任何用户信息）
     */
    public String create(String username, int ver, boolean saveLogin) {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        RefreshInfo info = new RefreshInfo(username, ver, saveLogin);
        redisTemplate.opsForValue().set(REFRESH_PRE + token, gson.toJson(info), ttlSeconds(saveLogin), TimeUnit.SECONDS);
        redisTemplate.opsForValue().set(USER_REFRESH_PRE + username, token, ttlSeconds(saveLogin), TimeUnit.SECONDS);
        return token;
    }

    public RefreshInfo get(String token) {
        if (token == null || token.isEmpty()) {
            return null;
        }
        String json = redisTemplate.opsForValue().get(REFRESH_PRE + token);
        if (json == null) {
            return null;
        }
        try {
            return gson.fromJson(json, RefreshInfo.class);
        } catch (Exception e) {
            log.warn("refresh 反序列化失败：{}", e.getMessage());
            return null;
        }
    }

    public void revoke(String token) {
        if (token == null || token.isEmpty()) {
            return;
        }
        RefreshInfo info = get(token);
        redisTemplate.delete(REFRESH_PRE + token);
        if (info != null && info.getUsername() != null) {
            String current = redisTemplate.opsForValue().get(USER_REFRESH_PRE + info.getUsername());
            if (token.equals(current)) {
                redisTemplate.delete(USER_REFRESH_PRE + info.getUsername());
            }
        }
    }

    /**
     * 撤销该用户所有 refresh（禁用/删除/改密/单点登录踢人时调用）
     */
    public void revokeByUsername(String username) {
        if (username == null || username.isEmpty()) {
            return;
        }
        String current = redisTemplate.opsForValue().get(USER_REFRESH_PRE + username);
        if (current != null) {
            redisTemplate.delete(REFRESH_PRE + current);
            redisTemplate.delete(USER_REFRESH_PRE + username);
        }
    }

    /**
     * 旧 refresh 用过后登记宽限：10 秒内再用旧 token 能拿到同一个新 token，避免多标签页互相踢
     */
    public void putGrace(String oldToken, String newToken) {
        redisTemplate.opsForValue().set(GRACE_PRE + oldToken, newToken, GRACE_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * 读宽限：返回同一批签发的新 refresh；返回 null 表示没有宽限记录（按重放处理）
     */
    public String readGrace(String oldToken) {
        return redisTemplate.opsForValue().get(GRACE_PRE + oldToken);
    }
}
