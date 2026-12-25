package com.ddk.projection.starter.internal;

import com.ddk.core.internal.TableLookup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 待刷新表的结构：建表、补索引，以及从 0.8 的结构升级。表里的标记怎样流转见 {@link PendingRefreshes}。
 */
final class PendingTable {

    static final int MAX_ERROR_LENGTH = 500;

    static final int MAX_TENANT_LENGTH = 64;

    private static final Logger log = LoggerFactory.getLogger(PendingTable.class);

    private static final Pattern TABLE_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_.]*");

    private final JdbcTemplate jdbc;

    private final String table;

    /**
     * @throws IllegalArgumentException {@code table} 不是合法的表名；它会拼进 SQL
     */
    PendingTable(JdbcTemplate jdbc, String table) {
        if (!TABLE_NAME.matcher(table).matches()) {
            throw new IllegalArgumentException("Invalid pending refresh table name: " + table);
        }
        this.jdbc = jdbc;
        this.table = table;
    }

    /**
     * 建表语句。{@code tenant_id} 有默认值，滚动升级期间还没升级的旧实例插入标记时不会失败。
     * <p>
     * {@code CREATE TABLE IF NOT EXISTS} 适用于 MySQL、PostgreSQL、H2；其他数据库请自行建表并关闭自动初始化。
     */
    String schema() {
        return "CREATE TABLE IF NOT EXISTS " + table + " ("
                + "projection VARCHAR(100) NOT NULL, "
                + "tenant_id VARCHAR(" + MAX_TENANT_LENGTH + ") DEFAULT '' NOT NULL, "
                + "entity_id VARCHAR(200) NOT NULL, "
                + "version BIGINT NOT NULL, "
                + "generation VARCHAR(36), "
                + "claim_token VARCHAR(36), "
                + "claimed_until TIMESTAMP, "
                + "attempts INT NOT NULL, "
                + "available_at TIMESTAMP NOT NULL, "
                + "last_error VARCHAR(" + MAX_ERROR_LENGTH + "), "
                + "PRIMARY KEY (projection, tenant_id, entity_id))";
    }

    /**
     * 到期扫描用的索引：{@link PendingRefreshes#due} 按 {@code available_at} 过滤并排序，没有它时每次清扫都要扫全表再排序。
     * 不用 {@code IF NOT EXISTS}，MySQL 不支持；是否已经存在由 {@link #prepare} 查元数据判断。
     */
    String dueIndex() {
        String name = table.substring(table.lastIndexOf('.') + 1);
        return "CREATE INDEX " + name + "_due ON " + table + " (available_at)";
    }

    /**
     * 把待刷新表准备到当前的结构。
     * <p>
     * 表不存在时建表和到期索引。表存在但没有到期索引时：{@code initialize} 为 true 就补上，为 false 只记录警告，它只影响清扫的效率。
     * <p>
     * 表是旧结构（没有 {@code tenant_id}：0.8 或更早的 0.9 快照）时，主键要变，各数据库改主键的语法不同，所以复制重建：
     * 把旧表复制出来，按新结构重建，再把标记搬回去，已有的标记都算作没有租户。{@code initialize} 为 true 时直接执行；
     * 为 false 就启动失败，异常里给出这些语句，交给迁移工具。
     * <p>
     * 复制重建不是原子的（MySQL 的 DDL 会隐式提交），中途停下会留下副本表。启动时先检查副本，有就把上一次升级做完，
     * 而不是建一张空表、让副本里的标记无人处理。
     *
     * @throws IllegalStateException 表不存在、是旧结构或者有没做完的升级，并且不允许自动初始化
     */
    void prepare(boolean initialize) {
        Set<String> columns = columnsOf(table);
        Set<String> copyColumns = columnsOf(copyTable());
        if (!copyColumns.isEmpty()) {
            resumeUpgrade(columns, copyColumns, initialize);
            return;
        }
        if (columns.isEmpty()) {
            if (!initialize) {
                throw new IllegalStateException("Pending refresh table " + table + " does not exist. Create it with: " + schema() + "; " + dueIndex());
            }
            jdbc.execute(schema());
            jdbc.execute(dueIndex());
            return;
        }
        if (!columns.contains("tenant_id")) {
            List<String> upgrade = upgrade(columns);
            if (!initialize) {
                throw new IllegalStateException("Pending refresh table " + table + " has the structure of DDK 0.8 or an earlier 0.9 snapshot. "
                        + "Upgrade it with: " + String.join("; ", upgrade));
            }
            log.info("Upgrading pending refresh table {} to the current structure", table);
            upgrade.forEach(jdbc::execute);
            return;
        }
        prepareDueIndex(initialize);
    }

    /**
     * 复制重建。不用 {@code RENAME}：PostgreSQL 重命名表之后旧主键的索引名不变，新表建主键时会撞名。
     * 领取信息不搬：升级时没有 worker 在处理。
     */
    private List<String> upgrade(Set<String> columns) {
        String copy = copyTable();
        return List.of(
                "CREATE TABLE " + copy + " AS SELECT * FROM " + table,
                "DROP TABLE " + table,
                schema(),
                dueIndex(),
                restore(columns),
                "DROP TABLE " + copy);
    }

    /**
     * 上一次复制重建在中途停下，留下了副本表：
     * <ul>
     *     <li>旧表还在（停在删除旧表之前）：旧表是完整的，副本作废，从头再升级一次；</li>
     *     <li>旧表已经删了，或者新表已经建好（停在搬回标记之前或者搬到一半）：建好新表，把新表里还没有的标记从副本搬回来，再删掉副本。</li>
     * </ul>
     * 两种情况重复执行都安全。
     */
    private void resumeUpgrade(Set<String> columns, Set<String> copyColumns, boolean initialize) {
        List<String> statements = new ArrayList<>();
        if (!columns.isEmpty() && !columns.contains("tenant_id")) {
            statements.add("DROP TABLE " + copyTable());
            statements.addAll(upgrade(columns));
        } else {
            statements.add(schema());
            if (columns.isEmpty() || !leadingIndexColumns().contains("available_at")) {
                statements.add(dueIndex());
            }
            statements.add(restore(copyColumns));
            statements.add("DROP TABLE " + copyTable());
        }
        if (!initialize) {
            throw new IllegalStateException("An interrupted upgrade of pending refresh table " + table + " left " + copyTable()
                    + " behind. Finish it with: " + String.join("; ", statements));
        }
        log.warn("Finishing the interrupted upgrade of pending refresh table {} from {}", table, copyTable());
        statements.forEach(jdbc::execute);
    }

    /**
     * 把副本里的标记搬进新表，跳过新表里已经有的，所以可以重复执行。副本是 0.8 结构时没有租户和代次，补上空租户和一个代次。
     */
    private String restore(Set<String> copyColumns) {
        String tenant = copyColumns.contains("tenant_id") ? "c.tenant_id" : "''";
        String generation = copyColumns.contains("generation") ? "COALESCE(c.generation, CONCAT('upgraded-', c.version))" : "CONCAT('upgraded-', c.version)";
        return "INSERT INTO " + table + " (projection, tenant_id, entity_id, version, generation, attempts, available_at, last_error) "
                + "SELECT c.projection, " + tenant + ", c.entity_id, c.version, " + generation + ", c.attempts, c.available_at, c.last_error "
                + "FROM " + copyTable() + " c WHERE NOT EXISTS (SELECT 1 FROM " + table + " p "
                + "WHERE p.projection = c.projection AND p.tenant_id = " + tenant + " AND p.entity_id = c.entity_id)";
    }

    private String copyTable() {
        return table + "_upgrade";
    }

    private void prepareDueIndex(boolean initialize) {
        if (leadingIndexColumns().contains("available_at")) {
            return;
        }
        if (initialize) {
            jdbc.execute(dueIndex());
        } else {
            log.warn("Pending refresh table {} has no index on available_at, so every sweep scans the whole table. Add it with: {}",
                    table, dueIndex());
        }
    }

    private Set<String> columnsOf(String tableName) {
        return Objects.requireNonNull(jdbc.execute((ConnectionCallback<Set<String>>) connection -> TableLookup.columns(connection, tableName)));
    }

    private Set<String> leadingIndexColumns() {
        return Objects.requireNonNull(jdbc.execute((ConnectionCallback<Set<String>>) connection -> TableLookup.leadingIndexColumns(connection, table)));
    }
}
