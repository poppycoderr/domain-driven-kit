package com.ddk.cache.starter.config;

import com.ddk.cache.starter.internal.CacheInvalidationListener;
import com.ddk.cache.starter.internal.CacheRuntimeHints;
import com.ddk.cache.starter.internal.EvictionRetry;
import com.ddk.cache.starter.internal.JitteredTtlFunction;
import com.ddk.cache.starter.internal.MicrometerCacheMetrics;
import com.ddk.cache.starter.internal.RedisCacheInvalidationPublisher;
import com.ddk.cache.starter.internal.SharedEntriesCheck;
import com.ddk.cache.starter.internal.SlowRedisTimeout;
import com.ddk.cache.starter.invalidation.CacheInvalidationPublisher;
import com.ddk.cache.starter.metrics.CacheMetrics;
import com.ddk.cache.starter.support.DdkCacheManager;
import com.ddk.redis.starter.config.DdkRedisAutoConfiguration;
import com.ddk.redis.starter.serializer.RedisJsonMapper;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.cache.autoconfigure.CacheAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.ImportRuntimeHints;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.cache.BatchStrategies;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import org.springframework.data.redis.serializer.RedisSerializer;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * 二级缓存自动配置。
 * <p>
 * 顺序：在 Redis 相关自动配置之后（要用到连接工厂和值序列化器），
 * 在 Spring Boot 的 {@link CacheAutoConfiguration} 之前（它在没有 {@code CacheManager} 时才生效，谁先注册谁说了算）。
 * <p>
 * 容器里没有 {@link RedisConnectionFactory} 时降级为纯本地缓存，应用照常启动。
 *
 * @author Elijah Du
 */
@Slf4j
@AutoConfiguration(
        after = {DataRedisAutoConfiguration.class, DdkRedisAutoConfiguration.class},
        before = CacheAutoConfiguration.class)
