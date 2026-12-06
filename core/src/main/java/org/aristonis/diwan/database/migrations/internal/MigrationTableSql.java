package org.aristonis.diwan.database.migrations.internal;

import java.util.Arrays;
import org.aristonis.diwan.database.Internal;

/**
 * Builds the SQL for one migrations table, whose name is already checked, seen from one group.
 *
 * <p>With the {@code group_name} column present, every read, update and delete is limited to the
 * group's rows: {@code group_name = ?} for a group, {@code group_name is null} without one. Without
 * the column and without a group no filter is added, which is the SQL of a table that predates
 * groups. Without the column and with a group there is nothing to read, so the caller must not
 * run these statements.
 *
 * <p>The group value is the only binding the filter adds. {@link #groupArgs(int)} gives it for
 * the filter's places in a statement, and each statement says where those places are.
 */
@Internal
public final class MigrationTableSql {

    /** The column that holds the group of a migration row, never named {@code group}: a keyword. */
    @Internal
    public static final String GROUP_COLUMN = "group_name";

    private final String table;
    private final String group;
    private final boolean hasGroupColumn;

    /**
     * Creates the SQL for a table without groups, as it was before groups existed.
     *
     * @param table the full table name, already passed through {@link MigrationNames#checkTable}
     */
    @Internal
    public MigrationTableSql(String table) {
        this(table, null, false);
    }

    /**
     * Creates the SQL for a table seen from one group.
     *
     * @param table the full table name, already passed through {@link MigrationNames#checkTable}
     * @param group the group name, already passed through {@link MigrationNames#checkGroup}, or
     *     {@code null} for the rows that belong to no group
     * @param hasGroupColumn whether the table has the {@value #GROUP_COLUMN} column right now
     */
    @Internal
    public MigrationTableSql(String table, String group, boolean hasGroupColumn) {
        this.table = table;
        this.group = group;
        this.hasGroupColumn = hasGroupColumn;
    }

    /**
     * Tells whether the group's rows can exist: a group needs the column, no group always can.
     *
     * @return {@code true} if the statements of this class may be run
     */
    @Internal
    public boolean isReadable() {
        return group == null || hasGroupColumn;
    }

    /**
     * Gives the group filter's bindings.
     *
     * @param times how many times the statement holds the filter
     * @return the group name repeated {@code times} times; empty if the statement has no filter or
     *     the filter is {@code group_name is null}
     */
    @Internal
    public Object[] groupArgs(int times) {
        if (group == null || !hasGroupColumn) {
            return new Object[0];
        }
        Object[] args = new Object[times];
        Arrays.fill(args, group);
        return args;
    }

    // Empty on a table without the group column: an ungrouped caller then reads every row as before, and
    // a grouped caller never reaches a query, because its reads are skipped first.
    private String filter() {
        if (!hasGroupColumn) {
            return "";
        }
        return group == null ? GROUP_COLUMN + " is null" : GROUP_COLUMN + " = ?";
    }

    private static String where(String... conditions) {
        StringBuilder text = new StringBuilder();
        for (String condition : conditions) {
            if (!condition.isEmpty()) {
                text.append(text.length() == 0 ? " where " : " and ").append(condition);
            }
        }
        return text.toString();
    }

    /**
     * Selects the migration names in run order. Bindings: the group.
     *
     * @return the SQL
     */
    @Internal
    public String ran() {
        return "select migration from " + table + where(filter()) + " order by batch asc, migration asc";
    }

    /**
     * Selects the migration names with their batches. Bindings: the group.
     *
     * @return the SQL
     */
    @Internal
    public String ranWithBatches() {
        return "select migration, batch from " + table + where(filter()) + " order by batch asc, migration asc";
    }

    /**
     * Selects the latest migrations. Bindings: the group, then the row limit.
     *
     * @return the SQL
     */
    @Internal
    public String latest() {
        return "select migration, batch, checksum from " + table + where(filter(), "batch >= 1")
                + " order by batch desc, migration desc limit ?";
    }

    /**
     * Selects one batch. Bindings: the group, then the batch number.
     *
     * @return the SQL
     */
    @Internal
    public String byBatch() {
        return "select migration, batch, checksum from " + table + where(filter(), "batch = ?")
                + " order by migration desc";
    }

    /**
     * Selects the last batch. Bindings: the group twice (the filter is in the statement and in its
     * subquery).
     *
     * @return the SQL
     */
    @Internal
    public String last() {
        return "select migration, batch, checksum from " + table
                + where(filter(), "batch = (select max(batch) from " + table + where(filter()) + ")")
                + " order by migration desc";
    }

    /**
     * Selects the highest batch number. Bindings: the group.
     *
     * @return the SQL
     */
    @Internal
    public String lastBatch() {
        return "select max(batch) from " + table + where(filter());
    }

    /**
     * Inserts a row. Bindings: name, batch, checksum, then the group name (or {@code null}) when the
     * statement has the column.
     *
     * <p>A group always writes the column, so a table without it fails on the column name, not
     * silently without the group.
     *
     * @return the SQL
     */
    @Internal
    public String log() {
        if (hasGroupColumn || group != null) {
            return "insert into " + table + " (migration, batch, checksum, " + GROUP_COLUMN
                    + ") values (?, ?, ?, ?)";
        }
        return "insert into " + table + " (migration, batch, checksum) values (?, ?, ?)";
    }

    /**
     * Tells whether {@link #log()} has a fourth binding for the group name.
     *
     * @return {@code true} if the insert writes the group column
     */
    @Internal
    public boolean logsGroup() {
        return hasGroupColumn || group != null;
    }

    /**
     * Returns the group name the insert writes.
     *
     * @return the group name, or {@code null} for no group
     */
    @Internal
    public String group() {
        return group;
    }

    /**
     * Selects checksums. Bindings: the group.
     *
     * @return the SQL
     */
    @Internal
    public String checksums() {
        return "select migration, checksum from " + table + where(filter()) + " order by batch asc, migration asc";
    }

    /**
     * Updates a checksum. Bindings: checksum, migration name, then the group.
     *
     * @return the SQL
     */
    @Internal
    public String setChecksum() {
        return "update " + table + " set checksum = ?" + where("migration = ?", filter());
    }

    /**
     * Deletes a row. Bindings: migration name, then the group.
     *
     * @return the SQL
     */
    @Internal
    public String delete() {
        return "delete from " + table + where("migration = ?", filter());
    }

    /**
     * Selects the group of the row that holds a migration name, whichever group it is in.
     * Bindings: the migration name. Needs the column.
     *
     * @return the SQL
     */
    @Internal
    public String groupOf() {
        return "select " + GROUP_COLUMN + " from " + table + " where migration = ?";
    }

    /**
     * Selects every migration name with its group, whichever group it is in. No bindings. Needs the
     * column.
     *
     * @return the SQL
     */
    @Internal
    public String namesWithGroups() {
        return "select migration, " + GROUP_COLUMN + " from " + table;
    }

    @Internal
    public String table() {
        return table;
    }
}
