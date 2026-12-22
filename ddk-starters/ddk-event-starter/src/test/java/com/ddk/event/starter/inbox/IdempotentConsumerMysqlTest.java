package com.ddk.event.starter.inbox;

import com.ddk.test.containers.DdkContainers;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import java.time.Clock;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MySQL 不支持 {@code CREATE INDEX IF NOT EXISTS}，这里验证到期索引按元数据判断后只建一次，分批清理的行值 {@code IN} 能执行。
 */
@Testcontainers(disabledWithoutDocker = true)
class IdempotentConsumerMysqlTest {

    @Container
    static final MySQLContainer MYSQL = DdkContainers.mysql();

    private static JdbcTemplate jdbc;

    private static DataSourceTransactionManager transactionManager;

    @BeforeAll
    static void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        transactionManager = new DataSourceTransactionManager(dataSource);
        jdbc = new JdbcTemplate(dataSource);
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

    private static DriverManagerDataSource root(String database) {
        return new DriverManagerDataSource("jdbc:mysql://" + MYSQL.getHost() + ":" + MYSQL.getMappedPort(3306) + "/" + database
                + "?createDatabaseIfNotExist=true", "root", MYSQL.getPassword());
    }
}
