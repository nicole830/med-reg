package cn.zwz.basics.security.jwt;

import cn.zwz.basics.exception.ZwzAuthException;
import cn.zwz.basics.exception.ZwzException;
import cn.zwz.basics.parameter.ZwzLoginProperties;
import cn.zwz.basics.utils.ResponseUtil;
import cn.zwz.data.entity.User;
import cn.zwz.data.service.IUserService;
import cn.zwz.data.utils.ZwzNullUtils;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.swagger.annotations.ApiOperation;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.stereotype.Component;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.concurrent.TimeUnit;

/**
 * @author 郑为中
 */
@Slf4j
@Component
public class AuthenticationFailHandler extends SimpleUrlAuthenticationFailureHandler {

    @Autowired
    private ZwzLoginProperties tokenProperties;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private IUserService iUserService;

    private static final boolean RESPONSE_FAIL_FLAG = false;

    private static final int RESPONSE_FAIL_CODE = 500;

    @ApiOperation(value = "查询登陆失败的次数")
    public boolean recordLoginTime(String username) {
        Long failTimes = stringRedisTemplate.opsForValue().increment(ZwzLoginProperties.LOGIN_FAIL_TIMES_PRE + username);
        int loginFailTime = failTimes == null ? 1 : failTimes.intValue();
        stringRedisTemplate.expire(ZwzLoginProperties.LOGIN_FAIL_TIMES_PRE + username,
                tokenProperties.getLoginFailMaxThenLockTimes(), TimeUnit.MINUTES);
        if (loginFailTime >= tokenProperties.getMaxLoginFailTimes()) {
            stringRedisTemplate.opsForValue().set(ZwzLoginProperties.LOGIN_DISABLE_PRE + username, "fail",
                    tokenProperties.getLoginFailMaxThenLockTimes(), TimeUnit.MINUTES);
            return false;
        }
        return true;
    }

    /**
     * 把用户名 / 手机号统一解析成真实用户名，避免一个人在两把锁之间来回切换。
     * 查不到用户时返回 null，不写 Redis，防止随机用户名把 Redis 打爆。
     */
    private String resolveCanonicalUsername(String account) {
        if (ZwzNullUtils.isNull(account)) {
            return null;
        }
        String normalized = account.trim();
        if (ZwzNullUtils.isNull(normalized)) {
            return null;
        }
        User user = iUserService.getOne(new QueryWrapper<User>()
                .and(w -> w.eq("username", normalized).or().eq("mobile", normalized)), false);
        return user == null ? null : user.getUsername();
    }

    private int getFailTimes(String username) {
        String failTimesStr = stringRedisTemplate.opsForValue().get(ZwzLoginProperties.LOGIN_FAIL_TIMES_PRE + username);
        if (ZwzNullUtils.isNull(failTimesStr)) {
            return 0;
        }
        try {
            return Integer.parseInt(failTimesStr);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    @Override
    @ApiOperation(value = "登陆失败回调")
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response, AuthenticationException exception) {
        if (exception instanceof BadCredentialsException || exception instanceof UsernameNotFoundException) {
            String account = request.getParameter(ZwzLoginProperties.LOGIN_ACCOUNT_PARAM);
            String canonicalUsername = resolveCanonicalUsername(account);
            if (canonicalUsername == null) {
                ResponseUtil.out(response, ResponseUtil.resultMap(RESPONSE_FAIL_FLAG, RESPONSE_FAIL_CODE, "账号密码不正确"));
                return;
            }
            recordLoginTime(canonicalUsername);
            int userFailTimes = getFailTimes(canonicalUsername);
            int restLoginTime = tokenProperties.getMaxLoginFailTimes() - userFailTimes;
            if (restLoginTime < 5 && restLoginTime > 0) {
                ResponseUtil.out(response, ResponseUtil.resultMap(RESPONSE_FAIL_FLAG, RESPONSE_FAIL_CODE, "账号密码不正确，还能尝试登陆" + restLoginTime + "次"));
            } else if (restLoginTime < 1) {
                ResponseUtil.out(response, ResponseUtil.resultMap(RESPONSE_FAIL_FLAG, RESPONSE_FAIL_CODE, "重试超限，请您" + tokenProperties.getLoginFailMaxThenLockTimes() + "分后再登陆"));
            } else {
                ResponseUtil.out(response, ResponseUtil.resultMap(RESPONSE_FAIL_FLAG, RESPONSE_FAIL_CODE, "账号密码不正确"));
            }
        } else if (exception instanceof ZwzAuthException) {
            ResponseUtil.out(response, ResponseUtil.resultMap(RESPONSE_FAIL_FLAG, RESPONSE_FAIL_CODE, ((ZwzAuthException) exception).getMsg()));
        } else if (exception instanceof InternalAuthenticationServiceException) {
            // UserDetailsServiceImpl 抛的是 ZwzException，会被 Spring 包一层 InternalAuthenticationServiceException
            Throwable cause = exception.getCause();
            String msg = cause instanceof ZwzException ? ((ZwzException) cause).getMsg() : "系统当前不能登陆，请稍后再试";
            ResponseUtil.out(response, ResponseUtil.resultMap(RESPONSE_FAIL_FLAG, RESPONSE_FAIL_CODE, msg));
        } else if (exception instanceof DisabledException) {
            ResponseUtil.out(response, ResponseUtil.resultMap(RESPONSE_FAIL_FLAG, RESPONSE_FAIL_CODE, "账户处于禁用状态，无法登陆"));
        } else {
            ResponseUtil.out(response, ResponseUtil.resultMap(RESPONSE_FAIL_FLAG, RESPONSE_FAIL_CODE, "系统当前不能登陆，请稍后再试"));
        }
    }
}
