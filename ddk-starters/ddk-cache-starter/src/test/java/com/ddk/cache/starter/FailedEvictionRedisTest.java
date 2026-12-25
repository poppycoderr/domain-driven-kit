package com.ddk.cache.starter;

import com.ddk.cache.starter.config.DdkCacheAutoConfiguration;
import com.ddk.redis.starter.config.DdkRedisAutoConfiguration;
import com.ddk.test.containers.DdkContainers;
import com.ddk.test.containers.RedisContainer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.cache.autoconfigure.CacheAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * 场景：业务数据已经改了，清除缓存却没有成功，Redis 里还是旧值。
 * <p>
 * 用 Redis 的权限控制暂时禁止删除命令。暂停容器测不出来：恢复之后，积压在连接里的删除命令会照常执行。
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("场景：清除缓存失败")
class FailedEvictionRedisTest {

    @Container
    static final RedisContainer REDIS = DdkContainers.redis();

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataRedisAutoConfiguration.class, DdkRedisAutoConfiguration.class,
                    DdkCacheAutoConfiguration.class, CacheAutoConfiguration.class))
            .withPropertyValues(
                    "spring.data.redis.host=" + REDIS.getHost(),
                    "spring.data.redis.port=" + REDIS.getPort(),
                    "ddk.cache.key-prefix=outage:");

    @Test
    @DisplayName("可以删除之后，另一个实例很快不再读到旧值")
    void otherInstancesStopReadingTheOldValueOnceItCanBeDeleted() {
        runner.run(a -> runner.run(b -> {
            stock(a).put("1", "old");
            assertThat(value(b)).isEqualTo("old");

            acl("-del", "-unlink");
            try {
                stock(a).evict("1");
                assertThat(value(a)).as("the instance that evicted it does not read it back").isNull();
                assertThat(value(b)).as("other instances still do").isEqualTo("old");
            } finally {
                acl("+@all");
            }

            await().atMost(Duration.ofSeconds(20)).until(() -> value(b) == null);
        }));
    }

    private static void acl(String... rules) throws Exception {
        String[] command = Stream.concat(Stream.of("redis-cli", "ACL", "SETUSER", "default"), Arrays.stream(rules)).toArray(String[]::new);
        assertThat(REDIS.execInContainer(command).getStdout()).contains("OK");
    }

    private static Object value(ApplicationContext context) {
        Cache.ValueWrapper wrapper = stock(context).get("1");
        return wrapper == null ? null : wrapper.get();
    }

    private static Cache stock(ApplicationContext context) {
        return Objects.requireNonNull(context.getBean(CacheManager.class).getCache("stock"));
    }
}
