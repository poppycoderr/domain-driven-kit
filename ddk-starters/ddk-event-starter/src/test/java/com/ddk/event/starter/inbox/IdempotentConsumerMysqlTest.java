package com.ddk.event.starter.inbox;

import com.ddk.test.containers.DdkContainers;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MySQL 不支持 {@code CREATE INDEX IF NOT EXISTS}，这里验证到期索引按元数据判断后只建一次，分批清理的行值 {@code IN} 能执行。
 */
@Testcontainers(disabledWithoutDocker = true)
class IdempotentConsumerMysqlTest {

    @Container
    static final MySQLContainer MYSQL = DdkContainers.mysql();

    private static HikariDataSource pool;

    private static JdbcTemplate jdbc;

    private static DataSourceTransactionManager transactionManager;

    @BeforeAll
    static void setUp() {
        pool = new HikariDataSource();
        pool.setJdbcUrl(MYSQL.getJdbcUrl());
        pool.setUsername(MYSQL.getUsername());
        pool.setPassword(MYSQL.getPassword());
        transactionManager = new DataSourceTransactionManager(pool);
        jdbc = new JdbcTemplate(pool);
    }

    @AfterAll
    static void closePool() {
        pool.close();
    }

    @Test
    void purgesInBatchesAndKeepsRecentRecords() {
        InboxCleanupChecks.purgesInBatchesAndKeepsRecentRecords(jdbc, transactionManager);
    }

    @Test
    void addsTheExpiryIndexOnlyWhenAllowed() {
        InboxCleanupChecks.addsTheExpiryIndexOnlyWhenAllowed(jdbc, transactionManager);
    }

    @Test
    @DisplayName("同一个账号看得见的另一个库里有同名的表和索引，不影响在自己的库里建索引")
    void anotherDatabaseWithTheSameTableDoesNotHideAMissingIndex() {
        for (String database : List.of("service_a", "service_b")) {
            DriverManagerDataSource dataSource = root(database);
            new IdempotentConsumer(new JdbcTemplate(dataSource), new DataSourceTransactionManager(dataSource), "ddk_processed_message",
                    Clock.systemUTC()).prepare(true);
        }

        assertThat(new JdbcTemplate(root("service_b")).queryForObject("SELECT COUNT(*) FROM information_schema.statistics "
                + "WHERE table_schema = 'service_b' AND index_name = 'ddk_processed_message_expiry'", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("在可重复读的事务里清理：别的实例已经删掉的记录仍然查得到，清理照样结束")
    @Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void purgingInsideATransactionEndsWhenAnotherInstanceWasFaster() {
        IdempotentConsumer consumer = new IdempotentConsumer(jdbc, transactionManager, "raced_processed", Clock.systemUTC());
        consumer.prepare(true);
        for (int i = 0; i < 4; i++) {
            jdbc.update("INSERT INTO raced_processed (consumer, message_id, processed_at) VALUES ('mail', ?, '2020-01-01 00:00:00')", "evt-" + i);
        }

        Integer purged = new TransactionTemplate(transactionManager).execute(status -> {
            jdbc.queryForObject("SELECT COUNT(*) FROM raced_processed", Integer.class);
            deleteAsAnotherInstance();
            return consumer.purgeOlderThan(Duration.ofDays(1), 2);
        });

        assertThat(purged).isZero();
    }

    private static void deleteAsAnotherInstance() {
        try (Connection other = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
                Statement statement = other.createStatement()) {
            statement.executeUpdate("DELETE FROM raced_processed");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static DriverManagerDataSource root(String database) {
        return new DriverManagerDataSource("jdbc:mysql://" + MYSQL.getHost() + ":" + MYSQL.getMappedPort(3306) + "/" + database
                + "?createDatabaseIfNotExist=true", "root", MYSQL.getPassword());
    }
}
