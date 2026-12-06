package org.aristonis.diwan.database.migrations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.event.ConnectionListener;
import org.aristonis.diwan.database.event.QueryExecuted;
import org.aristonis.diwan.database.sqlite.SQLiteSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

class DatabaseMigrationRepositoryGroupTest {

    private static final List<String> GROUP_INDEX = Arrays.asList("group_name", "batch");

    @TempDir
    Path folder;

    private Connection db;

    @BeforeEach
    void createDatabase() {
        db = connection("");
    }

    private Connection connection(String prefix) {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + folder.resolve("test.db"));
        return Connection.builder().name("sqlite").tablePrefix(prefix).dataSource(dataSource).build();
    }

    private DatabaseMigrationRepository repository(String group) {
        return new DatabaseMigrationRepository(SQLiteSchema.of(db), "migrations", group);
    }

    private void createOldTable() {
        db.statement("create table migrations (id integer primary key autoincrement, "
                + "migration varchar(191) not null unique, batch integer not null, checksum varchar(64))");
    }

    private boolean hasGroupColumn() {
        return SQLiteSchema.of(db).hasColumn("migrations", "group_name");
    }

    @Test
    void newTableHasANullableGroupColumnAndAGroupBatchIndex() {
        DatabaseMigrationRepository billing = repository("billing");

        billing.createRepository();

        assertTrue(hasGroupColumn());
        assertTrue(hasGroupBatchIndex());
        db.statement("insert into migrations (migration, batch) values ('plain', 1)");
        assertEquals(Collections.singletonList("plain"), repository(null).getRan());
    }

    @Test
    void groupedRepositoryCreatesAMissingTableWithTheGroupColumn() {
        DatabaseMigrationRepository stock = repository("stock");
        assertFalse(stock.repositoryExists());

        stock.createRepository();

        assertTrue(stock.repositoryExists());
        assertTrue(hasGroupColumn());
    }

    @Test
    void groupedReadsSeeOnlyTheirOwnGroup() {
        DatabaseMigrationRepository billing = repository("billing");
        DatabaseMigrationRepository stock = repository("stock");
        billing.createRepository();
        billing.log("b_one", 1, null);
        billing.log("b_two", 2, null);
        stock.log("s_one", 1, null);

        assertEquals(Arrays.asList("b_one", "b_two"), billing.getRan());
        assertEquals(Collections.singletonList("s_one"), stock.getRan());
        assertEquals(Arrays.asList(new MigrationEntry("b_two", 2), new MigrationEntry("b_one", 1)),
                billing.getMigrations(5));
        assertEquals(Collections.singletonList(new MigrationEntry("b_one", 1)), billing.getMigrationsByBatch(1));
        assertEquals(Collections.singletonList(new MigrationEntry("b_two", 2)), billing.getLast());
        assertEquals(Collections.singletonList(new MigrationEntry("s_one", 1)), stock.getLast());
        Map<String, Integer> batches = billing.getMigrationBatches();
        assertEquals(Arrays.asList("b_one", "b_two"), Arrays.asList(batches.keySet().toArray()));
        assertEquals(Collections.singletonList("s_one"), Arrays.asList(stock.getMigrationBatches().keySet().toArray()));
    }

    @Test
    void batchNumbersCountPerGroup() {
        DatabaseMigrationRepository billing = repository("billing");
        DatabaseMigrationRepository stock = repository("stock");
        billing.createRepository();
        billing.log("b_one", 1, null);
        billing.log("b_two", 2, null);
        stock.log("s_one", 1, null);

        assertEquals(2, billing.getLastBatchNumber());
        assertEquals(3, billing.getNextBatchNumber());
        assertEquals(1, stock.getLastBatchNumber());
        assertEquals(2, stock.getNextBatchNumber());
        assertEquals(0, repository("empty").getLastBatchNumber());
        assertEquals(1, repository("empty").getNextBatchNumber());
    }

    @Test
    void ungroupedRepositorySeesOnlyRowsWithoutAGroup() {
        DatabaseMigrationRepository plain = repository(null);
        DatabaseMigrationRepository billing = repository("billing");
        plain.createRepository();
        plain.log("p_one", 1, null);
        billing.log("b_one", 1, null);
        billing.log("b_two", 2, null);

        assertEquals(Collections.singletonList("p_one"), plain.getRan());
        assertEquals(Collections.singletonList(new MigrationEntry("p_one", 1)), plain.getLast());
        assertEquals(1, plain.getLastBatchNumber());
        assertEquals(Collections.singletonList("p_one"), Arrays.asList(plain.getMigrationBatches().keySet().toArray()));
        assertEquals(Arrays.asList("b_one", "b_two"), billing.getRan());
    }

    @Test
    void checksumsAndDeleteStayInsideTheGroup() {
        DatabaseMigrationRepository billing = repository("billing");
        DatabaseMigrationRepository stock = repository("stock");
        billing.createRepository();
        billing.log("b_one", 1, "c1");
        stock.log("s_one", 1, "c2");

        assertEquals(Optional.of("c1"), billing.checksums().get("b_one"));
        assertEquals(Collections.singleton("b_one"), billing.checksums().keySet());
        assertEquals(Collections.singleton("s_one"), stock.checksums().keySet());

        billing.setChecksum("b_one", Optional.of("c9"));
        stock.setChecksum("b_one", Optional.of("other"));
        assertEquals(Optional.of("c9"), billing.checksums().get("b_one"));

        stock.delete("b_one");
        assertEquals(Collections.singletonList("b_one"), billing.getRan());
        billing.delete("s_one");
        assertEquals(Collections.singletonList("s_one"), stock.getRan());
        billing.delete("b_one");
        assertEquals(Collections.emptyList(), billing.getRan());
    }

    @Test
    void theSameNameInAnotherGroupFailsNamingTheClash() {
        DatabaseMigrationRepository billing = repository("billing");
        DatabaseMigrationRepository stock = repository("stock");
        billing.createRepository();
        billing.log("shared_name", 1, null);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> stock.log("shared_name", 1, null));

        String message = failure.getMessage();
        assertTrue(message.contains("shared_name"), message);
        assertTrue(message.contains("billing"), message);
        assertTrue(message.contains("stock"), message);
        assertEquals(Collections.emptyList(), stock.getRan());
    }

    @Test
    void oldTableWorksForAnUngroupedRepositoryWithoutBeingAltered() {
        createOldTable();
        db.statement("insert into migrations (migration, batch) values ('a', 1)");
        DatabaseMigrationRepository plain = repository(null);

        assertEquals(Collections.singletonList("a"), plain.getRan());
        plain.log("b", 2, null);
        assertEquals(2, plain.getLastBatchNumber());
        assertEquals(Collections.singletonList(new MigrationEntry("b", 2)), plain.getLast());
        plain.delete("b");

        assertFalse(hasGroupColumn());
    }

    @Test
    void groupedReadsOnAnOldTableAreEmptyAndDoNotAlterIt() {
        createOldTable();
        db.statement("insert into migrations (migration, batch) values ('a', 1)");
        DatabaseMigrationRepository billing = repository("billing");

        assertEquals(Collections.emptyList(), billing.getRan());
        assertEquals(Collections.emptyList(), billing.getLast());
        assertEquals(Collections.emptyList(), billing.getMigrationsByBatch(1));
        assertEquals(Collections.emptyList(), billing.getMigrations(3));
        assertTrue(billing.getMigrationBatches().isEmpty());
        assertEquals(0, billing.getLastBatchNumber());
        assertEquals(1, billing.getNextBatchNumber());

        assertFalse(hasGroupColumn());
    }

    @Test
    void ensureGroupColumnUpgradesAnOldTableOnceAndKeepsOldRows() {
        createOldTable();
        db.statement("insert into migrations (migration, batch) values ('a', 1)");
        DatabaseMigrationRepository billing = repository("billing");

        billing.ensureGroupColumn();
        billing.ensureGroupColumn();

        assertTrue(hasGroupColumn());
        assertTrue(hasGroupBatchIndex());
        assertEquals(Collections.singletonList("a"), repository(null).getRan());
        billing.log("b", 1, null);
        assertEquals(Collections.singletonList("b"), billing.getRan());
        assertEquals(1, billing.getLastBatchNumber());
    }

    @Test
    void ensureGroupColumnSucceedsWhenAnotherProcessAddsTheColumnAfterTheCheck() {
        createOldTable();
        AtomicBoolean isRaced = new AtomicBoolean();
        ConnectionListener racer = new ConnectionListener() {
            @Override
            public void queryExecuted(QueryExecuted event) {
                boolean isColumnCheck = event.sql().toLowerCase().contains("table_info");
                if (isColumnCheck && isRaced.compareAndSet(false, true)) {
                    repository("stock").ensureGroupColumn();
                }
            }
        };
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + folder.resolve("test.db"));
        Connection slow = Connection.builder().name("sqlite").tablePrefix("").dataSource(dataSource)
                .listener(racer).build();
        DatabaseMigrationRepository billing = new DatabaseMigrationRepository(SQLiteSchema.of(slow), "migrations",
                "billing");

        billing.ensureGroupColumn();

        assertTrue(isRaced.get());
        assertTrue(hasGroupColumn());
        assertTrue(hasGroupBatchIndex());
        billing.log("b", 1, null);
        assertEquals(Collections.singletonList("b"), billing.getRan());
    }

    @Test
    void repositoryFromOnLogsAndDeletesWithoutACatalogQueryOnItsConnection() {
        DatabaseMigrationRepository billing = repository("billing");
        billing.createRepository();
        billing.ensureGroupColumn();
        AtomicInteger catalogQueries = new AtomicInteger();
        ConnectionListener counter = new ConnectionListener() {
            @Override
            public void queryExecuted(QueryExecuted event) {
                if (event.sql().toLowerCase().contains("table_info")) {
                    catalogQueries.incrementAndGet();
                }
            }
        };
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + folder.resolve("test.db"));
        Connection counted = Connection.builder().name("sqlite").tablePrefix("").dataSource(dataSource)
                .listener(counter).build();

        DatabaseMigrationRepository inner = billing.on(SQLiteSchema.of(counted));
        inner.log("b", 1, null);
        inner.delete("b");

        assertEquals(0, catalogQueries.get());
        assertEquals(Collections.emptyList(), billing.getRan());
    }

    @Test
    void ensureGroupColumnRepairsAMissingIndex() {
        DatabaseMigrationRepository billing = repository("billing");
        billing.createRepository();
        String index = indexName();
        db.statement("drop index " + index);
        assertFalse(hasGroupBatchIndex());

        billing.ensureGroupColumn();

        assertTrue(hasGroupBatchIndex());
    }

    @Test
    void ensureGroupColumnUnderPretendAltersNothing() {
        createOldTable();

        db.pretend(pretend -> {
            DatabaseMigrationRepository inPretend = new DatabaseMigrationRepository(SQLiteSchema.of(pretend),
                    "migrations", "billing");
            assertEquals(Collections.emptyList(), inPretend.getRan());
            inPretend.ensureGroupColumn();
        });

        assertFalse(hasGroupColumn());
    }

    @Test
    void anUngroupedRepositoryBuiltBeforeTheUpgradeIgnoresGroupedRowsAfterIt() {
        createOldTable();
        db.statement("insert into migrations (migration, batch) values ('a', 1)");
        DatabaseMigrationRepository plain = repository(null);
        assertEquals(Collections.singletonList("a"), plain.getRan());

        DatabaseMigrationRepository billing = repository("billing");
        billing.ensureGroupColumn();
        billing.log("b_one", 2, null);

        assertEquals(Collections.singletonList("a"), plain.getRan());
        assertEquals(Collections.singletonList(new MigrationEntry("a", 1)), plain.getLast());
        assertEquals(1, plain.getLastBatchNumber());
        plain.delete("b_one");
        assertEquals(Collections.singletonList("b_one"), billing.getRan());
    }

    @Test
    void theTablePrefixStillApplies() {
        Connection prefixed = connection("app_");
        DatabaseMigrationRepository billing = new DatabaseMigrationRepository(SQLiteSchema.of(prefixed), "runs",
                "billing");

        billing.createRepository();
        billing.log("a", 1, null);

        assertEquals("app_runs", billing.table());
        assertTrue(SQLiteSchema.of(prefixed).hasColumn("runs", "group_name"));
        assertEquals(Collections.singletonList("a"), billing.getRan());
    }

    private String indexName() {
        return String.valueOf(db.scalar("select name from sqlite_master where type = 'index' and tbl_name = 'migrations' "
                + "and sql like '%group_name%'").get());
    }

    private boolean hasGroupBatchIndex() {
        return SQLiteSchema.of(db).hasIndex("migrations", GROUP_INDEX);
    }
}
