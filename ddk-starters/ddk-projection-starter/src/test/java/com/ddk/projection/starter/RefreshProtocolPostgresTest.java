package com.ddk.projection.starter;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;

@Testcontainers(disabledWithoutDocker = true)
@DisplayName("投影刷新协议（PostgreSQL）")
class RefreshProtocolPostgresTest extends RefreshProtocolTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    /**
     * 协议测试对数据库的访问很碎。每条语句都新建连接的话，本机经端口转发连接容器时偶尔会有一次建连卡住几十秒，让测试超时。
     */
    private static HikariDataSource pool;

    @BeforeAll
    static void openPool() {
        pool = new HikariDataSource();
        pool.setJdbcUrl(POSTGRES.getJdbcUrl());
        pool.setUsername(POSTGRES.getUsername());
        pool.setPassword(POSTGRES.getPassword());
    }

    @AfterAll
    static void closePool() {
        pool.close();
    }

    @Override
    protected DataSource dataSource() {
        return pool;
    }
}
