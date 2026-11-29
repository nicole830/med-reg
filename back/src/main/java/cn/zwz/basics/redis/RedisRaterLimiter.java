package cn.zwz.basics.redis;

import cn.zwz.data.utils.ZwzNullUtils;
import io.swagger.annotations.ApiParam;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.Collections;

/**
 * 限流算法
 * @author 郑为中
 */
@Slf4j
@Component
public class RedisRaterLimiter {

    @Autowired
    private StringRedisTemplate redisTemplate;

    private static final String LIMIT_PRE = "ZWZ_LIMIT:";

    /**
     * INCR + 首次设置过期时间必须是原子的，否则并发下会漏计数或把 TTL 冲掉。
     * 返回 1 = 放行，0 = 超限。
     */
    private static final DefaultRedisScript<Long> LIMIT_SCRIPT = new DefaultRedisScript<>(
            "local c = redis.call('INCR', KEYS[1]); " +
            "if c == 1 then redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[2])); end; " +
            "if c > tonumber(ARGV[1]) then return 0 else return 1 end;",
            Long.class);

    public boolean getLimitFlag(@ApiParam(name = "IP地址等唯一标识") String point, @ApiParam(name = "限流次数") Integer limit, @ApiParam(name = "限流单位时间") Long timeout) {
        if (ZwzNullUtils.isNull(point) || limit == null || timeout == null || limit < 1 || timeout < 1) {
            return true;
        }
        try {
            Long flag = redisTemplate.execute(LIMIT_SCRIPT,
                    Collections.singletonList(LIMIT_PRE + point),
                    String.valueOf(limit), String.valueOf(timeout));
            return flag != null && flag == 1L;
        } catch (Exception e) {
            // 限流是防护性能力，Redis 故障时降级放行，避免整个挂号系统被一并拖垮
            log.warn("限流执行异常，本次降级放行：{}", e.getMessage());
            return true;
        }
    }
}
