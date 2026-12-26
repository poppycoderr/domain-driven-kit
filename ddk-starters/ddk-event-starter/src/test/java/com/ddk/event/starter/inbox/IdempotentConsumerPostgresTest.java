package com.ddk.event.starter.inbox;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Clock;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PostgreSQL 在语句失败后会把整个事务标记为中止，之后的语句全部报错、提交变成回滚。
 * 这里验证重复登记只回滚到保存点：外层事务里其他写入照常提交。
 */
@Testcontainers(disabledWithoutDocker = true)
class IdempotentConsumerPostgresTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static HikariDataSource pool;

    private static JdbcTemplate jdbc;

    private static TransactionTemplate transaction;

    private static IdempotentConsumer consumer;

    private static DataSourceTransactionManager transactionManager;

    @BeforeAll
    static void setUp() {
        pool = new HikariDataSource();
        pool.setJdbcUrl(POSTGRES.getJdbcUrl());
        pool.setUsername(POSTGRES.getUsername());
        pool.setPassword(POSTGRES.getPassword());
        transactionManager = new DataSourceTransactionManager(pool);
        jdbc = new JdbcTemplate(pool);
        transaction = new TransactionTemplate(transactionManager);
        consumer = new IdempotentConsumer(jdbc, transactionManager, "ddk_processed_message", Clock.systemUTC());
        jdbc.execute(consumer.schema());
        jdbc.execute("CREATE TABLE mail_log (message_id VARCHAR(50))");
    }

    @AfterAll
    static void closePool() {
        pool.close();
    }

    @Test
    void aDuplicateInsideAnOuterTransactionKeepsTheOuterWork() {
        AtomicInteger handled = new AtomicInteger();
        consumer.handle("welcome-mail", "evt-1", handled::incrementAndGet);

        transaction.executeWithoutResult(status -> {
            assertThat(consumer.handle("welcome-mail", "evt-1", handled::incrementAndGet)).isFalse();
            jdbc.update("INSERT INTO mail_log VALUES ('after-duplicate')");
        });

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mail_log", Integer.class)).isEqualTo(1);
        assertThat(handled).hasValue(1);
    }

    @Test
    void purgesInBatchesAndKeepsRecentRecords() {
        InboxCleanupChecks.purgesInBatchesAndKeepsRecentRecords(jdbc, transactionManager);
    }

    @Test
    void addsTheExpiryIndexOnlyWhenAllowed() {
        InboxCleanupChecks.addsTheExpiryIndexOnlyWhenAllowed(jdbc, transactionManager);
    }

    /**
     * {@code CREATE TABLE IF NOT EXISTS} 只看当前 schema：表在 search_path 后面的 schema 里时，它会在当前 schema 里另建一张空表，
     * 盖住原来的表，已经处理过的消息会再处理一次。
     */
    @Test
    void aTableFurtherDownTheSearchPathIsKept() {
        IdempotentConsumer owner = inSchemas("shared", "shared");
        owner.prepare(true);
        assertThat(owner.handle("welcome-mail", "evt-9", () -> { })).isTrue();

        IdempotentConsumer consumer = inSchemas("app", "app,shared");
        consumer.prepare(true);

        assertThat(consumer.isProcessed("welcome-mail", "evt-9")).as("the records that were already there").isTrue();
    }

    private static IdempotentConsumer inSchemas(String schema, String searchPath) {
        jdbc.execute("CREATE SCHEMA IF NOT EXISTS " + schema);
        String url = POSTGRES.getJdbcUrl();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + searchPath,
                POSTGRES.getUsername(), POSTGRES.getPassword());
        return new IdempotentConsumer(new JdbcTemplate(dataSource), new DataSourceTransactionManager(dataSource), "ddk_processed_message",
                Clock.systemUTC());
    }
}
