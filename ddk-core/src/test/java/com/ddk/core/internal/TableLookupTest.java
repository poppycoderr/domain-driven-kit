package com.ddk.core.internal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MySQL 的库名前缀、PostgreSQL 的 schema 和 search_path 由事件与投影 starter 的容器测试覆盖。
 */
@DisplayName("表结构检查")
class TableLookupTest {

    private Connection connection;

    @BeforeEach
    void open() throws SQLException {
        connection = DriverManager.getConnection("jdbc:h2:mem:", "sa", "");
        execute("CREATE TABLE pending (Id VARCHAR(10), due_at TIMESTAMP, note VARCHAR(10), PRIMARY KEY (id))");
        execute("CREATE INDEX pending_due ON pending (due_at, note)");
    }

    @AfterEach
    void close() throws SQLException {
        connection.close();
    }

    @Test
    @DisplayName("列名和索引首列都转成小写；索引的后续列不算")
    void readsColumnsAndLeadingIndexColumns() throws SQLException {
        assertThat(TableLookup.columns(connection, "pending")).containsExactly("id", "due_at", "note");
        assertThat(TableLookup.leadingIndexColumns(connection, "pending")).containsExactlyInAnyOrder("id", "due_at");
    }

    @Test
    @DisplayName("加了引号、保留小写的表名也能找到")
    void findsATableStoredInLowerCase() throws SQLException {
        execute("CREATE TABLE \"quoted\" (a INT)");

        assertThat(TableLookup.columns(connection, "quoted")).containsExactly("a");
    }

    @Test
    @DisplayName("别的 schema 里有同名的表时不算；带上前缀才能找到")
    void looksOnlyInTheCurrentSchema() throws SQLException {
        execute("CREATE SCHEMA other");
        execute("CREATE TABLE other.inbox (a INT)");

        assertThat(TableLookup.columns(connection, "inbox")).isEmpty();
        assertThat(TableLookup.leadingIndexColumns(connection, "inbox")).isEmpty();
        assertThat(TableLookup.columns(connection, "other.inbox")).containsExactly("a");
    }

    private void execute(String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
