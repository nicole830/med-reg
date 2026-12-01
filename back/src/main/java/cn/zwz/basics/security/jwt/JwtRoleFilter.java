package cn.zwz.basics.security.jwt;

import cn.zwz.basics.parameter.ZwzLoginProperties;
import cn.zwz.basics.utils.ResponseUtil;
import cn.zwz.basics.utils.SecurityUtil;
import cn.zwz.data.entity.User;
import cn.zwz.data.utils.ZwzNullUtils;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;

/**
 * JWT 认证过滤器
 *
 * 与旧实现（UUID + Redis 反查）的区别：
 * 1. 不再从 Redis 读 token → 用户，改为验签 + 解析 claims（access 层无状态）
 * 2. 仍每次校验"用户是否存在、是否禁用"，以及 claims 里的 ver 与库中 token_version
 *    是否一致——这是"签发后仍可即时收回"的落点，不可省。
 * 3. 去掉在 Filter 里刷 Redis TTL 的写操作，token 生命周期由 exp 决定。
 */
@Slf4j
public class JwtRoleFilter extends BasicAuthenticationFilter {

    private final SecurityUtil securityUtil;

    private final StringRedisTemplate stringRedisTemplate;

    private final ZwzLoginProperties zwzLoginProperties;

    private final JwtUtil jwtUtil;

    private static final boolean RESPONSE_FAIL_FLAG = false;

    private static final int RESPONSE_NO_ROLE_CODE = 401;

    public JwtRoleFilter(AuthenticationManager manager, ZwzLoginProperties loginProperties,
                         StringRedisTemplate redis, SecurityUtil securityUtil, JwtUtil jwtUtil) {
        super(manager);
        this.stringRedisTemplate = redis;
        this.securityUtil = securityUtil;
        this.zwzLoginProperties = loginProperties;
        this.jwtUtil = jwtUtil;
    }

    /**
     * 默认构造器（保留，供框架兜底）
     */
    public JwtRoleFilter(AuthenticationManager manager, AuthenticationEntryPoint point) {
        super(manager, point);
        this.stringRedisTemplate = null;
        this.securityUtil = null;
        this.zwzLoginProperties = null;
        this.jwtUtil = null;
    }

    private void writeUnauthorized(HttpServletResponse response, String message) {
        ResponseUtil.out(response, ResponseUtil.resultMap(RESPONSE_FAIL_FLAG, RESPONSE_NO_ROLE_CODE, message));
    }

    /**
     * 校验并构建 Authentication。任何一步不通过都返回 null（401 已写出）。
     */
    private UsernamePasswordAuthenticationToken getAuthentication(String token, HttpServletResponse response) {
        Claims claims;
        try {
            // 验签 + 过期校验；alg=none / 篡改载荷 / 换算法都会抛 JwtException
            claims = jwtUtil.parse(token);
        } catch (JwtException | IllegalArgumentException e) {
            log.warn("JWT 校验失败：{}", e.getMessage());
            writeUnauthorized(response, "登录状态失效，需要重登！");
            return null;
        }
        String userName = claims.getSubject();
        if (ZwzNullUtils.isNull(userName)) {
            writeUnauthorized(response, "登录状态失效，需要重登！");
            return null;
        }
        // 用户是否仍存在且未禁用：禁用/删除后即使签名有效也不能继续访问
        User dbUser = securityUtil.getUserByUsername(userName);
        if (dbUser == null || dbUser.getStatus() == null || dbUser.getStatus() != 0) {
            stringRedisTemplate.delete(ZwzLoginProperties.USER_TOKEN_PRE + userName);
            writeUnauthorized(response, "账号已被禁用或不存在，请重新登录");
            return null;
        }
        // 版本号比对：改密/重置密码后 token_version+1，旧 token 立即失效
        int tokenVersion = jwtUtil.getVersion(claims);
        int dbVersion = dbUser.getTokenVersion() == null ? 0 : dbUser.getTokenVersion();
        if (tokenVersion != dbVersion) {
            writeUnauthorized(response, "登录状态已失效，请重新登录");
            return null;
        }
        // 权限仍每次从缓存重建（JWT 刻意不放角色/菜单），保证改角色即时生效
        List<GrantedAuthority> permissionList = securityUtil.getCurrUserPerms(userName);
        org.springframework.security.core.userdetails.User principal =
                new org.springframework.security.core.userdetails.User(userName, "", permissionList);
        return new UsernamePasswordAuthenticationToken(principal, null, permissionList);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String tokenHeader = request.getHeader(ZwzLoginProperties.HTTP_HEADER);
        if (ZwzNullUtils.isNull(tokenHeader)) {
            tokenHeader = request.getParameter(ZwzLoginProperties.HTTP_HEADER);
        }
        if (ZwzNullUtils.isNull(tokenHeader)) {
            chain.doFilter(request, response);
            return;
        }
        try {
            UsernamePasswordAuthenticationToken token = getAuthentication(tokenHeader, response);
            if (token == null) {
                // 401 已写出，不再放行
                return;
            }
            SecurityContextHolder.getContext().setAuthentication(token);
        } catch (Exception e) {
            log.warn("JWT 认证过滤异常：{}", e.getMessage());
        }
        chain.doFilter(request, response);
    }
}
