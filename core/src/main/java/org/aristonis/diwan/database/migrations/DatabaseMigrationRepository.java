package org.aristonis.diwan.database.migrations;

import org.aristonis.diwan.database.migrations.internal.MigrationNames;
import org.aristonis.diwan.database.migrations.internal.MigrationTableSql;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.Row;
import org.aristonis.diwan.database.Rows;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.schema.Schema;

/**
 * Keeps the migrations table through a {@link Schema} and its connection.
 *
 * <p>The table has Laravel's layout: an auto-increment {@code id}, a unique {@code migration}
 * name of up to 191 characters, a {@code batch} number and a nullable {@code checksum} of up to 64
 * characters, then a nullable {@code group_name} of up to 63 characters with an index on
 * ({@code group_name}, {@code batch}). The schema builder creates, checks and
 * drops it; reads and writes are plain SQL with every value sent as a binding, and only the checked
 * table name is part of the SQL text.
 *
 * <p>A repository with a group reads and writes only the rows of that group, and one without a
 * group only the rows that have none. A table made before groups existed has no {@code group_name}
 * column; it is read as if every row had no group, a repository with a group reads nothing from it,
 * and {@link #ensureGroupColumn()} adds the column. Whether the column exists is looked up on every
 * call, never kept, so an upgrade by another process is seen at once.
 *
 * <p>Instances are immutable and as safe to share between threads as the connection they use.
 *
 * <p>Tested against SQLite. The reads use {@code limit}, so SQL Server and Oracle are not supported
 * yet.
 *
 * @implNote Inside {@link Connection#pretend} nothing reaches the database, so reads return empty
 *     results and {@link #repositoryExists()} returns {@code false}. Read the repository outside
 *     the pretend callback.
 */
public final class DatabaseMigrationRepository implements MigrationRepository {

    /** The table name used when none is given, as in Laravel. */
    public static final String DEFAULT_TABLE = "migrations";

    private static final List<String> GROUP_INDEX = Arrays.asList(MigrationTableSql.GROUP_COLUMN, "batch");

    private final Schema schema;
    private final Connection connection;
    private final String baseTable;
    private final String table;
    private final String group;
    // Column state fixed by on(); null means it is looked up on every call.
    private final Boolean fixedHasGroupColumn;
    private volatile boolean isGroupColumnSeen;

    /**
     * Creates a repository on the {@value #DEFAULT_TABLE} table.
     *
     * @param schema the schema builder of the connection that holds the table, never {@code null};
     *     the connection's table prefix is added to the name
     * @throws NullPointerException if {@code schema} is {@code null}
     * @throws IllegalArgumentException if the prefixed name breaks the rule of
     *     {@link #DatabaseMigrationRepository(Schema, String)}
     */
    public DatabaseMigrationRepository(Schema schema) {
        this(schema, DEFAULT_TABLE);
    }

    /**
     * Creates a repository on a named table.
     *
     * @param schema the schema builder of the connection that holds the table, never {@code null};
     *     the connection's table prefix is added to the name
     * @param table the table name without prefix, never {@code null}
     * @throws NullPointerException if an argument is {@code null}
     * @throws IllegalArgumentException if the prefixed name is not lowercase letters, digits and
     *     underscores starting with a letter or underscore, or is longer than 63 characters
     */
    public DatabaseMigrationRepository(Schema schema, String table) {
        this(schema, table, null);
    }

    /**
     * Creates a repository on a named table that sees only the rows of one group.
     *
     * @param schema the schema builder of the connection that holds the table, never {@code null};
     *     the connection's table prefix is added to the name
     * @param table the table name without prefix, never {@code null}
     * @param group the group name, or {@code null} for the rows that belong to no group; lowercase
     *     letters, digits and underscores, 1 to 63 characters
     * @throws NullPointerException if {@code schema} or {@code table} is {@code null}
     * @throws IllegalArgumentException if the prefixed table name breaks the rule of
     *     {@link #DatabaseMigrationRepository(Schema, String)}, or the group name breaks the rule above
     */
    public DatabaseMigrationRepository(Schema schema, String table, String group) {
        this(schema, table, group, null);
    }

