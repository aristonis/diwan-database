package org.aristonis.diwan.database.migrations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.exception.MissingMigrationsException;
import org.aristonis.diwan.database.migrations.MigratorSqliteTest.TestMigration;
import org.aristonis.diwan.database.schema.Schema;
import org.aristonis.diwan.database.sqlite.SQLiteSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

class MigratorGroupTest {

    private static final String OLD_TABLE = "create table migrations (id integer primary key autoincrement,"
            + " migration varchar(255) not null unique, batch integer not null, checksum varchar(64))";

    @TempDir
    Path folder;

    private Connection db;
    private Schema schema;

    @BeforeEach
    void createDatabase() {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + folder.resolve("main.db"));
        db = Connection.builder().name("main.db").dataSource(dataSource).build();
        schema = SQLiteSchema.of(db);
    }

    private static TestMigration createTable(String name, String table) {
        return MigratorSqliteTest.createTable(name, table);
    }

    private static List<String> names(List<MigrationResult> results) {
        List<String> names = new ArrayList<>();
        for (MigrationResult result : results) {
            names.add(result.name() + ":" + result.outcome() + ":" + result.batch());
        }
        return names;
    }

    private Migrator grouped(String group, Migration... migrations) {
        return Migrator.builder(schema).group(group).migrations(Arrays.asList(migrations)).build();
    }

    private Migrator ungrouped(Migration... migrations) {
        return Migrator.builder(schema).migrations(Arrays.asList(migrations)).build();
    }

    private long count(String where) {
        return ((Number) db.scalar("select count(*) from migrations where " + where).orElseThrow()).longValue();
    }

    private boolean hasGroupIndex() {
        long found = ((Number) db.scalar("select count(*) from sqlite_master where type = 'index'"
                + " and tbl_name = 'migrations' and sql like '%group_name%'").orElseThrow()).longValue();
        return found > 0;
    }

    private void createOldTable() {
        db.statement(OLD_TABLE);
    }

    private void seedTwoModules() {
        grouped("billing", createTable("b1", "b1")).run();
        grouped("stock", createTable("s1", "s1")).run();
        grouped("billing", createTable("b1", "b1"), createTable("b2", "b2")).run();
    }

    @Test
    void groupsShareOneTableButKeepTheirOwnBatchNumbers() {
        List<MigrationResult> billing = grouped("billing", createTable("b1", "b1")).run();
        List<MigrationResult> stock = grouped("stock", createTable("s1", "s1")).run();
        List<MigrationResult> billingAgain = grouped("billing", createTable("b1", "b1"), createTable("b2", "b2"))
                .run();

        assertEquals(Arrays.asList("b1:RAN:1"), names(billing));
        assertEquals(Arrays.asList("s1:RAN:1"), names(stock));
        assertEquals(Arrays.asList("b2:RAN:2"), names(billingAgain));
        assertEquals(2, count("group_name = 'billing'"));
        assertEquals(1, count("group_name = 'stock'"));
    }

    @Test
    void rollbackUndoesOnlyTheGroupsLastBatchWithoutMissingErrors() {
        seedTwoModules();
        Migrator stock = grouped("stock", createTable("s1", "s1"));

        List<MigrationResult> undone = stock.rollback();

        assertEquals(Arrays.asList("s1:ROLLED_BACK:1"), names(undone));
        assertFalse(schema.hasTable("s1"));
        assertTrue(schema.hasTable("b1") && schema.hasTable("b2"));
        assertEquals(2, count("group_name = 'billing'"));
        assertEquals(0, count("group_name = 'stock'"));
    }

    @Test
    void groupedRunThenRollbackLeavesOtherGroupsRowsRecordedWithTheirGroup() {
        grouped("stock", createTable("s1", "s1")).run();
        Migrator billing = grouped("billing", createTable("b1", "b1"));
        billing.run();

        billing.rollback();

        assertEquals(1, count("group_name = 'stock' and migration = 's1'"));
        assertEquals(0, count("group_name = 'billing'"));
        assertTrue(schema.hasTable("s1"));
    }

    @Test
    void rollbackStepsAndRollbackBatchUseTheGroupsOwnBatches() {
        seedTwoModules();
        Migrator billing = grouped("billing", createTable("b1", "b1"), createTable("b2", "b2"));

        List<MigrationResult> batchOne = billing.rollbackBatch(1);
        List<MigrationResult> steps = billing.rollbackSteps(1);

        assertEquals(Arrays.asList("b1:ROLLED_BACK:1"), names(batchOne));
        assertEquals(Arrays.asList("b2:ROLLED_BACK:2"), names(steps));
        assertTrue(schema.hasTable("s1"));
        assertEquals(1, count("group_name = 'stock'"));
    }

    @Test
    void resetUndoesEveryMigrationOfTheGroupOnly() {
        seedTwoModules();

        List<MigrationResult> undone = grouped("billing", createTable("b1", "b1"), createTable("b2", "b2")).reset();

        assertEquals(Arrays.asList("b2:ROLLED_BACK:2", "b1:ROLLED_BACK:1"), names(undone));
        assertTrue(schema.hasTable("s1"));
        assertEquals(1, count("group_name = 'stock'"));
        assertEquals(0, count("group_name = 'billing'"));
    }

    @Test
    void statusReportsNoMissingRowsFromOtherGroups() {
        seedTwoModules();

        List<MigrationStatus> status = grouped("stock", createTable("s1", "s1"), createTable("s2", "s2")).status();

        assertEquals("[MigrationStatus[s1, RAN, batch 1], MigrationStatus[s2, PENDING, batch 0]]",
                status.toString());
    }

    @Test
    void missingCheckSeesOnlyTheGroupsOwnRows() {
        seedTwoModules();
        Migrator stock = grouped("stock", createTable("renamed", "renamed"));

        assertThrows(MissingMigrationsException.class, stock::rollback);
        assertEquals(1, count("group_name = 'billing' and batch = 2"));
    }

    @Test
    void checksumToolsTouchOnlyTheGroup() {
        seedTwoModules();
        db.statement("update migrations set checksum = 'old'");
        Migration billingOne = new Migration() {
            @Override
            public String name() {
                return "b1";
            }

            @Override
            public void up(Schema schema) {
                schema.create("b1", t -> t.string("x"));
            }

            @Override
            public void down(Schema schema) {
                schema.drop("b1");
            }

            @Override
            public Optional<String> checksum() {
                return Optional.of("new");
            }
        };
        Migrator billing = grouped("billing", billingOne);

        int repaired = billing.repairChecksums(Collections.singletonList(billingOne));

        assertEquals(1, repaired);
        assertEquals(1, count("migration = 'b1' and checksum = 'new'"));
        assertEquals(1, count("migration = 's1' and checksum = 'old'"));

        int cleared = billing.clearChecksums();

        assertEquals(2, cleared);
        assertEquals(1, count("group_name = 'stock' and checksum = 'old'"));
        assertEquals(0, count("group_name = 'billing' and checksum is not null"));
    }

    @Test
    void pretendMethodsTouchOnlyTheGroup() {
        seedTwoModules();
        Migrator stock = grouped("stock", createTable("s1", "s1"), createTable("s2", "s2"));

        assertEquals(Arrays.asList("s2:PRETENDED:0"), names(stock.pretendRun()));
        assertEquals(Arrays.asList("s1:PRETENDED:0"), names(stock.pretendRollback()));
        assertEquals(Arrays.asList("s1:PRETENDED:0"), names(stock.pretendReset()));
        assertEquals(3, count("1 = 1"));
    }

    @Test
    void ungroupedMigratorSeesOnlyUngroupedRows() {
        seedTwoModules();
        Migrator plain = ungrouped(createTable("p1", "p1"));

        List<MigrationResult> ran = plain.run();
        List<MigrationStatus> status = plain.status();
        List<MigrationResult> undone = plain.rollback();

        assertEquals(Arrays.asList("p1:RAN:1"), names(ran));
        assertEquals("[MigrationStatus[p1, RAN, batch 1]]", status.toString());
        assertEquals(Arrays.asList("p1:ROLLED_BACK:1"), names(undone));
        assertTrue(schema.hasTable("b1") && schema.hasTable("s1"));
        assertEquals(3, count("group_name is not null"));
    }

    @Test
    void groupedMigratorUpgradesAnOldTableUnderTheLockOnRun() {
        createOldTable();
        db.statement("insert into migrations (migration, batch) values ('legacy', 1)");

        List<MigrationResult> ran = grouped("billing", createTable("b1", "b1")).run();

        assertEquals(Arrays.asList("b1:RAN:1"), names(ran));
        assertTrue(schema.hasColumn("migrations", "group_name"));
        assertTrue(hasGroupIndex());
        assertEquals(1, count("migration = 'legacy' and group_name is null"));
    }

    @Test
    void groupedRollbackAndResetUpgradeAnOldTable() {
        createOldTable();
        grouped("billing", createTable("b1", "b1")).rollback();
        assertTrue(schema.hasColumn("migrations", "group_name"));
        assertTrue(hasGroupIndex());

        db.statement("drop table migrations");
        createOldTable();
        grouped("billing", createTable("b1", "b1")).reset();
        assertTrue(schema.hasColumn("migrations", "group_name"));
        assertTrue(hasGroupIndex());

        db.statement("drop table migrations");
        createOldTable();
        grouped("billing", createTable("b1", "b1")).rollbackSteps(1);
        assertTrue(schema.hasColumn("migrations", "group_name"));

        db.statement("drop table migrations");
        createOldTable();
        grouped("billing", createTable("b1", "b1")).rollbackBatch(1);
        assertTrue(schema.hasColumn("migrations", "group_name"));
    }

    @Test
    void groupedStatusAndPretendRunOnAnOldTableReportPendingAndNeverAlterIt() {
        createOldTable();
        db.statement("insert into migrations (migration, batch) values ('b1', 1)");
        Migrator billing = grouped("billing", createTable("b1", "b1"));

        List<MigrationStatus> status = billing.status();
        List<MigrationResult> plan = billing.pretendRun();

        assertEquals("[MigrationStatus[b1, PENDING, batch 0]]", status.toString());
        assertEquals(Arrays.asList("b1:PRETENDED:0"), names(plan));
        assertFalse(schema.hasColumn("migrations", "group_name"));
        assertFalse(hasGroupIndex());
    }

    @Test
    void ungroupedMigratorReadsAnOldTableAndNeverAltersIt() {
        createOldTable();
        db.statement("insert into migrations (migration, batch) values ('a', 1)");
        Migrator plain = ungrouped(createTable("a", "a"));

        List<MigrationStatus> status = plain.status();

        assertEquals("[MigrationStatus[a, RAN, batch 1]]", status.toString());
        assertFalse(schema.hasColumn("migrations", "group_name"));
    }

    @Test
    void aNameAlreadyRecordedInAnotherGroupStopsRunBeforeUp() {
        grouped("billing", createTable("shared", "shared")).run();
        AtomicBoolean upCalled = new AtomicBoolean(false);
        TestMigration clash = new TestMigration("shared", s -> upCalled.set(true), null);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> grouped("stock", clash).run());

        assertFalse(upCalled.get(), "up() is never called");
        String message = refused.getMessage();
        assertNotNull(message);
        assertTrue(message.contains("shared"), message);
        assertTrue(message.contains("billing"), message);
        assertTrue(message.contains("stock"), message);
        assertEquals(1, count("migration = 'shared' and group_name = 'billing'"));
    }

    @Test
    void aNameAlreadyRecordedInAnotherGroupStopsPretendRun() {
        grouped("billing", createTable("shared", "shared")).run();
        AtomicBoolean upCalled = new AtomicBoolean(false);
        TestMigration clash = new TestMigration("shared", s -> upCalled.set(true), null);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> grouped("stock", clash).pretendRun());

        assertFalse(upCalled.get(), "up() is never called");
        String message = refused.getMessage();
        assertNotNull(message);
        assertTrue(message.contains("shared"), message);
        assertTrue(message.contains("billing"), message);
        assertTrue(message.contains("stock"), message);
        assertEquals(1, count("migration = 'shared' and group_name = 'billing'"));
    }

    @Test
    void freshOnAGroupedMigratorIsRefusedBeforeDroppingAnything() {
        seedTwoModules();
        Migrator billing = grouped("billing", createTable("b1", "b1"));

        assertThrows(IllegalStateException.class, billing::fresh);

        assertTrue(schema.hasTable("b1") && schema.hasTable("b2") && schema.hasTable("s1"));
        assertTrue(schema.hasTable("migrations"));
        assertEquals(3, count("group_name is not null"));
    }

    @Test
    void builderRefusesABadGroupName() {
        Migrator.Builder builder = Migrator.builder(schema);

        assertThrows(NullPointerException.class, () -> builder.group(null));
        assertThrows(IllegalArgumentException.class, () -> builder.group(""));
        assertThrows(IllegalArgumentException.class, () -> builder.group("   "));
        assertThrows(IllegalArgumentException.class, () -> builder.group("Billing"));
        assertThrows(IllegalArgumentException.class, () -> builder.group("my module"));
        assertThrows(IllegalArgumentException.class, () -> builder.group("a".repeat(64)));
    }

    @Test
    void builderAcceptsAValidGroupName() {
        Migrator migrator = Migrator.builder(schema).group("a".repeat(63)).build();

        assertNotNull(migrator);
        assertNotNull(Migrator.builder(schema).group("billing_2").build());
    }
}
