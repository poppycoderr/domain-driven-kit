package com.ddk.projection.starter;

import com.ddk.test.containers.DdkContainers;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import javax.sql.DataSource;

@Testcontainers(disabledWithoutDocker = true)
@DisplayName("投影刷新协议（MySQL）")
class RefreshProtocolMysqlTest extends RefreshProtocolTest {

    @Container
    static final MySQLContainer MYSQL = DdkContainers.mysql();

    /**
     * 协议测试对数据库的访问很碎。每条语句都新建连接的话，本机经端口转发连接容器时偶尔会有一次建连卡住几十秒，让测试超时。
     */
    private static HikariDataSource pool;

    @BeforeAll
    static void openPool() {
        pool = new HikariDataSource();
        pool.setJdbcUrl(MYSQL.getJdbcUrl());
        pool.setUsername(MYSQL.getUsername());
        pool.setPassword(MYSQL.getPassword());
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