    private DatabaseMigrationRepository(Schema schema, String table, String group, Boolean fixedHasGroupColumn) {
        this.fixedHasGroupColumn = fixedHasGroupColumn;
        this.schema = Objects.requireNonNull(schema, "schema");
        this.connection = schema.connection();
        this.baseTable = Objects.requireNonNull(table, "table");
        this.table = MigrationNames.checkTable(connection.getTablePrefix() + table);
        this.group = group == null ? null : MigrationNames.checkGroup(group);
    }

    /**
     * Returns a repository on the same table and group that works through another schema builder,
     * such as the one of a transaction.
     *
     * <p>Whether the table has the {@code group_name} column is read once, here, through this
     * repository's own connection, and the new repository keeps that answer; a repository that
     * already holds a kept answer passes it on without reading again. It runs no catalog
     * query of its own, so it is safe inside a transaction on a connection that cannot take a second
     * statement. Call {@code on} again after {@link #ensureGroupColumn()} to see a column added since.
     *
     * @param other the schema builder to use, never {@code null}
     * @return a new repository, never {@code null}
     * @throws NullPointerException if {@code other} is {@code null}
     * @throws IllegalArgumentException if the prefix of {@code other}'s connection makes the table
     *     name invalid
     */
    public DatabaseMigrationRepository on(Schema other) {
        Objects.requireNonNull(other, "other");
        return new DatabaseMigrationRepository(other, baseTable, group, hasGroupColumn());
    }

    /**
     * Returns the group the repository sees.
     *
     * @return the group name, or empty for the rows that belong to no group
     */
    public Optional<String> group() {
        return Optional.ofNullable(group);
    }

    /**
     * Returns the schema builder the repository works through.
     *
     * @return the schema builder, never {@code null}
     */
    public Schema schema() {
        return schema;
    }

    /**
     * Returns the table name without the connection's prefix.
     *
     * @return the name, never {@code null}
     */
    public String baseTable() {
        return baseTable;
    }

    /**
     * Returns the full table name, prefix included.
     *
     * @return the table name, never {@code null}
     */
    public String table() {
        return table;
    }

    @Override
    public List<String> getRan() {
        MigrationTableSql sql = sql();
        List<String> names = new ArrayList<>();
        if (!sql.isReadable()) {
            return Collections.emptyList();
        }
        for (Row row : guarded(false, () -> connection.select(sql.ran(), sql.groupArgs(1)))) {
            names.add(text(column(row, 0)));
        }
        return Collections.unmodifiableList(names);
    }

    @Override
    public List<MigrationEntry> getMigrations(int steps) {
        if (steps < 1) {
            throw new IllegalArgumentException("Steps must be at least 1");
        }
        MigrationTableSql sql = sql();
        if (!sql.isReadable()) {
            return Collections.emptyList();
        }
        return entries(guarded(true, () -> connection.select(sql.latest(), join(sql.groupArgs(1), steps))));
    }

    @Override
    public List<MigrationEntry> getMigrationsByBatch(int batch) {
        MigrationTableSql sql = sql();
        if (!sql.isReadable()) {
            return Collections.emptyList();
        }
        return entries(guarded(true, () -> connection.select(sql.byBatch(), join(sql.groupArgs(1), batch))));
    }

    @Override
    public List<MigrationEntry> getLast() {
        MigrationTableSql sql = sql();
        if (!sql.isReadable()) {
            return Collections.emptyList();
        }
        return entries(guarded(true, () -> connection.select(sql.last(), sql.groupArgs(2))));
    }

    @Override
    public Map<String, Integer> getMigrationBatches() {
        MigrationTableSql sql = sql();
        Map<String, Integer> batches = new LinkedHashMap<>();
        if (!sql.isReadable()) {
            return Collections.emptyMap();
        }
        for (Row row : guarded(false, () -> connection.select(sql.ranWithBatches(), sql.groupArgs(1)))) {
            batches.put(text(column(row, 0)), intValue(column(row, 1)));
        }
        return Collections.unmodifiableMap(batches);
    }

