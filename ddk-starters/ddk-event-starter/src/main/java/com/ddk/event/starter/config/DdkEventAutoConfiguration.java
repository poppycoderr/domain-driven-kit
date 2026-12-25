package com.ddk.event.starter.config;

import com.ddk.core.domain.DomainEventPublisher;
import com.ddk.core.domain.IntegrationEvent;
import com.ddk.core.jackson.IdentifierJacksonModule;
import com.ddk.event.starter.inbox.IdempotentConsumer;
import com.ddk.event.starter.internal.maintenance.EventMaintenance;
import com.ddk.event.starter.internal.publish.IntegrationEventContractVerifier;
import com.ddk.event.starter.internal.publish.GuardedMulticasterPostProcessor;
import com.ddk.event.starter.internal.publish.IntegrationEventRouting;
import com.ddk.event.starter.internal.maintenance.MaintenanceLock;
import com.ddk.event.starter.internal.maintenance.PublicationMetrics;
import com.ddk.event.starter.internal.maintenance.ShedLockMaintenanceLock;
import com.ddk.event.starter.internal.publish.TransactionalPublicationGuard;
import com.ddk.event.starter.internal.publish.SpringDomainEventPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import net.javacrumbs.shedlock.core.LockProvider;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.modulith.events.EventExternalizationConfiguration;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.core.EventPublicationRepository;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JacksonModule;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

/**
 * 领域事件自动配置。
 * <p>
 * 只注册一个 Bean：把 {@code ddk-core} 定义的 {@link DomainEventPublisher} 契约
 * 接到 Spring 的事件总线上。之所以单独成一个 starter 而不是塞进 web 或 mybatis：
 * 领域事件既不是 Web 关注点也不是持久化关注点，非 Web 的消费者应用同样需要它。
 *
 * @author Elijah Du
 */
