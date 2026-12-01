package cn.zwz.basics.security.controller;

import cn.zwz.basics.baseVo.Result;
import cn.zwz.basics.security.jwt.JwtUtil;
import cn.zwz.basics.security.jwt.RefreshTokenStore;
import cn.zwz.basics.utils.ResponseUtil;
import cn.zwz.data.entity.User;
import cn.zwz.data.service.IUserService;
import cn.zwz.data.utils.ZwzNullUtils;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * 令牌接口：刷新、登出
 *
 * refresh 的传递方式：
 *   1. 浏览器：httpOnly Cookie（ZWZ_REFRESH），XSS 拿不到
 *   2. 非浏览器客户端（移动端/脚本/回归测试）：header refreshToken 或表单参数 refreshToken
 * 两种都支持，是为了让"安全"与"可测试/可接入"不互相牺牲。
 */
@Slf4j
@Api(tags = "令牌接口")
@RestController
@RequestMapping("/zwz/token")
public class TokenController {

    public static final String REFRESH_COOKIE = "ZWZ_REFRESH";

    public static final String REFRESH_HEADER = "refreshToken";

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private RefreshTokenStore refreshTokenStore;

    @Autowired
    private IUserService iUserService;

    @Value("${jwt.cookie-secure:false}")
    private boolean cookieSecure;

    @Value("${jwt.allowed-origins:http://localhost:8080,http://127.0.0.1:8080,http://localhost:8082,http://127.0.0.1:8082}")
    private String allowedOrigins;

    private String readRefresh(HttpServletRequest request) {
        if (request.getCookies() != null) {
            for (Cookie c : request.getCookies()) {
                if (REFRESH_COOKIE.equals(c.getName()) && !ZwzNullUtils.isNull(c.getValue())) {
                    return c.getValue();
                }
            }
        }
        String header = request.getHeader(REFRESH_HEADER);
        if (!ZwzNullUtils.isNull(header)) {
            return header;
        }
        String param = request.getParameter(REFRESH_HEADER);
        return ZwzNullUtils.isNull(param) ? null : param;
    }

    /**
     * cookie 方式天然受 CSRF 影响，加一道 Origin 白名单：跨站请求直接拒
     */
    private boolean originAllowed(HttpServletRequest request) {
        String origin = request.getHeader("Origin");
        if (ZwzNullUtils.isNull(origin)) {
            return true;
        }
        for (String allowed : allowedOrigins.split(",")) {
            if (origin.equalsIgnoreCase(allowed.trim())) {
                return true;
            }
        }
        log.warn("refresh 请求来源不在白名单：{}", origin);
        return false;
    }

    private void writeRefreshCookie(HttpServletResponse response, String refresh, long ttlSeconds) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, refresh)
                .httpOnly(true)
                .secure(cookieSecure)
                .path("/zwz")
                .sameSite("Lax")
                .maxAge(Duration.ofSeconds(ttlSeconds))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearRefreshCookie(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, "")
                .httpOnly(true).secure(cookieSecure).path("/zwz").sameSite("Lax").maxAge(0).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    @ApiOperation(value = "刷新 access token")
    @RequestMapping(value = "/refresh", method = RequestMethod.POST)
    public void refresh(HttpServletRequest request, HttpServletResponse response) {
        if (!originAllowed(request)) {
            ResponseUtil.out(response, ResponseUtil.resultMap(false, 403, "请求来源不合法"));
            return;
        }
        String refresh = readRefresh(request);
        if (ZwzNullUtils.isNull(refresh)) {
            ResponseUtil.out(response, ResponseUtil.resultMap(false, 401, "缺少刷新凭证，请重新登录"));
            return;
        }
        // 1) 宽限命中：多标签页并发刷新，返回同一个新 refresh，避免互相踢下线
        String graced = refreshTokenStore.readGrace(refresh);
        if (!ZwzNullUtils.isNull(graced)) {
            RefreshTokenStore.RefreshInfo info = refreshTokenStore.get(graced);
            if (info != null) {
                String access = jwtUtil.create(info.getUsername(), info.getVer() == null ? 0 : info.getVer());
                ResponseUtil.out(response, ResponseUtil.resultMap(true, 200, "刷新成功", tokenBody(access, graced, info.getSaveLogin())));
                return;
            }
        }
        // 2) 普通刷新：校验存在性 + 用户状态 + 版本号，然后轮换
        RefreshTokenStore.RefreshInfo info = refreshTokenStore.get(refresh);
        if (info == null) {
            ResponseUtil.out(response, ResponseUtil.resultMap(false, 401, "刷新凭证已失效，请重新登录"));
            return;
        }
        User dbUser = iUserService.getOne(new QueryWrapper<User>().eq("username", info.getUsername()), false);
        if (dbUser == null || dbUser.getStatus() == null || dbUser.getStatus() != 0) {
            refreshTokenStore.revoke(refresh);
            ResponseUtil.out(response, ResponseUtil.resultMap(false, 401, "账号已被禁用或不存在，请重新登录"));
            return;
        }
        int dbVersion = dbUser.getTokenVersion() == null ? 0 : dbUser.getTokenVersion();
        if (info.getVer() == null || info.getVer() != dbVersion) {
            refreshTokenStore.revoke(refresh);
            ResponseUtil.out(response, ResponseUtil.resultMap(false, 401, "登录状态已失效，请重新登录"));
            return;
        }
        boolean saveLogin = Boolean.TRUE.equals(info.getSaveLogin());
        String access = jwtUtil.create(dbUser.getUsername(), dbVersion);
        String newRefresh = refreshTokenStore.create(dbUser.getUsername(), dbVersion, saveLogin);
        // 旧 token 立即失效，但留 10 秒宽限给并发刷新
        refreshTokenStore.putGrace(refresh, newRefresh);
        refreshTokenStore.revoke(refresh);
        writeRefreshCookie(response, newRefresh, refreshTokenStore.ttlSeconds(saveLogin));
        ResponseUtil.out(response, ResponseUtil.resultMap(true, 200, "刷新成功", tokenBody(access, newRefresh, saveLogin)));
    }

    @ApiOperation(value = "退出登录")
    @RequestMapping(value = "/logout", method = RequestMethod.POST)
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        String refresh = readRefresh(request);
        if (!ZwzNullUtils.isNull(refresh)) {
            refreshTokenStore.revoke(refresh);
        }
        clearRefreshCookie(response);
        ResponseUtil.out(response, ResponseUtil.resultMap(true, 200, "退出成功"));
    }

    private Map<String, Object> tokenBody(String access, String refresh, Boolean saveLogin) {
        Map<String, Object> data = new HashMap<>(4);
        data.put("accessToken", access);
        data.put("refreshToken", refresh);
        data.put("expiresIn", jwtUtil.getExpiresInSeconds());
        return data;
    }
}