    /**
     * {@inheritDoc}
     *
     * <p>On PostgreSQL a failed insert aborts the surrounding transaction, so the clash text may not
     * be readable there; the name check before any migration runs is the main guard.
     *
     * @throws IllegalStateException if the table has no {@code checksum} column because it was
     *     created before checksums existed, or the repository has a group and the table has no
     *     {@code group_name} column (call {@link #ensureGroupColumn()} first); the message gives the
     *     one statement to run. Also if another group already holds a migration of this name; the
     *     message names the migration and both groups
     */
    @Override
    public void log(String name, int batch, String checksum) {
        MigrationEntry entry = new MigrationEntry(name, batch, Optional.ofNullable(checksum));
        MigrationTableSql sql = sql();
        Object[] values = sql.logsGroup()
                ? new Object[] {entry.name(), entry.batch(), entry.checksum().orElse(null), sql.group()}
                : new Object[] {entry.name(), entry.batch(), entry.checksum().orElse(null)};
        try {
            guarded(true, () -> connection.insert(sql.log(), values));
        } catch (QueryException failure) {
            throw clashOrOriginal(sql, entry.name(), failure);
        }
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalStateException if the table has no {@code checksum} column because it was
     *     created before checksums existed; the message gives the one statement to run
     */
    @Override
    public Map<String, Optional<String>> checksums() {
        MigrationTableSql sql = sql();
        Map<String, Optional<String>> checksums = new LinkedHashMap<>();
        if (!sql.isReadable()) {
            return Collections.emptyMap();
        }
        for (Row row : guarded(true, () -> connection.select(sql.checksums(), sql.groupArgs(1)))) {
            Object stored = column(row, 1);
            checksums.put(text(column(row, 0)), Optional.ofNullable(stored == null ? null : stored.toString()));
        }
        return Collections.unmodifiableMap(checksums);
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalStateException if the table has no {@code checksum} column because it was
     *     created before checksums existed; the message gives the one statement to run
     */
    @Override
    public void setChecksum(String name, Optional<String> checksum) {
        Objects.requireNonNull(name, "name");
        String value = Objects.requireNonNull(checksum, "checksum").orElse(null);
        MigrationTableSql sql = sql();
        if (sql.isReadable()) {
            guarded(true, () -> connection.update(sql.setChecksum(), join(new Object[] {value, name}, sql.groupArgs(1))));
        }
    }

    @Override
    public void delete(String name) {
        Objects.requireNonNull(name, "name");
        MigrationTableSql sql = sql();
        if (sql.isReadable()) {
            guarded(false, () -> connection.delete(sql.delete(), join(new Object[] {name}, sql.groupArgs(1))));
        }
    }

    @Override
    public int getLastBatchNumber() {
        MigrationTableSql sql = sql();
        if (!sql.isReadable()) {
            return 0;
        }
        return guarded(false, () -> connection.scalar(sql.lastBatch(), sql.groupArgs(1)))
                .map(DatabaseMigrationRepository::intValue).orElse(0);
    }

    @Override
    public int getNextBatchNumber() {
        return getLastBatchNumber() + 1;
    }

    @Override
    public void createRepository() {
        schema.create(baseTable, blueprint -> {
            blueprint.id();
            blueprint.string("migration", MigrationNames.MAX_NAME_LENGTH).unique();
            blueprint.integer("batch");
            blueprint.string("checksum", MigrationChecksum.LENGTH).nullable();
            blueprint.string(MigrationTableSql.GROUP_COLUMN, MigrationNames.MAX_GROUP_LENGTH).nullable();
            blueprint.index(MigrationTableSql.GROUP_COLUMN, "batch");
        });
    }

    /**
     * Adds the {@code group_name} column and its index to a table made before groups existed, and
     * repairs a missing index when the column is there.
     *
     * <p>Does nothing when both exist, when the table does not exist, and inside
     * {@link Connection#pretend}, where the table is never seen. Call it under the migration lock,
     * once at the start of each locked call of a grouped migrator; a repository without a group
     * never needs it. When the change fails because another process made it first, the table is
     * checked again and the call returns normally if the column and the index are now both there;
     * without the lock this is the only protection, so the first grouped run on an old table should
     * hold the migration lock.
     *
     * @throws org.aristonis.diwan.database.exception.QueryException if the database refuses the
     *     change
     */
    public void ensureGroupColumn() {
        if (!repositoryExists()) {
            return;
        }
        boolean hasColumn = schema.hasColumn(baseTable, MigrationTableSql.GROUP_COLUMN);
        if (hasColumn && schema.hasIndex(baseTable, GROUP_INDEX)) {
            return;
        }
        try {
            schema.table(baseTable, blueprint -> {
                if (!hasColumn) {
                    blueprint.string(MigrationTableSql.GROUP_COLUMN, MigrationNames.MAX_GROUP_LENGTH).nullable();
                }
                blueprint.index(MigrationTableSql.GROUP_COLUMN, "batch");
            });
        } catch (QueryException failure) {
            if (!isGroupColumnComplete()) {
                throw failure;
            }
        }
    }

    private boolean isGroupColumnComplete() {
        return schema.hasColumn(baseTable, MigrationTableSql.GROUP_COLUMN) && schema.hasIndex(baseTable, GROUP_INDEX);
    }

    /**
     * {@inheritDoc}
     *
     * @implNote The first call on a connection may borrow one extra database connection to read the
     *     database's name. With a pool of one connection, make that first call outside a
     *     transaction.
     */
    @Override
    public boolean repositoryExists() {
        return schema.hasTable(baseTable);
    }

    @Override
    public void deleteRepository() {
        schema.drop(baseTable);
    }

    /**
     * Fails with the statement to run when the table was created before checksums existed.
     *
     * @throws IllegalStateException if the table exists without a {@code checksum} column
     */
    void requireChecksumColumn() {
        if (!schema.hasColumn(baseTable, "checksum")) {
            throw missingColumn("checksum", MigrationChecksum.LENGTH, null);
        }
    }

    /**
     * Refuses names that the table already holds in another group, before anything runs.
     *
     * <p>The unique index on the name is global, so a name recorded for one group, or for no group,
     * cannot be recorded for another. Does nothing when the table has no {@code group_name} column,
     * because then no row belongs to a group.
     *
     * @param names the migration names about to be recorded, never {@code null}
     * @throws IllegalStateException naming the migration and both groups when one of the names is
     *     recorded in a different group than the repository's
     * @throws QueryException if reading the table fails
     */
    void requireNamesFreeInOtherGroups(Collection<String> names) {
        if (names.isEmpty() || !hasGroupColumn()) {
            return;
        }
        Set<String> wanted = new HashSet<>(names);
        for (Row row : connection.select(sql().namesWithGroups())) {
            String name = text(column(row, 0));
            Object stored = column(row, 1);
            String otherGroup = stored == null ? null : stored.toString();
            if (wanted.contains(name) && !Objects.equals(otherGroup, group)) {
                throw clash(name, otherGroup, group, null);
            }
        }
    }

    private MigrationTableSql sql() {
        return new MigrationTableSql(table, group, hasGroupColumn());
    }

    // A missing column is looked up again on the next call, because another process can add it while
    // this object lives; once seen, the column stays. A lookup that is empty in pretend mode only turns
    // a grouped read into an empty result. A driver that cannot list columns has no groups.
    private boolean hasGroupColumn() {
        if (fixedHasGroupColumn != null) {
            return fixedHasGroupColumn;
        }
        if (isGroupColumnSeen) {
            return true;
        }
        boolean hasColumn;
        try {
            hasColumn = schema.hasColumn(baseTable, MigrationTableSql.GROUP_COLUMN);
        } catch (UnsupportedOperationException unsupported) {
            if (group != null) {
                throw unsupported;
            }
            return false;
        }
        isGroupColumnSeen = hasColumn;
        return hasColumn;
    }

    private static Object[] join(Object[] first, Object... second) {
        Object[] all = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, all, first.length, second.length);
        return all;
    }

    // A failed statement may mean an old table, so the catalog is read after the failure to name the
    // missing column. Reading it only then keeps pretend mode, where every catalog read is empty, from
    // being misjudged.
    private <T> T guarded(boolean isUsingChecksum, Supplier<T> statement) {
        try {
            return statement.get();
        } catch (QueryException failure) {
            try {
                if (repositoryExists()) {
                    if (isUsingChecksum && !schema.hasColumn(baseTable, "checksum")) {
                        throw missingColumn("checksum", MigrationChecksum.LENGTH, failure);
                    }
                    if (group != null && !schema.hasColumn(baseTable, MigrationTableSql.GROUP_COLUMN)) {
                        throw missingColumn(MigrationTableSql.GROUP_COLUMN, MigrationNames.MAX_GROUP_LENGTH, failure);
                    }
                }
            } catch (IllegalStateException named) {
                throw named;
            } catch (RuntimeException probeFailure) {
                failure.addSuppressed(probeFailure);
                throw failure;
            }
            throw failure;
        }
    }

    // The unique index on the name is global, so a failed insert may be another group's row. The row is
    // read only after the failure; if that read fails too, the original error is the one to report.
    private RuntimeException clashOrOriginal(MigrationTableSql sql, String name, QueryException failure) {
        try {
            for (Row row : connection.select(sql.groupOf(), name)) {
                Object other = column(row, 0);
                String otherGroup = other == null ? null : other.toString();
                if (!Objects.equals(otherGroup, group)) {
                    return clash(name, otherGroup, group, failure);
                }
            }
        } catch (RuntimeException lookupFailure) {
            failure.addSuppressed(lookupFailure);
        }
        return failure;
    }

    private static IllegalStateException clash(String name, String otherGroup, String ourGroup, Throwable cause) {
        return new IllegalStateException("The migration " + name + " is already recorded in "
                + describe(otherGroup) + ", so it cannot be recorded in " + describe(ourGroup)
                + "; migration names must be unique across groups", cause);
    }

    private static String describe(String groupName) {
        return groupName == null ? "no group" : "group " + groupName;
    }

    private IllegalStateException missingColumn(String column, int length, Throwable cause) {
        String reason = "checksum".equals(column) ? "it was created before checksums existed"
                : "it was created before migration groups existed; call ensureGroupColumn() first";
        return new IllegalStateException("The migrations table " + table + " has no " + column + " column; "
                + reason + ". Run once: alter table " + table + " add column " + column + " varchar(" + length + ")",
                cause);
    }

    private static List<MigrationEntry> entries(Rows rows) {
        List<MigrationEntry> entries = new ArrayList<>(rows.size());
        for (Row row : rows) {
            Object stored = column(row, 2);
            entries.add(new MigrationEntry(text(column(row, 0)), intValue(column(row, 1)),
                    Optional.ofNullable(stored == null ? null : stored.toString())));
        }
        return Collections.unmodifiableList(entries);
    }

    // Read by position: some databases report column labels in upper case, and this class writes
    // every select list itself.
    private static Object column(Row row, int index) {
        int i = 0;
        for (Object value : row.toMap().values()) {
            if (i++ == index) {
                return value;
            }
        }
        throw new IllegalStateException("The migrations table returned fewer columns than selected");
    }

    private static String text(Object value) {
        if (value == null) {
            throw new IllegalStateException("The migrations table returned an empty migration name");
        }
        return value.toString();
    }

    // Drivers return integers as Integer, Long or BigDecimal, and a cursor-based driver may return
    // text, depending on the database.
    private static int intValue(Object value) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value instanceof String) {
            try {
                return Integer.parseInt(((String) value).trim());
            } catch (NumberFormatException e) {
                throw new IllegalStateException("The migrations table returned a batch that is not a number", e);
            }
        }
        throw new IllegalStateException("The migrations table returned a batch that is not a number");
    }
}
