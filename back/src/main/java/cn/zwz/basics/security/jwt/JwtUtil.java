package cn.zwz.basics.security.jwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * JWT 签发与校验（HS256）
 *
 * 设计要点：
 * 1. 只放 sub（用户名）+ ver（用户 token 版本号）+ jti，不放角色/菜单：
 *    权限变更要即时生效，塞进 token 只能等过期。
 * 2. 密钥必须 >= 32 字节，否则 HS256 直接拒绝（jjwt 会抛 WeakKeyException）。
 * 3. 解析时显式指定签名 key，alg=none / 算法混淆一律抛 JwtException。
 */
@Component
public class JwtUtil {

    /** 自定义 claim：用户 token 版本号，改密/禁用时 +1 让旧 token 立即失效 */
    public static final String CLAIM_VERSION = "ver";

    private final SecretKey key;

    /** 普通登录有效期（分钟），默认 30；改造后固定 15，与 refresh 配合 */
    private final long accessTtlMinutes;

    public JwtUtil(@Value("${jwt.secret}") String secret,
                   @Value("${jwt.access-ttl-minutes:30}") long accessTtlMinutes) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("jwt.secret 长度必须 >= 32 字节（HS256 要求）");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessTtlMinutes = accessTtlMinutes;
    }

    public long getAccessTtlMinutes() {
        return accessTtlMinutes;
    }

    /**
     * 签发 access token
     *
     * 注意：有效期恒为 access-ttl-minutes（短），与"是否自动登录"无关。
     * 勾自动登录只延长 refresh 的寿命（见 RefreshTokenStore），
     * 否则勾一下"自动登录"就等于发了个 7 天不可撤销的 JWT，refresh 机制就失去意义了。
     *
     * @param username 用户名（sub）
     * @param version  用户当前 token 版本号
     */
    public String create(String username, int version) {
        long ttlMillis = TimeUnit.MINUTES.toMillis(accessTtlMinutes);
        Date now = new Date();
        return Jwts.builder()
                .setSubject(username)
                .claim(CLAIM_VERSION, version)
                .setId(UUID.randomUUID().toString().replace("-", ""))
                .setIssuedAt(now)
                .setExpiration(new Date(now.getTime() + ttlMillis))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    /**
     * 校验并解析，签名不合法 / 过期 / 算法不符一律抛 JwtException
     */
    public Claims parse(String token) throws JwtException {
        return Jwts.parserBuilder()
                .setSigningKey(key)
                .setAllowedClockSkewSeconds(30)
                .build()
                .parseClaimsJws(token)
                .getBody();
    }

    public int getVersion(Claims claims) {
        Object v = claims.get(CLAIM_VERSION);
        if (v == null) {
            return -1;
        }
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        try {
            return Integer.parseInt(v.toString());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public long getExpiresInSeconds() {
        return TimeUnit.MINUTES.toSeconds(accessTtlMinutes);
    }
}