@AutoConfiguration(beforeName = "org.springframework.modulith.events.config.EventExternalizationAutoConfiguration")
@EnableConfigurationProperties(DdkEventProperties.class)
@ConditionalOnProperty(prefix = DdkEventProperties.PREFIX, name = "enabled", matchIfMissing = true)
public class DdkEventAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    DomainEventPublisher domainEventPublisher(ApplicationEventPublisher delegate) {
        return new SpringDomainEventPublisher(delegate);
    }

    /**
     * 引入 Spring Modulith 的事件外发模块后，把标了 {@link IntegrationEvent} 的领域事件交给它：
     * 选择由注解决定，领域层不需要 Modulith 自己的 {@code @Externalized}。应用自己声明了
     * {@link EventExternalizationConfiguration} 时以应用为准。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(EventExternalizationConfiguration.class)
    static class IntegrationEventConfiguration {

        @Bean
        IntegrationEventRouting ddkIntegrationEventRouting() {
            return new IntegrationEventRouting();
        }

        @Bean
        IntegrationEventContractVerifier ddkIntegrationEventContractVerifier(BeanFactory beanFactory, IntegrationEventRouting routing) {
            List<String> packages = AutoConfigurationPackages.has(beanFactory) ? AutoConfigurationPackages.get(beanFactory) : List.of();
            return new IntegrationEventContractVerifier(packages, routing, IntegrationEventContractVerifier.class.getClassLoader());
        }

        @Bean
        @ConditionalOnMissingBean
        TransactionalPublicationGuard ddkTransactionalPublicationGuard(DdkEventProperties properties) {
            return new TransactionalPublicationGuard(properties.getOutsideTransaction());
        }

        /**
         * 声明成 static：后处理器要在事件广播器创建之前就位，不能依赖这个配置类的实例。处理方式因此直接从环境里读。
         */
        @Bean
        static GuardedMulticasterPostProcessor ddkGuardedMulticasterPostProcessor(Environment environment) {
            return new GuardedMulticasterPostProcessor(() -> Binder.get(environment)
                    .bind(DdkEventProperties.PREFIX + ".outside-transaction", DdkEventProperties.OutsideTransaction.class)
                    .orElse(DdkEventProperties.OutsideTransaction.FAIL));
        }

        @Bean
        @ConditionalOnMissingBean
        EventExternalizationConfiguration ddkIntegrationEventExternalization(IntegrationEventRouting routing) {
            return EventExternalizationConfiguration.externalizing()
                    .selectAndRoute(IntegrationEvent.class, routing::route)
                    .headers(routing::headers)
                    .build();
        }
    }

    /**
     * 消费端幂等，显式开启后注册。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(JdbcTemplate.class)
    @ConditionalOnProperty(prefix = DdkEventProperties.PREFIX + ".inbox", name = "enabled", havingValue = "true")
    static class InboxConfiguration {

        @Bean
        @ConditionalOnMissingBean
        IdempotentConsumer idempotentConsumer(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, DdkEventProperties properties) {
            DdkEventProperties.Inbox inbox = properties.getInbox();
            IdempotentConsumer consumer = new IdempotentConsumer(jdbc, transactionManager, inbox.getTable(), Clock.systemUTC());
            consumer.prepare(inbox.isInitializeSchema());
            return consumer;
        }
    }

    /**
     * 定时维护发布记录和已处理消息表，默认关闭。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = DdkEventProperties.PREFIX + ".maintenance", name = "enabled", havingValue = "true")
    static class MaintenanceConfiguration {

        @Bean
        @ConditionalOnMissingBean
        EventMaintenance ddkEventMaintenance(ObjectProvider<FailedEventPublications> failed, ObjectProvider<CompletedEventPublications> completed,
                ObjectProvider<IdempotentConsumer> inbox, DdkEventProperties properties, ObjectProvider<MaintenanceLock> lock,
                Environment environment) {
            return new EventMaintenance(failed.getIfAvailable(), completed.getIfAvailable(), inbox.getIfAvailable(), properties.getMaintenance(),
                    lock.getIfAvailable(() -> MaintenanceLock.NONE), withoutStaleness(environment));
        }

        /**
         * 实例被杀时正在投递的发布停在这几个状态。旧的表结构不记录状态，没有完成的都算失败，不需要陈旧检测。
         */
        private static List<String> withoutStaleness(Environment environment) {
            Binder binder = Binder.get(environment);
            if (binder.bind("spring.modulith.events.jdbc.use-legacy-structure", Boolean.class).orElse(false)) {
                return List.of();
            }
            return Stream.of("published", "processing", "resubmitted")
                    .filter(state -> !binder.bind("spring.modulith.events.staleness." + state, Duration.class).isBound())
                    .toList();
        }

        @Configuration(proxyBeanMethods = false)
        @ConditionalOnClass(LockProvider.class)
        static class ShedLockConfiguration {

            @Bean
            @ConditionalOnMissingBean
            MaintenanceLock ddkEventMaintenanceLock(ObjectProvider<LockProvider> providers, DdkEventProperties properties) {
                return new ShedLockMaintenanceLock(providers, properties.getMaintenance().getInterval());
            }
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({MeterRegistry.class, EventPublicationRepository.class})
    @ConditionalOnProperty(prefix = DdkEventProperties.PREFIX + ".metrics.publications", name = "enabled", matchIfMissing = true)
    static class PublicationMetricsConfiguration {

        @Bean
        @ConditionalOnMissingBean
        PublicationMetrics ddkPublicationMetrics(ObjectProvider<MeterRegistry> registry, ObjectProvider<EventPublicationRepository> repository,
                DdkEventProperties properties) {
            return new PublicationMetrics(registry, repository, properties.getMetrics().getPublications());
        }
    }

    /**
     * 事件被序列化时（例如 Spring Modulith 的事件发布记录），事件里的类型化标识要写成原始值才能读回来。
     * Spring Boot 会把容器里的 Jackson 模块注册到它构建的 {@code JsonMapper} 上。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(JacksonModule.class)
    static class IdentifierJsonConfiguration {

        @Bean
        @ConditionalOnMissingBean
        IdentifierJacksonModule identifierJacksonModule() {
            return new IdentifierJacksonModule();
        }
    }
}
