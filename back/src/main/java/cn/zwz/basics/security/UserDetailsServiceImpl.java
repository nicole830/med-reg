package cn.zwz.basics.security;

import cn.zwz.basics.exception.ZwzException;
import cn.zwz.basics.parameter.ZwzLoginProperties;
import cn.zwz.data.entity.User;
import cn.zwz.data.service.IUserService;
import cn.zwz.data.utils.ZwzNullUtils;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.swagger.annotations.ApiOperation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * 根据账号/手机号查询用户所有信息
 * @author 郑为中
 */
@Component
public class UserDetailsServiceImpl implements UserDetailsService {

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private IUserService iUserService;

    @Override
    @ApiOperation(value = "根据账号/手机号查询用户所有信息")
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        String account = username == null ? "" : username.trim();
        // 先查人，再按“真实用户名”查锁定标记：这样用户名和手机号登录共用同一把锁
        User user = iUserService.getOne(new QueryWrapper<User>()
                .and(w -> w.eq("username", account).or().eq("mobile", account)), false);
        String lockAccount = user == null ? account : user.getUsername();
        checkLoginLock(lockAccount);
        if (!lockAccount.equals(account)) {
            // 兼容历史上按手机号写入的锁定 key
            checkLoginLock(account);
        }
        if (user == null) {
            throw new ZwzException("账号不存在");
        }
        return new SecurityUserDetails(user);
    }

    private void checkLoginLock(String account) {
        if (ZwzNullUtils.isNull(account)) {
            return;
        }
        String loginFailFlag = ZwzLoginProperties.LOGIN_DISABLE_PRE + account;
        String value = redisTemplate.opsForValue().get(loginFailFlag);
        if (ZwzNullUtils.isNull(value)) {
            return;
        }
        Long timeRest = redisTemplate.getExpire(loginFailFlag, TimeUnit.MINUTES);
        String tipMsg;
        if (timeRest != null && timeRest > 0) {
            tipMsg = "试错超限，请您在" + timeRest + "分钟后再登录";
        } else if (timeRest != null && timeRest == -1) {
            tipMsg = "账号已被永久锁定，请联系管理员";
        } else {
            tipMsg = "账号锁定异常";
        }
        throw new ZwzException(tipMsg);
    }
}
