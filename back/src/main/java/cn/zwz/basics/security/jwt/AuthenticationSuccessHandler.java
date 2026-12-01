package cn.zwz.basics.security.jwt;

import cn.zwz.basics.log.SystemLog;
import cn.zwz.basics.log.LogType;
import cn.zwz.basics.security.controller.TokenController;
import cn.zwz.basics.utils.ResponseUtil;
import cn.zwz.basics.parameter.ZwzLoginProperties;
import cn.hutool.core.util.StrUtil;
import cn.zwz.data.entity.User;
import cn.zwz.data.service.IUserService;
import cn.zwz.data.utils.ZwzNullUtils;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.swagger.annotations.ApiOperation;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * 登录成功处理类
 *
 * 改造点：token 由 UUID 换为 JWT（sub + ver + exp），同时签发 refresh：
 *   - access 走 body，放前端内存/localStorage（短时效）
 *   - refresh 走 httpOnly Cookie（长时效、可撤销、XSS 拿不到）
 * @author 郑为中
 */
@Slf4j
@Component
public class AuthenticationSuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    @Autowired
    private ZwzLoginProperties tokenProperties;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private IUserService iUserService;

    @Autowired
    private RefreshTokenStore refreshTokenStore;

    @Value("${jwt.cookie-secure:false}")
    private boolean cookieSecure;

    private static final boolean RESPONSE_SUCCESS_FLAG = true;

    private static final int RESPONSE_SUCCESS_CODE = 200;

    @Override
    @ApiOperation(value = "登陆成功回调")
    @SystemLog(about = "登录系统", type = LogType.LOGIN)
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response, Authentication ac) throws IOException, ServletException {
        String saveLogin = request.getParameter(ZwzLoginProperties.SAVE_LOGIN_PRE);
        Boolean saveLoginFlag = false;
        if(!ZwzNullUtils.isNull(saveLogin) && Objects.equals(saveLogin,"true")){
            saveLoginFlag = true;
        }
        String username = ((UserDetails)ac.getPrincipal()).getUsername();
        // 登录成功要把失败计数和锁定标记清干净，否则历史错误会带到下一次登录
        clearLoginFail(username);
        String submittedAccount = request.getParameter(ZwzLoginProperties.LOGIN_ACCOUNT_PARAM);
        if(!ZwzNullUtils.isNull(submittedAccount) && !Objects.equals(submittedAccount.trim(), username)){
            clearLoginFail(submittedAccount.trim());
        }
        // 取用户当前 token 版本号签进 JWT：后续改密/禁用 +1，旧 token 立即失效
        int tokenVersion = 0;
        User dbUser = iUserService.getOne(new QueryWrapper<User>().eq("username", username), false);
        if(dbUser != null && dbUser.getTokenVersion() != null){
            tokenVersion = dbUser.getTokenVersion();
        }
        // 单点登录：先踢掉该用户旧的 refresh，再发新的（旧 access 会在 exp 后自然失效）
        if(tokenProperties.getSsoFlag()){
            refreshTokenStore.revokeByUsername(username);
        }
        // access 恒定短时效，"自动登录"只延长 refresh（否则等于发 7 天不可撤销的 JWT）
        String accessToken = jwtUtil.create(username, tokenVersion);
        String refreshToken = refreshTokenStore.create(username, tokenVersion, saveLoginFlag);
        // 只保留正向 key：JWT 自带签名与过期，不再需要反向存 TokenUser
        long ttl = jwtUtil.getAccessTtlMinutes();
        TimeUnit unit = TimeUnit.MINUTES;
        redisTemplate.opsForValue().set(ZwzLoginProperties.USER_TOKEN_PRE + username, accessToken, ttl, unit);
        // refresh 走 httpOnly Cookie（浏览器），body 里也带一份供移动端/脚本使用
        ResponseCookie cookie = ResponseCookie.from(TokenController.REFRESH_COOKIE, refreshToken)
                .httpOnly(true)
                .secure(cookieSecure)
                .path("/zwz")
                .sameSite("Lax")
                .maxAge(Duration.ofSeconds(refreshTokenStore.ttlSeconds(saveLoginFlag)))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
        Map<String, Object> data = new HashMap<>(4);
        data.put("accessToken", accessToken);
        data.put("refreshToken", refreshToken);
        data.put("expiresIn", jwtUtil.getExpiresInSeconds());
        ResponseUtil.out(response, ResponseUtil.resultMap(RESPONSE_SUCCESS_FLAG, RESPONSE_SUCCESS_CODE, "登录成功", data));
    }

    private void clearLoginFail(String account) {
        if(ZwzNullUtils.isNull(account)){
            return;
        }
        redisTemplate.delete(ZwzLoginProperties.LOGIN_FAIL_TIMES_PRE + account);
        redisTemplate.delete(ZwzLoginProperties.LOGIN_DISABLE_PRE + account);
    }
}
