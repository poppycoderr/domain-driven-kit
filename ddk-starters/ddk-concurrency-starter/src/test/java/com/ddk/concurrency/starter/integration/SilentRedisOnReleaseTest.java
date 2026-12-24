package com.ddk.concurrency.starter.integration;

import com.ddk.concurrency.starter.AggregateLock;
import com.ddk.concurrency.starter.Idempotent;
import com.ddk.core.exception.DuplicateRequestException;
import com.ddk.test.containers.DdkContainers;
import com.ddk.test.containers.RedisContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * 场景：操作已经完成，释放锁时 Redis 没有回应。操作执行期间暂停 Redis 容器：连接还在，命令没有回音，直到超时。
 */
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
@DisplayName("场景：释放锁时 Redis 没有回应")
@SpringBootTest(classes = SilentRedisOnReleaseTest.TestApplication.class, properties = "ddk.concurrency.key-prefix=silent:")
class SilentRedisOnReleaseTest {

    @Container
    static final RedisContainer REDIS = DdkContainers.redis();

    private static boolean paused;

    @Autowired
    private PaymentService payments;

    @Autowired
    private RedissonClient redisson;

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", REDIS::getPort);
    }

    @AfterEach
    void resume() {
        if (paused) {
            REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
            paused = false;
        }
    }

    @Test
    @DisplayName("调用方拿到结果；Redis 恢复后重试被拒绝，不会再执行一次；锁最终释放")
    void aCompletedOperationStaysCompleted() {
        assertThat(payments.pay("req-1", 42L, SilentRedisOnReleaseTest::pause)).isEqualTo("paid 1");
        resume();

        await().atMost(Duration.ofSeconds(20)).ignoreExceptions().until(() -> !redisson.getLock("silent:lock:order:42").isLocked());
        assertThatThrownBy(() -> payments.pay("req-1", 42L, () -> { })).isInstanceOf(DuplicateRequestException.class);
        assertThat(payments.pay("req-2", 42L, () -> { })).as("the aggregate is usable again").isEqualTo("paid 2");
    }

    private static void pause() {
        REDIS.getDockerClient().pauseContainerCmd(REDIS.getContainerId()).exec();
        paused = true;
    }

    static class PaymentService {

        private final AtomicInteger executions = new AtomicInteger();

        @Idempotent(key = "#requestId")
        @AggregateLock(type = "order", id = "#orderId")
        String pay(String requestId, Long orderId, Runnable beforeReturning) {
            String result = "paid " + executions.incrementAndGet();
            beforeReturning.run();
            return result;
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApplication {

        @Bean
        PaymentService paymentService() {
            return new PaymentService();
        }

        /**
         * 超时和看门狗都调短，测试不用等默认的几十秒。
         */
        @Bean(destroyMethod = "shutdown")
        RedissonClient redissonClient() {
            Config config = new Config();
            config.setLockWatchdogTimeout(3000);
            config.useSingleServer().setAddress("redis://" + REDIS.getHost() + ":" + REDIS.getPort())
                    .setTimeout(500).setRetryAttempts(1).setConnectionMinimumIdleSize(2).setConnectionPoolSize(4);
            return Redisson.create(config);
        }
    }
}
