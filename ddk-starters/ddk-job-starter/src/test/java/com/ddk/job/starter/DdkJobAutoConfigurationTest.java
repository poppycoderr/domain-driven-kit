package com.ddk.job.starter;

import com.ddk.job.starter.config.DdkJobAutoConfiguration;
import com.ddk.job.starter.internal.LocalLockProvider;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import net.javacrumbs.shedlock.provider.redis.spring.RedisLockProvider;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@DisplayName("定时任务 starter 自动装配")
class DdkJobAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DdkJobAutoConfiguration.class));

    @Test
    @DisplayName("开启调度；有 Redis 连接时用 Redis 存锁")
    void enablesSchedulingAndUsesRedis() {
        runner.withUserConfiguration(RedisConfiguration.class).run(context -> {
            assertThat(context).hasSingleBean(ScheduledAnnotationBeanPostProcessor.class);
            assertThat(context.getBean(LockProvider.class)).isInstanceOf(RedisLockProvider.class);
        });
    }

    @Test
    @DisplayName("应用声明的 LockProvider 优先")
    void applicationLockProviderWins() {
        runner.withUserConfiguration(RedisConfiguration.class, CustomLockProvider.class)
                .run(context -> assertThat(context.getBean(LockProvider.class)).isSameAs(CustomLockProvider.PROVIDER));
    }

    @Test
    @DisplayName("没有 Redis 连接时不注册 LockProvider")
    void noProviderWithoutRedis() {
        runner.run(context -> assertThat(context).doesNotHaveBean(LockProvider.class));
    }

    @Test
    @DisplayName("store=local 时用进程内的锁，不需要 Redis；有 Redis 也不用它")
    void localStoreNeedsNoRedis() {
        runner.withPropertyValues("ddk.job.lock.store=local")
                .run(context -> assertThat(context.getBean(LockProvider.class)).isInstanceOf(LocalLockProvider.class));
        runner.withUserConfiguration(RedisConfiguration.class).withPropertyValues("ddk.job.lock.store=local")
                .run(context -> assertThat(context.getBean(LockProvider.class)).isInstanceOf(LocalLockProvider.class));
        runner.withUserConfiguration(CustomLockProvider.class).withPropertyValues("ddk.job.lock.store=local")
                .run(context -> assertThat(context.getBean(LockProvider.class)).isSameAs(CustomLockProvider.PROVIDER));
    }

    @Test
    @DisplayName("关闭后不开启调度")
    void disabled() {
        runner.withUserConfiguration(RedisConfiguration.class).withPropertyValues("ddk.job.enabled=false")
                .run(context -> assertThat(context)
                        .doesNotHaveBean(ScheduledAnnotationBeanPostProcessor.class)
                        .doesNotHaveBean(LockProvider.class));
    }

    @Test
    @DisplayName("锁名里的方法参数只是文本，参数值里的表达式不会被执行")
    void argumentsInLockNamesAreNotEvaluated() {
        runner.withUserConfiguration(RecordingLockProvider.class, TenantJob.class).run(context -> {
            context.getBean(TenantJob.class).rebuild("#{1+1}");

            assertThat(context.getBean(RecordingLockProvider.class).names).containsExactly("rebuild-#{1+1}");
        });
    }

    static class TenantJob {

        @SchedulerLock(name = "rebuild-#{#tenant}")
        public void rebuild(String tenant) {
        }
    }

    static class RecordingLockProvider implements LockProvider {

        private final List<String> names = new ArrayList<>();

        @Override
        public Optional<SimpleLock> lock(LockConfiguration configuration) {
            names.add(configuration.getName());
            return Optional.empty();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class RedisConfiguration {

        @Bean
        RedisConnectionFactory redisConnectionFactory() {
            return mock(RedisConnectionFactory.class);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomLockProvider {

        static final LockProvider PROVIDER = mock(LockProvider.class);

        @Bean
        LockProvider lockProvider() {
            return PROVIDER;
        }
    }
}
