package com.ddk.cache.starter.config;

import com.ddk.cache.starter.internal.MicrometerCacheMetrics;
import com.ddk.cache.starter.internal.RedisCacheInvalidationPublisher;
import com.ddk.cache.starter.invalidation.CacheInvalidationPublisher;
import com.ddk.cache.starter.support.DdkCacheManager;
import com.ddk.cache.starter.support.TwoLevelCache;
import com.ddk.redis.starter.config.DdkRedisAutoConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.cache.autoconfigure.CacheAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.ResolvableType;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@ExtendWith(OutputCaptureExtension.class)
class DdkCacheAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DdkCacheAutoConfiguration.class, CacheAutoConfiguration.class));

    private ApplicationContextRunner withRedis() {
        return runner.withConfiguration(AutoConfigurations.of(DdkRedisAutoConfiguration.class))
                .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class));
    }

    @Test
    void fallsBackToLocalOnlyCacheWithoutRedis() {
        runner.withUserConfiguration(ServiceConfiguration.class).run(context -> {
            assertThat(context).hasSingleBean(CacheManager.class);
            DdkCacheManager manager = context.getBean(DdkCacheManager.class);
            assertThat(manager.isRemoteAvailable()).isFalse();
            assertThat(context).doesNotHaveBean(RedisMessageListenerContainer.class);

            CachedService service = context.getBean(CachedService.class);
            service.find("1");
            service.find("1");
            assertThat(service.calls()).isEqualTo(1);
            assertThat(((TwoLevelCache) manager.getCache("users")).hasLocal()).isTrue();
        });
    }

    @Test
    @DisplayName("没有设置 Redis 命令超时的时候，启动日志提醒停机时每次读写要等 60 秒；设置之后不再提醒")
    void warnsAboutTheDefaultCommandTimeout(CapturedOutput output) {
        ApplicationContextRunner lettuce = runner.withConfiguration(AutoConfigurations.of(DataRedisAutoConfiguration.class, DdkRedisAutoConfiguration.class));
        lettuce.withPropertyValues("spring.data.redis.timeout=1s").run(context -> {
            assertThat(context.getBean(DdkCacheManager.class).isRemoteAvailable()).isTrue();
            assertThat(output).doesNotContain("Redis commands time out");
        });
        lettuce.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(output).contains("Redis commands time out after 60 s").contains("spring.data.redis.timeout");
        });
    }

    @Test
    @DisplayName("开了多租户而没有决定缓存是否按租户区分时，启动警告；明确设置之后不再警告。开了数据权限时说明缓存不受它控制")
    void warnsWhenTenantsShareEntries(CapturedOutput output) {
        runner.withPropertyValues("ddk.mybatis.tenant.enabled=true", "ddk.cache.tenant-scoped=true").run(context -> assertThat(context).hasNotFailed());
        runner.withPropertyValues("ddk.mybatis.tenant.enabled=true", "ddk.cache.tenant-scoped=false").run(context -> assertThat(context).hasNotFailed());
        runner.run(context -> assertThat(output).doesNotContain("shared by all tenants").doesNotContain("Data scope is on"));
        runner.withPropertyValues("ddk.mybatis.tenant.enabled=true").run(context ->
                assertThat(output).contains("shared by all tenants").contains("ddk.cache.tenant-scoped=true"));
        runner.withPropertyValues("ddk.mybatis.data-scope.enabled=true").run(context -> assertThat(output).contains("Data scope is on"));
    }

    @Test
    @DisplayName("按租户区分缓存默认关闭；打开后按名字的设置优先")
    void tenantScopeIsOffByDefaultAndCanBeSetPerCache() {
        runner.run(context -> assertThat(((TwoLevelCache) context.getBean(DdkCacheManager.class).getCache("users")).isTenantScoped()).isFalse());
        runner.withPropertyValues("ddk.cache.tenant-scoped=true", "ddk.cache.caches.dictionary.tenant-scoped=false").run(context -> {
            DdkCacheManager manager = context.getBean(DdkCacheManager.class);
            assertThat(((TwoLevelCache) manager.getCache("users")).isTenantScoped()).isTrue();
            assertThat(((TwoLevelCache) manager.getCache("dictionary")).isTenantScoped()).isFalse();
        });
    }

    @Test
    void usesRedisAsSecondLevelWhenConnectionFactoryExists() {
        withRedis().run(context -> {
            DdkCacheManager manager = context.getBean(DdkCacheManager.class);
            assertThat(manager.isRemoteAvailable()).isTrue();

            TwoLevelCache cache = (TwoLevelCache) manager.getCache("users");
            assertThat(cache.hasRemote()).isTrue();
            assertThat(cache.hasLocal()).as("L1 is off by default").isFalse();
            // 没有任何缓存启用 L1，就不占用订阅连接
            assertThat(context).doesNotHaveBean(RedisMessageListenerContainer.class);
        });
    }

    @Test
    @DisplayName("应用自己的失效发布器替换 DDK 的 Redis 发布器：照常启动，不订阅 DDK 的频道，失效通过应用的发布器发出")
    void anApplicationPublisherReplacesTheRedisOne() {
        RecordingPublisher publisher = new RecordingPublisher();
        withRedis()
                .withBean(CacheInvalidationPublisher.class, () -> publisher)
                .withPropertyValues("ddk.cache.caches.dictionary.local-enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(RedisCacheInvalidationPublisher.class);
                    assertThat(context).doesNotHaveBean(RedisMessageListenerContainer.class);

                    TwoLevelCache cache = (TwoLevelCache) context.getBean(DdkCacheManager.class).getCache("dictionary");
                    cache.evict("k1");
                    cache.clear();
                    assertThat(publisher.events).containsExactly("evict dictionary k1", "clear dictionary");
                });
    }

    static final class RecordingPublisher implements CacheInvalidationPublisher {

        final List<String> events = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public void publishEvict(String cacheName, String key) {
            events.add("evict " + cacheName + " " + key);
        }

        @Override
        public void publishClear(String cacheName) {
            events.add("clear " + cacheName);
        }
    }

    @Test
    void enablesLocalLevelPerCache() {
        withRedis()
                .withPropertyValues("ddk.cache.caches.dictionary.local-enabled=true",
                        "ddk.cache.local.broadcast-evict=false")
                .run(context -> {
                    DdkCacheManager manager = context.getBean(DdkCacheManager.class);
                    assertThat(((TwoLevelCache) manager.getCache("dictionary")).hasLocal()).isTrue();
                    assertThat(((TwoLevelCache) manager.getCache("users")).hasLocal()).isFalse();
                });
    }

    @Test
    void backsOffWhenDisabled() {
        runner.withUserConfiguration(ServiceConfiguration.class)
                .withPropertyValues("ddk.cache.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(DdkCacheManager.class));
    }

    @Test
    void backsOffWhenApplicationDefinesCacheManager() {
        runner.withBean(CacheManager.class, ConcurrentMapCacheManager::new).run(context -> {
            assertThat(context).hasSingleBean(CacheManager.class);
            assertThat(context).doesNotHaveBean(DdkCacheManager.class);
        });
    }

    @Test
    void recordsMetricsWhenMeterRegistryExists() {
        runner.withBean(SimpleMeterRegistry.class, SimpleMeterRegistry::new).run(context -> {
            assertThat(context).hasSingleBean(MicrometerCacheMetrics.class);

            context.getBean(DdkCacheManager.class).getCache("users").get("missing");

            assertThat(context.getBean(SimpleMeterRegistry.class)
                    .get("ddk.cache.access").tag("cache", "users").tag("result", "miss").counter().count())
                    .isEqualTo(1.0);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class ServiceConfiguration {

        @Bean
        CachedService cachedService() {
            return new CachedService();
        }
    }

    public static class CachedService {

        private final AtomicInteger calls = new AtomicInteger();

        @Cacheable("users")
        public String find(String id) {
            calls.incrementAndGet();
            return "user-" + id;
        }

        public int calls() {
            return calls.get();
        }
    }

    @Test
    void usesTheRegisteredAllowListedSerializer() {
        RedisSerializer<Object> registered = RedisSerializer.json();
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("ddkRedisValueSerializer", registered);

        assertThat(DdkCacheAutoConfiguration.valueSerializer(beans.getBeanProvider(serializerType()), beans)).isSameAs(registered);
    }

    @Test
    void neverFallsBackToJdkSerialization() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();

        assertThat(DdkCacheAutoConfiguration.valueSerializer(beans.getBeanProvider(serializerType()), beans))
                .isInstanceOf(GenericJacksonJsonRedisSerializer.class);
    }

    @SuppressWarnings("unchecked")
    private static ResolvableType serializerType() {
        return ResolvableType.forClassWithGenerics(RedisSerializer.class, Object.class);
    }
}
