package com.ddk.cache.starter.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.util.ClassUtils;

import java.time.Duration;

/**
 * Redis 停机时，缓存的每次读写都要等满命令超时才退回到方法本身。Lettuce 的默认值是 60 秒，请求会一直占着线程，
 * 看上去是应用停止响应，所以在启动时提醒。
 */
public final class SlowRedisTimeout {

    private static final Logger log = LoggerFactory.getLogger(SlowRedisTimeout.class);

    private static final Duration ACCEPTABLE = Duration.ofSeconds(10);

    private static final boolean LETTUCE = ClassUtils.isPresent("io.lettuce.core.RedisClient", SlowRedisTimeout.class.getClassLoader());

    private SlowRedisTimeout() {
    }

    public static void warnIfTooLong(RedisConnectionFactory factory) {
        if (LETTUCE && factory instanceof LettuceConnectionFactory lettuce) {
            Duration timeout = lettuce.getClientConfiguration().getCommandTimeout();
            if (timeout.compareTo(ACCEPTABLE) > 0) {
                log.warn("Redis commands time out after {} s. While Redis is down, every cached call waits that long for each cache operation "
                        + "before it runs the method. Set spring.data.redis.timeout, for example to 1s", timeout.toSeconds());
            }
        }
    }
}
