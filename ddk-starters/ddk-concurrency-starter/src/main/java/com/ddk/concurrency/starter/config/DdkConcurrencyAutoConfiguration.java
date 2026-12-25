package com.ddk.concurrency.starter.config;

import com.ddk.concurrency.starter.AggregateLocks;
import com.ddk.concurrency.starter.internal.ConcurrencyAdvisingPostProcessor;
import com.ddk.concurrency.starter.internal.ConcurrencyInterceptor;
import com.ddk.concurrency.starter.internal.RateLimiters;
import com.ddk.concurrency.starter.internal.RequestRegistry;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.core.env.Environment;

import java.time.Duration;

/**
 * 并发控制自动配置：聚合锁与防重复提交。
 * <p>
 * 锁与请求登记只在容器里有 {@code RedissonClient} 时注册；拦截始终注册，没有客户端时带注解的方法直接失败，而不是悄悄地不加锁。
 *
 * @author Elijah Du
 */
@AutoConfiguration(after = DdkRedissonClientAutoConfiguration.class, afterName = {
        "org.redisson.spring.starter.RedissonAutoConfigurationV2",
        "org.redisson.spring.starter.RedissonAutoConfigurationV4"
})
@ConditionalOnClass(RedissonClient.class)
@ConditionalOnProperty(prefix = DdkConcurrencyProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(DdkConcurrencyProperties.class)
public class DdkConcurrencyAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(DdkConcurrencyAutoConfiguration.class);

    /**
     * 后置处理器很早就被实例化，所以声明为 static，并且只依赖 {@link Environment}，不连带初始化配置属性类和 Redis 客户端。
     */
    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static ConcurrencyAdvisingPostProcessor ddkConcurrencyAdvisingPostProcessor(ObjectProvider<AggregateLocks> locks,
            ObjectProvider<RequestRegistry> requests, ObjectProvider<RateLimiters> rates, Environment environment) {
        Duration ttl = environment.getProperty(DdkConcurrencyProperties.PREFIX + ".idempotent.ttl", Duration.class, Duration.ofMinutes(10));
        Duration waitTime = environment.getProperty(DdkConcurrencyProperties.PREFIX + ".lock.wait-time", Duration.class, Duration.ofSeconds(3));
        Duration leaseTime = environment.getProperty(DdkConcurrencyProperties.PREFIX + ".lock.lease-time", Duration.class);
        boolean tenantScoped = environment.getProperty(DdkConcurrencyProperties.PREFIX + ".tenant-scoped", Boolean.class, false);
        return new ConcurrencyAdvisingPostProcessor(new ConcurrencyInterceptor(locks, requests, rates, ttl, waitTime, leaseTime, tenantScoped));
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnBean(RedissonClient.class)
    static class ConcurrencyConfiguration {

        @Bean
        @ConditionalOnMissingBean
        AggregateLocks aggregateLocks(RedissonClient redisson, DdkConcurrencyProperties properties) {
            DdkConcurrencyProperties.Lock lock = properties.getLock();
            return new AggregateLocks(redisson, properties.getKeyPrefix(), lock.getWaitTime(), lock.getLeaseTime(), lock.getInsideTransaction());
        }

        @Bean
        RequestRegistry ddkRequestRegistry(RedissonClient redisson, DdkConcurrencyProperties properties, Environment environment) {
            if (environment.getProperty("ddk.mybatis.tenant.enabled", Boolean.class, false)
                    && environment.getProperty(DdkConcurrencyProperties.PREFIX + ".tenant-scoped") == null) {
                log.warn("Multi-tenancy is on, but the keys of @Idempotent and @RateLimit are shared by all tenants: a request is rejected as a "
                        + "duplicate when another tenant used the same key. Set ddk.concurrency.tenant-scoped=true, or false if keys are unique across tenants");
            }
            return new RequestRegistry(redisson, properties.getKeyPrefix());
        }

        @Bean
        RateLimiters ddkRateLimiters(RedissonClient redisson, DdkConcurrencyProperties properties) {
            return new RateLimiters(redisson, properties.getKeyPrefix());
        }
    }
}
