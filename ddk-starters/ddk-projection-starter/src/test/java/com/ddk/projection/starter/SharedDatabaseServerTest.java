package com.ddk.projection.starter;

import com.ddk.projection.starter.internal.PendingRefreshes;
import com.ddk.test.containers.DdkContainers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Clock;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 几个服务用同一个账号连同一个数据库服务，各有各的库（MySQL）或 schema（PostgreSQL），表名相同：每个服务只看自己那张待刷新表。
 */
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("待刷新表：多个服务共用一个数据库服务")
class SharedDatabaseServerTest {

    private static final String TABLE = "ddk_projection_pending";

    @Container
    static final MySQLContainer MYSQL = DdkContainers.mysql();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Test
    @DisplayName("MySQL：另一个库里已经有同名的表，自己的库里照样建表")
    void everyMysqlDatabaseGetsItsOwnTable() {
        for (String database : List.of("service_a", "service_b")) {
            assertMarksIn(mysql(database), TABLE);
        }
    }

    @Test
    @DisplayName("MySQL：表名前缀是库名，表在那个库里时不再重复建")
    void aMysqlPrefixNamesTheDatabase() {
        DriverManagerDataSource owner = mysql("ops");
        assertMarksIn(owner, TABLE);

        PendingRefreshes prefixed = pending(mysql("service_c"), "ops." + TABLE);
        prefixed.prepare(true);
        assertThat(prefixed.count("orders")).isEqualTo(1);
    }

    @Test
    @DisplayName("PostgreSQL：另一个 schema 里已经有同名的表，自己的 schema 里照样建表")
    void everyPostgresSchemaGetsItsOwnTable() {
        for (String schema : List.of("service_a", "service_b")) {
            assertMarksIn(postgres(schema, schema), TABLE);
        }
    }

    @Test
    @DisplayName("PostgreSQL：表在 search_path 后面的 schema 里时继续用它，不在当前 schema 里另建一张")
    void aTableFurtherDownTheSearchPathIsKept() {
        assertMarksIn(postgres("shared", "shared"), TABLE);

        PendingRefreshes pending = pending(postgres("app", "app,shared"), TABLE);
        pending.prepare(true);

        assertThat(pending.count("orders")).as("the marks that were already there").isEqualTo(1);
    }

    private static void assertMarksIn(DriverManagerDataSource dataSource, String table) {
        PendingRefreshes pending = pending(dataSource, table);
        pending.prepare(true);
        pending.mark("orders", "", "1");
        assertThat(pending.count("orders")).isEqualTo(1);
        pending.prepare(true);
        assertThat(pending.count("orders")).as("a restart keeps the table").isEqualTo(1);
    }

    private static PendingRefreshes pending(DriverManagerDataSource dataSource, String table) {
        return new PendingRefreshes(new JdbcTemplate(dataSource), new DataSourceTransactionManager(dataSource), table, Clock.systemUTC());
    }

    private static DriverManagerDataSource mysql(String database) {
        return new DriverManagerDataSource("jdbc:mysql://" + MYSQL.getHost() + ":" + MYSQL.getMappedPort(3306) + "/" + database
                + "?createDatabaseIfNotExist=true", "root", MYSQL.getPassword());
    }

    private static DriverManagerDataSource postgres(String schema, String searchPath) {
        new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()))
                .execute("CREATE SCHEMA IF NOT EXISTS " + schema);
        String url = POSTGRES.getJdbcUrl();
        return new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + searchPath,
                POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
