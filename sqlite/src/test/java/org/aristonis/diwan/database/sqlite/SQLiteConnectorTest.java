package org.aristonis.diwan.database.sqlite;

import static org.aristonis.diwan.database.sqlite.ManagerFixtures.createUsers;
import static org.aristonis.diwan.database.sqlite.ManagerFixtures.manager;
import static org.aristonis.diwan.database.sqlite.ManagerFixtures.sqlite;
import static org.aristonis.diwan.database.sqlite.ManagerFixtures.step;
import static org.aristonis.diwan.database.sqlite.ManagerFixtures.users;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.config.MapConfigSource;
import org.aristonis.diwan.database.exception.DatabaseConfigException;
import org.aristonis.diwan.database.exception.ForeignKeyViolationException;
import org.aristonis.diwan.database.manager.ConnectionConfig;
import org.aristonis.diwan.database.manager.DatabaseConfig;
import org.aristonis.diwan.database.manager.DatabaseManager;
import org.aristonis.diwan.database.jdbc.DriverManagerDataSource;
import org.aristonis.diwan.database.migrations.FileMigrationLock;
import org.aristonis.diwan.database.migrations.MigrationLock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SQLiteConnectorTest {

    private static final int WAIT_SECONDS = 10;
    private static final long SETTLE_MILLIS = 200;

    @TempDir
    Path folder;

    @Test
    void aFileDatabaseMigratesThenSeedsThroughTheManager() {
        try (DatabaseManager manager = manager(sqlite("main", folder.resolve("app.db").toString()))) {
            manager.migrator("main").add(createUsers()).build().run();
            manager.seed(() -> users("Ann", "Bob"));

            assertEquals(2, manager.query("main").table("users").count());
        }
    }

    @Test
    void anInMemoryDatabaseSurvivesAcrossSessionsAndMigratesThenSeeds() {
        try (DatabaseManager manager = manager(sqlite("mem", ":memory:"))) {
            manager.migrator("mem").add(createUsers()).build().run();
            manager.seed(() -> users("Ann"));
            manager.seed(() -> users("Bob"));

            assertEquals(2, manager.query().table("users").count());
            assertTrue(manager.schema().hasTable("users"));
        }
    }

    @Test
    void purgeDropsTheInMemoryDatabase() {
        try (DatabaseManager manager = manager(sqlite("mem", ":memory:"))) {
            manager.migrator("mem").add(createUsers()).build().run();
            assertTrue(manager.schema("mem").hasTable("users"));

            manager.purge("mem");

            assertFalse(manager.schema("mem").hasTable("users"));
        }
    }

    @Test
    void twoInMemoryConnectionsAreIndependentDatabases() {
        try (DatabaseManager manager = manager(sqlite("a", ":memory:"), sqlite("b", ":memory:"))) {
            manager.migrator("a").add(createUsers()).build().run();

            assertTrue(manager.schema("a").hasTable("users"));
            assertFalse(manager.schema("b").hasTable("users"));
        }
    }

    @Test
    void foreignKeysAreEnforcedByDefault() {
        try (DatabaseManager manager = manager(sqlite("main", folder.resolve("fk.db").toString()))) {
            manager.migrator("main").add(parentAndChild()).build().run();

            assertThrows(ForeignKeyViolationException.class,
                    () -> manager.query().table("children").insert(java.util.Map.of("parent_id", 99)));
        }
    }

    @Test
    void theForeignKeysOptionTurnsEnforcementOff() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite")
                .database(folder.resolve("nofk.db").toString()).option("foreign_keys", "false").build();
        try (DatabaseManager manager = manager(config)) {
            manager.migrator("main").add(parentAndChild()).build().run();

            manager.query().table("children").insert(java.util.Map.of("parent_id", 99));

            assertEquals(1, manager.query().table("children").count());
        }
    }

    @Test
    void theUrlIsBuiltFromThePathOrTheMemoryName() {
        assertEquals("jdbc:sqlite:/tmp/x.db?foreign_keys=true", SQLiteConnector.jdbcUrl(sqlite("main", "/tmp/x.db")));
        assertEquals("jdbc:sqlite::memory:?foreign_keys=true", SQLiteConnector.jdbcUrl(sqlite("my conn", ":memory:")));
    }

    @Test
    void anExplicitUrlIsUsedAsGivenPlusTheForeignKeysOption() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").url("jdbc:sqlite:/tmp/y.db").build();
        ConnectionConfig off = ConnectionConfig.builder("main").driver("sqlite").url("jdbc:sqlite:/tmp/y.db?a=b")
                .option("foreign_keys", "false").build();
        ConnectionConfig own = ConnectionConfig.builder("main").driver("sqlite")
                .url("jdbc:sqlite:/tmp/y.db?foreign_keys=false").build();

        assertEquals("jdbc:sqlite:/tmp/y.db?foreign_keys=true", SQLiteConnector.jdbcUrl(config));
        assertEquals("jdbc:sqlite:/tmp/y.db?a=b&foreign_keys=false", SQLiteConnector.jdbcUrl(off));
        assertEquals("jdbc:sqlite:/tmp/y.db?foreign_keys=false", SQLiteConnector.jdbcUrl(own));
    }

    @Test
    void memoryUrlsAreRecognized() {
        assertTrue(SQLiteConnector.isMemoryUrl("jdbc:sqlite::memory:"));
        assertTrue(SQLiteConnector.isMemoryUrl("jdbc:sqlite::memory:?foreign_keys=true"));
        assertTrue(SQLiteConnector.isMemoryUrl("jdbc:sqlite:file::memory:"));
        assertTrue(SQLiteConnector.isMemoryUrl("jdbc:sqlite:file:x?mode=memory&cache=shared"));
        assertFalse(SQLiteConnector.isMemoryUrl("jdbc:sqlite:/tmp/x.db"));
        assertFalse(SQLiteConnector.isMemoryUrl("jdbc:sqlite:/tmp/a_mode=memory/x.db"));
        assertFalse(SQLiteConnector.isMemoryUrl("jdbc:postgresql://h/db"));
    }

    @Test
    void aUserMemoryUrlGetsOneSharedConnectionAndForeignKeys() {
        ConnectionConfig config = ConnectionConfig.builder("mem").driver("sqlite").url("jdbc:sqlite::memory:").build();
        try (DatabaseManager manager = manager(config)) {
            manager.migrator("mem").add(parentAndChild()).build().run();

            assertTrue(manager.schema("mem").hasTable("children"));
            assertThrows(ForeignKeyViolationException.class,
                    () -> manager.query().table("children").insert(java.util.Map.of("parent_id", 99)));
        }
    }

    @Test
    void sessionsOnDifferentThreadsSeeTheSameInMemoryTables() throws Exception {
        try (DatabaseManager manager = manager(sqlite("mem", ":memory:"))) {
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                pool.submit(() -> manager.migrator("mem").add(createUsers()).build().run())
                        .get(WAIT_SECONDS, TimeUnit.SECONDS);
                pool.submit(() -> manager.query("mem").table("users").insert(java.util.Map.of("name", "Ann")))
                        .get(WAIT_SECONDS, TimeUnit.SECONDS);

                long count = pool.submit(() -> manager.query("mem").table("users").count())
                        .get(WAIT_SECONDS, TimeUnit.SECONDS);

                assertEquals(1L, count);
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    void aSecondSessionWaitsForTheFirstThenProceeds() throws Exception {
        try (DatabaseManager manager = manager(sqlite("mem", ":memory:"))) {
            manager.migrator("mem").add(createUsers()).build().run();
            CountDownLatch holding = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<?> first = pool.submit(() -> manager.connection("mem").transaction(tx -> {
                    holding.countDown();
                    awaitQuietly(release);
                    return null;
                }));
                assertTrue(holding.await(WAIT_SECONDS, TimeUnit.SECONDS));
                Future<Long> second = pool.submit(() -> manager.query("mem").table("users").count());

                Thread.sleep(SETTLE_MILLIS);
                assertFalse(second.isDone());
                release.countDown();

                first.get(WAIT_SECONDS, TimeUnit.SECONDS);
                assertEquals(0L, second.get(WAIT_SECONDS, TimeUnit.SECONDS));
            } finally {
                release.countDown();
                pool.shutdownNow();
            }
        }
    }

    @Test
    void aSessionThatWaitsLongerThanBusyTimeoutFailsNamingTheDatabase() throws Exception {
        ConnectionConfig config = ConnectionConfig.builder("mem").driver("sqlite").database(":memory:")
                .option("busy_timeout", "100").build();
        try (DatabaseManager manager = manager(config)) {
            manager.migrator("mem").add(createUsers()).build().run();
            CountDownLatch holding = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<?> first = pool.submit(() -> manager.connection("mem").transaction(tx -> {
                    holding.countDown();
                    awaitQuietly(release);
                    return null;
                }));
                assertTrue(holding.await(WAIT_SECONDS, TimeUnit.SECONDS));

                RuntimeException e = assertThrows(RuntimeException.class,
                        () -> manager.query("mem").table("users").count());

                assertTrue(messages(e).contains("In-memory SQLite database [mem] is busy: one session at a time"),
                        messages(e));
                release.countDown();
                first.get(WAIT_SECONDS, TimeUnit.SECONDS);
                assertEquals(0L, manager.query("mem").table("users").count());
            } finally {
                release.countDown();
                pool.shutdownNow();
            }
        }
    }

    @Test
    void aRootWriteInsideATransactionIsRolledBackWithItByDefault() {
        try (DatabaseManager manager = manager(sqlite("main", folder.resolve("default.db").toString()))) {
            manager.migrator("main").add(createUsers()).build().run();
            Connection connection = manager.connection("main");

            assertThrows(IllegalStateException.class, () -> connection.transaction(tx -> {
                manager.query("main").table("users").insert(Map.of("name", "Ann"));
                throw new IllegalStateException("boom");
            }));

            assertEquals(0L, manager.query("main").table("users").count());
        }
    }

    @Test
    void aRootWriteInsideATransactionSurvivesRollbackWhenThreadBindingIsOff() {
        Map<String, String> values = Map.of(
                "database.default", "main",
                "database.connections.main.driver", "sqlite",
                "database.connections.main.database", folder.resolve("unbound.db").toString(),
                "database.connections.main.thread_bound_transactions", "false",
                "database.connections.main.strict_transactions", "false");
        ConnectionConfig main = DatabaseConfig.from(MapConfigSource.of(values), MapConfigSource.of(Map.of()))
                .connection("main").get();
        try (DatabaseManager manager = manager(main)) {
            manager.migrator("main").add(createUsers()).build().run();
            Connection connection = manager.connection("main");

            assertThrows(IllegalStateException.class, () -> connection.transaction(tx -> {
                manager.query("main").table("users").insert(Map.of("name", "Ann"));
                throw new IllegalStateException("boom");
            }));

            assertEquals(1L, manager.query("main").table("users").count());
        }
    }

    @Test
    void aBadBusyTimeoutIsRefused() {
        ConnectionConfig config = ConnectionConfig.builder("mem").driver("sqlite").database(":memory:")
                .option("busy_timeout", "soon").build();
        try (DatabaseManager manager = manager(config)) {
            RuntimeException e = assertThrows(RuntimeException.class, () -> manager.connection("mem"));

            assertTrue(messages(e).contains("busy_timeout"), messages(e));
        }
    }

    @Test
    void aMissingDatabaseNamesTheConnectionAndKey() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").build();

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> SQLiteConnector.jdbcUrl(config));

        assertTrue(e.getMessage().contains("main") && e.getMessage().contains("database"), e.getMessage());
    }

    @Test
    void aBadForeignKeysValueIsRefused() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database("x.db")
                .option("foreign_keys", "maybe").build();

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> SQLiteConnector.jdbcUrl(config));

        assertTrue(e.getMessage().contains("foreign_keys"), e.getMessage());
    }

    @Test
    void noTransactionModeByDefault() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database("/tmp/z.db").build();

        assertEquals("jdbc:sqlite:/tmp/z.db?foreign_keys=true", SQLiteConnector.jdbcUrl(config));
    }

    @Test
    void transactionModeIsAppendedInUpperCase() {
        ConnectionConfig file = ConnectionConfig.builder("main").driver("sqlite").database("/tmp/z.db")
                .option("transaction_mode", "immediate").build();
        ConnectionConfig memory = ConnectionConfig.builder("mem").driver("sqlite").database(":memory:")
                .option("transaction_mode", "Exclusive").build();

        assertEquals("jdbc:sqlite:/tmp/z.db?foreign_keys=true&transaction_mode=IMMEDIATE",
                SQLiteConnector.jdbcUrl(file));
        assertEquals("jdbc:sqlite::memory:?foreign_keys=true&transaction_mode=EXCLUSIVE",
                SQLiteConnector.jdbcUrl(memory));
    }

    @Test
    void urlTransactionModeWins() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite")
                .url("jdbc:sqlite:/tmp/z.db?TRANSACTION_MODE=deferred").option("transaction_mode", "immediate").build();

        assertEquals("jdbc:sqlite:/tmp/z.db?TRANSACTION_MODE=deferred&foreign_keys=true",
                SQLiteConnector.jdbcUrl(config));
    }

    @Test
    void badTransactionModeIsRefused() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database("x.db")
                .option("transaction_mode", "eager").build();

        DatabaseConfigException e = assertThrows(DatabaseConfigException.class, () -> SQLiteConnector.jdbcUrl(config));

        assertTrue(e.getMessage().contains("main") && e.getMessage().contains("transaction_mode"), e.getMessage());
    }

    @Test
    void badTransactionModeMessageOmitsTheValue() {
        assertConfigErrorOmitsValue("transaction_mode");
    }

    @Test
    void badForeignKeysMessageOmitsTheValue() {
        assertConfigErrorOmitsValue("foreign_keys");
    }

    @Test
    void badBusyTimeoutMessageOmitsTheValue() {
        assertConfigErrorOmitsValue("busy_timeout");
    }

    private static void assertConfigErrorOmitsValue(String key) {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database("x.db")
                .option(key, "SECRET-xyz").build();

        DatabaseConfigException e = assertThrows(DatabaseConfigException.class, () -> SQLiteConnector.jdbcUrl(config));

        assertTrue(e.getMessage().contains("main") && e.getMessage().contains(key), e.getMessage());
        assertFalse(e.getMessage().contains("SECRET-xyz"), e.getMessage());
    }

    @Test
    void busyTimeoutAppendedWhenSet() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database("/tmp/z.db")
                .option("busy_timeout", "250").build();
        ConnectionConfig own = ConnectionConfig.builder("main").driver("sqlite")
                .url("jdbc:sqlite:/tmp/z.db?busy_timeout=9").option("busy_timeout", "250").build();

        assertEquals("jdbc:sqlite:/tmp/z.db?foreign_keys=true&busy_timeout=250", SQLiteConnector.jdbcUrl(config));
        assertEquals("jdbc:sqlite:/tmp/z.db?busy_timeout=9&foreign_keys=true", SQLiteConnector.jdbcUrl(own));
    }

    @Test
    void lockWaitConflictsWithBusyTimeout() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database("/tmp/z.db")
                .option("lock_wait", "2s").option("busy_timeout", "250").build();

        DatabaseConfigException e = assertThrows(DatabaseConfigException.class, () -> SQLiteConnector.jdbcUrl(config));

        assertTrue(e.getMessage().contains("main") && e.getMessage().contains("lock_wait"), e.getMessage());
    }

    @Test
    void lockWaitAgreeingWithBusyTimeoutIsAccepted() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database("/tmp/z.db")
                .option("lock_wait", "250ms").option("busy_timeout", "250").build();

        assertEquals("jdbc:sqlite:/tmp/z.db?foreign_keys=true&busy_timeout=250", SQLiteConnector.jdbcUrl(config));
    }

    @Test
    void lockWaitSetsBusyTimeout() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database("/tmp/z.db")
                .option("lock_wait", "2s").build();

        assertEquals("jdbc:sqlite:/tmp/z.db?foreign_keys=true&busy_timeout=2000", SQLiteConnector.jdbcUrl(config));
    }

    @Test
    void theDriverNameIsSqlite() {
        assertEquals("sqlite", new SQLiteConnector().driver());
    }

    @Test
    void anInMemoryDatabaseHasNoMigrationLock() {
        SQLiteConnector connector = new SQLiteConnector();

        assertFalse(connector.lock(sqlite("mem", ":memory:"), null).isPresent());
        assertFalse(connector.lock(urlConfig("jdbc:sqlite::memory:"), null).isPresent());
        assertFalse(connector.lock(urlConfig("jdbc:sqlite:file:x?mode=memory&cache=shared"), null).isPresent());
    }

    @Test
    void aFileDatabaseHasAMigrationLock() {
        assertTrue(new SQLiteConnector().lock(sqlite("main", folder.resolve("a.db").toString()), null).isPresent());
    }

    @Test
    void theUrlTargetKeepsItsCaseAndDropsTheQuery() {
        assertEquals("/Tmp/MyDb.DB", SQLiteConnector.urlTarget("jdbc:sqlite:/Tmp/MyDb.DB?foreign_keys=true"));
        assertEquals("/Tmp/MyDb.DB", SQLiteConnector.urlTarget("JDBC:SQLITE:/Tmp/MyDb.DB"));
        assertEquals(null, SQLiteConnector.urlTarget("jdbc:postgresql://h/db"));
    }

    @Test
    void aMixedCaseUrlPathIsLockedAsWritten() {
        Optional<File> file = SQLiteConnector.databaseFile(urlConfig("jdbc:sqlite:/Var/Data/MyApp.db?mode=rw"));

        assertEquals(new File("/Var/Data/MyApp.db"), file.orElseThrow(AssertionError::new));
    }

    @Test
    void aFileUriIsDecodedForTheLockFile() {
        Optional<File> triple = SQLiteConnector.databaseFile(urlConfig("jdbc:sqlite:file:///tmp/data/app.db?cache=shared"));
        Optional<File> encoded = SQLiteConnector.databaseFile(urlConfig("jdbc:sqlite:file:/tmp/my%20data/app.db"));
        Optional<File> relative = SQLiteConnector.databaseFile(urlConfig("jdbc:sqlite:file:app.db"));

        assertEquals(new File("/tmp/data/app.db"), triple.orElseThrow(AssertionError::new));
        assertEquals(new File("/tmp/my data/app.db"), encoded.orElseThrow(AssertionError::new));
        assertEquals(new File("app.db"), relative.orElseThrow(AssertionError::new));
    }

    @Test
    void aSuppliedDataSourceGetsTheLockOnlyWhenASettingNamesTheFile() {
        SQLiteConnector connector = new SQLiteConnector();
        File db = folder.resolve("supplied.db").toFile();
        DriverManagerDataSource supplied = new DriverManagerDataSource("jdbc:sqlite:" + db, null, null);
        ConnectionConfig noPath = ConnectionConfig.builder("main").driver("sqlite").build();

        assertTrue(connector.lock(sqlite("main", db.toString()), supplied).isPresent());
        assertFalse(connector.lock(noPath, supplied).isPresent());
    }

    @Test
    void theLockWaitOptionSetsHowLongTheLockWaits() {
        File db = folder.resolve("wait.db").toFile();
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database(db.toString())
                .option("lock_wait", "300ms").build();
        MigrationLock lock = new SQLiteConnector().lock(config, null).orElseThrow(AssertionError::new);
        MigrationLock holder = new FileMigrationLock(() -> db);
        holder.acquire();
        try {
            IllegalStateException e = assertThrows(IllegalStateException.class, lock::acquire);

            assertTrue(e.getMessage().contains("waited 300 ms"), e.getMessage());
            assertTrue(e.getMessage().contains("wait.db.migrate.lock"), e.getMessage());
        } finally {
            holder.release();
        }
    }

    @Test
    void anInvalidLockWaitIsAConfigError() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite")
                .database(folder.resolve("bad.db").toString()).option("lock_wait", "soon").build();

        assertThrows(DatabaseConfigException.class, () -> new SQLiteConnector().lock(config, null));
    }

    @Test
    void anInMemoryReadDatabaseIsRefusedNamingTheConnectionAndOpensNothing() {
        File write = folder.resolve("write.db").toFile();
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database(write.toString())
                .read(side -> side.database(":memory:")).build();

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new SQLiteConnector().connect(config, null));

        assertTrue(e.getMessage().contains("main"), e.getMessage());
        assertFalse(write.exists());
    }

    @Test
    void aMemoryModeReadUrlIsRefusedNamingTheConnectionAndOpensNothing() {
        File write = folder.resolve("write.db").toFile();
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database(write.toString())
                .read(side -> side.url("jdbc:sqlite:file:r?mode=memory&cache=shared")).build();

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new SQLiteConnector().connect(config, null));

        assertTrue(e.getMessage().contains("main"), e.getMessage());
        assertFalse(write.exists());
    }

    @Test
    void aReadUrlOfAnotherDriverIsRefusedNamingTheConnectionAndKeyWithoutTheValue() {
        File write = folder.resolve("write.db").toFile();
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database(write.toString())
                .read(side -> side.url("jdbc:postgresql://r/app")).build();

        DatabaseConfigException e = assertThrows(DatabaseConfigException.class,
                () -> new SQLiteConnector().connect(config, null));

        assertEquals("main", e.connection().orElseThrow());
        assertEquals("read.url", e.key().orElseThrow());
        assertFalse(e.getMessage().contains("postgresql"), e.getMessage());
        assertFalse(write.exists());
    }

    @Test
    void anInMemoryWriteDatabaseWithAReadSideIsRefusedBeforeAnythingOpens() {
        File read = folder.resolve("read.db").toFile();
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database(":memory:")
                .read(side -> side.database(read.toString())).build();
        ConnectionConfig modeUrl = ConnectionConfig.builder("main").driver("sqlite")
                .url("jdbc:sqlite:file:w?mode=memory&cache=shared")
                .read(side -> side.database(read.toString())).build();

        DatabaseConfigException plain = assertThrows(DatabaseConfigException.class,
                () -> new SQLiteConnector().connect(config, null));
        assertThrows(DatabaseConfigException.class, () -> new SQLiteConnector().connect(modeUrl, null));

        assertTrue(plain.getMessage().contains("main"), plain.getMessage());
        assertFalse(read.exists());
    }

    @Test
    void theReadSourceRefusesAWrite() throws Exception {
        File read = folder.resolve("read.db").toFile();
        try (java.sql.Connection seed = java.sql.DriverManager.getConnection("jdbc:sqlite:" + read);
                java.sql.Statement statement = seed.createStatement()) {
            statement.execute("create table t (id integer)");
        }
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite")
                .database(folder.resolve("write.db").toString()).read(side -> side.database(read.toString())).build();

        try (java.sql.Connection connection = SQLiteConnector.readSource(config, null).getConnection();
                java.sql.Statement statement = connection.createStatement()) {
            assertThrows(java.sql.SQLException.class, () -> statement.executeUpdate("insert into t (id) values (1)"));
        }
    }

    @Test
    void aMissingReadFileIsNotCreatedAndTheReadFails() {
        File read = folder.resolve("absent.db").toFile();
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite")
                .database(folder.resolve("write.db").toString()).read(side -> side.database(read.toString())).build();

        assertThrows(java.sql.SQLException.class, () -> {
            try (java.sql.Connection connection = SQLiteConnector.readSource(config, null).getConnection();
                    java.sql.Statement statement = connection.createStatement()) {
                statement.execute("select 1");
            }
        });

        assertFalse(read.exists());
    }

    @Test
    void aFileReadDatabaseConnects() {
        SQLiteConnector connector = new SQLiteConnector();
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite")
                .database(folder.resolve("write.db").toString())
                .read(side -> side.database(folder.resolve("read.db").toString())).build();

        Connection connection = connector.connect(config, null);
        try {
            assertEquals("main", connection.getName());
        } finally {
            connector.close(connection);
        }
    }

    @Test
    void aReadSideThatSetsOnlyTheDatabaseInheritsTheWriteOptions() {
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite")
                .database(folder.resolve("write.db").toString()).option("foreign_keys", "false")
                .option("busy_timeout", "250").read(side -> side.database("/tmp/replica.db")).build();

        ConnectionConfig read = config.readConfig().orElseThrow(AssertionError::new);

        assertEquals("jdbc:sqlite:/tmp/replica.db?foreign_keys=false&busy_timeout=250", SQLiteConnector.jdbcUrl(read));
    }

    @Test
    void theMigrationLockOpensTheWriteFileOnly() {
        File write = folder.resolve("write.db").toFile();
        ConnectionConfig config = ConnectionConfig.builder("main").driver("sqlite").database(write.toString())
                .option("lock_wait", "200ms").read(side -> side.database(folder.resolve("read.db").toString())).build();
        MigrationLock lock = new SQLiteConnector().lock(config, null).orElseThrow(AssertionError::new);
        MigrationLock holder = new FileMigrationLock(() -> write);
        holder.acquire();
        try {
            IllegalStateException e = assertThrows(IllegalStateException.class, lock::acquire);

            assertTrue(e.getMessage().contains("write.db.migrate.lock"), e.getMessage());
            assertFalse(e.getMessage().contains("read.db"), e.getMessage());
        } finally {
            holder.release();
        }
        assertFalse(folder.resolve("read.db.migrate.lock").toFile().exists());
    }

    private static ConnectionConfig urlConfig(String url) {
        return ConnectionConfig.builder("main").driver("sqlite").url(url).build();
    }

    private static String messages(Throwable e) {
        StringBuilder out = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            out.append(t.getMessage()).append(" | ");
        }
        return out.toString();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static org.aristonis.diwan.database.migrations.Migration parentAndChild() {
        return step("2026_01_family", schema -> {
            schema.create("parents", t -> t.id());
            schema.create("children", t -> {
                t.id();
                t.foreignId("parent_id").constrained("parents");
            });
        }, schema -> {
            schema.drop("children");
            schema.drop("parents");
        });
    }
}
