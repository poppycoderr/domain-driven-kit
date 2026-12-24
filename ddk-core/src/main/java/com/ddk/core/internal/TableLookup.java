package com.ddk.core.internal;

import org.jspecify.annotations.Nullable;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * 查一张表有哪些列和索引，供 starter 启动时判断要不要建表、补索引。
 * <p>
 * 只查语句实际会用到的那个库和 schema。查账号看得见的所有库会出错：同一个数据库服务上别的应用有同名的表时，会以为表已经存在。
 * 表名带前缀时，前缀在 MySQL 里是库名（catalog），在 PostgreSQL、H2 里是 schema。
 * <p>
 * PostgreSQL 的 {@code search_path} 可以有多个 schema，表不一定在当前的那个里。当前 schema 里没有、语句却能用到这张表时，
 * 再到所有 schema 里找，否则会在当前 schema 里另建一张，盖住原来的表和里面的数据。
 * <p>
 * 表名会拼进 SQL，由调用方保证它是合法的标识符。
 */
public final class TableLookup {

    /**
     * 不同数据库对未加引号的标识符大小写处理不同，依次按原样、大写、小写查。
     */
    private static final List<UnaryOperator<String>> SPELLINGS = List.of(
            UnaryOperator.identity(), name -> name.toUpperCase(Locale.ROOT), name -> name.toLowerCase(Locale.ROOT));

    private TableLookup() {
    }

    /**
     * @return 小写的列名，表不存在时为空
     */
    public static Set<String> columns(Connection connection, String table) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        return search(connection, table, (catalog, schema, name) -> metaData.getColumns(catalog, schema, name, null), rows -> true);
    }

    /**
     * @return 各个索引第一列的小写列名，表不存在或没有索引时为空
     */
    public static Set<String> leadingIndexColumns(Connection connection, String table) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        return search(connection, table, (catalog, schema, name) -> metaData.getIndexInfo(catalog, schema, name, false, true),
                rows -> rows.getShort("ORDINAL_POSITION") == 1);
    }

    private static Set<String> search(Connection connection, String table, Query query, Filter filter) throws SQLException {
        int dot = table.lastIndexOf('.');
        String prefix = dot < 0 ? null : table.substring(0, dot);
        String name = table.substring(dot + 1);
        if (!connection.getMetaData().supportsSchemasInTableDefinitions()) {
            return find(query, filter, prefix == null ? connection.getCatalog() : prefix, null, name);
        }
        Set<String> found = find(query, filter, connection.getCatalog(), prefix == null ? connection.getSchema() : prefix, name);
        if (found.isEmpty() && prefix == null && resolves(connection, table)) {
            return find(query, filter, connection.getCatalog(), null, name);
        }
        return found;
    }

    private static Set<String> find(Query query, Filter filter, @Nullable String catalog, @Nullable String schema, String name)
            throws SQLException {
        for (UnaryOperator<String> spelling : SPELLINGS) {
            for (String spelledSchema : schema == null ? new @Nullable String[] {null} : new @Nullable String[] {schema, spelling.apply(schema)}) {
                Set<String> found = new LinkedHashSet<>();
                try (ResultSet rows = query.run(catalog, spelledSchema, spelling.apply(name))) {
                    while (rows.next()) {
                        String column = rows.getString("COLUMN_NAME");
                        if (column != null && filter.test(rows)) {
                            found.add(column.toLowerCase(Locale.ROOT));
                        }
                    }
                }
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        return Set.of();
    }

    private static boolean resolves(Connection connection, String table) {
        try (Statement statement = connection.createStatement(); ResultSet ignored = statement.executeQuery("SELECT 1 FROM " + table + " WHERE 1 = 0")) {
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    @FunctionalInterface
    private interface Query {

        ResultSet run(@Nullable String catalog, @Nullable String schema, String table) throws SQLException;
    }

    @FunctionalInterface
    private interface Filter {

        boolean test(ResultSet rows) throws SQLException;
    }
}