@ConditionalOnClass({CacheManager.class, Caffeine.class})
@ConditionalOnProperty(prefix = DdkCacheProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(DdkCacheProperties.class)
@EnableCaching
@ImportRuntimeHints(CacheRuntimeHints.class)
public class DdkCacheAutoConfiguration {

    /**
     * 失效广播消息只含字符串，用一个不带类型信息的独立 mapper。
     */
    private static final ObjectMapper MESSAGE_MAPPER = JsonMapper.builder().build();

    @Bean
    @ConditionalOnMissingBean(CacheManager.class)
    DdkCacheManager cacheManager(DdkCacheProperties properties,
                                        ObjectProvider<RedisConnectionFactory> connectionFactory,
                                        @Qualifier(DdkRedisAutoConfiguration.VALUE_SERIALIZER_BEAN_NAME)
                                        ObjectProvider<RedisSerializer<Object>> valueSerializer,
                                        ObjectProvider<CacheInvalidationPublisher> publisher,
                                        ObjectProvider<CacheMetrics> metrics,
                                        BeanFactory beanFactory,
                                        Environment environment) {
        SharedEntriesCheck.warn(environment);
        RedisConnectionFactory factory = connectionFactory.getIfAvailable();
        Function<String, Cache> remote = null;
        if (factory == null) {
            log.warn("No RedisConnectionFactory found, DDK cache runs with the local level only");
        } else {
            SlowRedisTimeout.warnIfTooLong(factory);
            remote = redisCacheFactory(factory, properties, valueSerializer(valueSerializer, beanFactory));
        }
        return new DdkCacheManager(properties, remote,
                RedisCacheConfiguration.defaultCacheConfig().getConversionService(),
                publisher.getIfAvailable(() -> CacheInvalidationPublisher.NOOP),
                metrics.getIfAvailable(() -> CacheMetrics.NOOP));
    }

    /**
     * 应用换掉了 {@code CacheManager} 时没有可以补删的缓存。
     */
    @Bean
    @ConditionalOnBean(DdkCacheManager.class)
    EvictionRetry ddkCacheEvictionRetry(DdkCacheManager cacheManager) {
        return new EvictionRetry(cacheManager);
    }

    /**
     * 值的序列化器用 Redis starter 注册的那个，与 {@code RedisTemplate} 共用同一份反序列化白名单。拿不到时（例如应用排除了
     * Redis starter 的自动配置）按同样的方式建一个只信任应用包的，而不是退回不设限的 JDK 序列化：那样任何能写 Redis 的人都能让应用实例化任意类，
     * 值的格式也会从 JSON 变成二进制。
     */
    static RedisSerializer<Object> valueSerializer(ObjectProvider<RedisSerializer<Object>> registered, BeanFactory beanFactory) {
        RedisSerializer<Object> serializer = registered.getIfAvailable();
        if (serializer != null) {
            return serializer;
        }
        List<String> trusted = AutoConfigurationPackages.has(beanFactory) ? AutoConfigurationPackages.get(beanFactory) : List.of();
        log.warn("No {} bean found, so the cache's level 2 uses an allow-listed JSON serializer that trusts the application's packages {} only; "
                + "ddk.redis.trusted-packages does not apply", DdkRedisAutoConfiguration.VALUE_SERIALIZER_BEAN_NAME, trusted);
        return new GenericJacksonJsonRedisSerializer(RedisJsonMapper.create(trusted));
    }

    private static Function<String, Cache> redisCacheFactory(RedisConnectionFactory factory,
                                                             DdkCacheProperties properties,
                                                             RedisSerializer<Object> valueSerializer) {
        RedisCacheConfiguration base = RedisCacheConfiguration.defaultCacheConfig()
                .computePrefixWith(name -> properties.getKeyPrefix() + name + "::")
                .serializeKeysWith(SerializationPair.fromSerializer(RedisSerializer.string()))
                .serializeValuesWith(SerializationPair.fromSerializer(valueSerializer));
        if (!properties.isCacheNullValues()) {
            base = base.disableCachingNullValues();
        }

        Map<String, RedisCacheConfiguration> perCache = new HashMap<>();
        for (Map.Entry<String, DdkCacheProperties.CacheSpec> entry : properties.getCaches().entrySet()) {
            if (entry.getValue().getTtl() != null) {
                perCache.put(entry.getKey(), base.entryTtl(ttl(properties, entry.getValue().getTtl())));
            }
        }

        // SCAN 代替 KEYS 清空缓存，避免大 key 空间下阻塞 Redis。
        // Spring Data Redis 4 在 Lettuce 下默认异步写：evict 返回时 L2 可能还没删，
        // 其他实例收到失效广播后会把旧值重新读回 L1，所以两级缓存必须同步写。
        RedisCacheWriter writer = RedisCacheWriter.create(factory, writerConfig -> writerConfig
                .batchStrategy(BatchStrategies.scan(1000))
                .immediateWrites());
        RedisCacheManager redis = RedisCacheManager.builder(writer)
                .cacheDefaults(base.entryTtl(ttl(properties, properties.getDefaultTtl())))
                .withInitialCacheConfigurations(perCache)
                .build();
        redis.afterPropertiesSet();
        return name -> Objects.requireNonNull(redis.getCache(name), () -> "Redis cache not available: " + name);
    }

    private static JitteredTtlFunction ttl(DdkCacheProperties properties, Duration ttl) {
        return new JitteredTtlFunction(ttl, properties.getTtlJitter(), properties.getNullValueTtl());
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(MeterRegistry.class)
    static class MetricsConfiguration {

        @Bean
        @ConditionalOnMissingBean
        CacheMetrics ddkCacheMetrics(ObjectProvider<MeterRegistry> registry) {
            return new MicrometerCacheMetrics(registry);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnBean(RedisConnectionFactory.class)
    @Conditional(OnBroadcastEvictCondition.class)
    static class InvalidationConfiguration {

        @Bean
        @ConditionalOnMissingBean(CacheInvalidationPublisher.class)
        RedisCacheInvalidationPublisher ddkCacheInvalidationPublisher(RedisConnectionFactory factory,
                                                                      DdkCacheProperties properties) {
            return new RedisCacheInvalidationPublisher(new StringRedisTemplate(factory), MESSAGE_MAPPER,
                    properties.getKeyPrefix() + "invalidation");
        }

        /**
         * 只订阅 DDK 自己的 Redis 频道。应用换了发布器，就由它负责传输，接收端调用 {@code DdkCacheManager.findCache(name)}
         * 再 {@code evictLocal} / {@code clearLocal}。
         */
        @Bean
        @ConditionalOnBean(RedisCacheInvalidationPublisher.class)
        RedisMessageListenerContainer ddkCacheInvalidationListenerContainer(
                RedisConnectionFactory factory,
                RedisCacheInvalidationPublisher publisher,
                ObjectProvider<DdkCacheManager> cacheManager) {
            RedisMessageListenerContainer container = new RedisMessageListenerContainer();
            container.setConnectionFactory(factory);
            cacheManager.ifAvailable(manager -> container.addMessageListener(
                    new CacheInvalidationListener(manager, MESSAGE_MAPPER, publisher.origin()),
                    new ChannelTopic(publisher.channel())));
            return container;
        }
    }
}
