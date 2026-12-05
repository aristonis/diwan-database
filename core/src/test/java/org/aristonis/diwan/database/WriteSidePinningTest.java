package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.migrations.DatabaseMigrationRepository;
import org.aristonis.diwan.database.query.Processor;
import org.aristonis.diwan.database.query.QueryCursor;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.aristonis.diwan.database.sqlite.SQLiteQueryGrammar;
import org.aristonis.diwan.database.sqlite.SQLiteSchema;
import org.junit.jupiter.api.Test;

/** Statements that must see the newest data run on the write side of a root that has a read side. */
class WriteSidePinningTest {

    private static final String SELECT = "select * from \"users\"";

    private final FakeDriver write = new FakeDriver();
    private final FakeDriver brokenRead = new FakeDriver()
            .failsToOpen(FakeDriver.failure("08001", DriverFailureKind.CONNECTION_LOST));
    private final FakeDriver workingRead = new FakeDriver();

    private static Connection root(FakeDriver writeDriver, FakeDriver readDriver) {
        return Connection.builder().name("main").driver(writeDriver).readDriver(readDriver).build();
    }

    private static QueryFactory factory(Connection connection) {
        return QueryFactory.of(connection, new SQLiteQueryGrammar(""), new Processor());
    }

    private boolean ranOnWrite(String text) {
        return write.calls().stream().anyMatch(call -> call.contains(text));
    }

    @Test
    void lockForUpdateRunsOnTheWriteSide() {
        QueryFactory db = factory(root(write, brokenRead));

        db.table("users").lockForUpdate().get();

        assertTrue(ranOnWrite(SELECT));
        assertTrue(brokenRead.calls().isEmpty());
    }

    @Test
    void sharedLockRunsOnTheWriteSide() {
        QueryFactory db = factory(root(write, brokenRead));

        db.table("users").sharedLock().get();

        assertTrue(ranOnWrite(SELECT));
        assertTrue(brokenRead.calls().isEmpty());
    }

    @Test
    void aLockedCursorRunsOnTheWriteSide() {
        QueryFactory db = factory(root(write, brokenRead));

        try (QueryCursor<?> cursor = db.table("users").lockForUpdate().cursor()) {
            assertTrue(cursor != null);
        }

        assertTrue(ranOnWrite(SELECT));
        assertTrue(brokenRead.calls().isEmpty());
    }

    @Test
    void existsOfALockedBuilderRunsOnTheReadSide() {
        QueryFactory db = factory(root(write, workingRead));

        db.table("users").lockForUpdate().exists();

        assertTrue(workingRead.calls().stream().anyMatch(call -> call.contains("exists")));
        assertTrue(write.calls().isEmpty());
    }

    @Test
    void anUnlockedGetRunsOnTheReadSide() {
        QueryFactory db = factory(root(write, workingRead));

        db.table("users").get();

        assertTrue(workingRead.calls().stream().anyMatch(call -> call.contains(SELECT)));
        assertTrue(write.calls().isEmpty());
    }

    @Test
    void writeSideOfARootWithoutAReadSideIsTheSameObject() {
        Connection plain = Connection.builder().name("main").driver(write).build();

        assertSame(plain, plain.writeSide());
    }

    @Test
    void writeSideOfARootWithAReadSideIsAnotherConnectionThatOpensOnWrite() {
        Connection root = root(write, brokenRead);

        Connection twin = root.writeSide();
        twin.select("select 1");

        assertNotSame(root, twin);
        assertTrue(ranOnWrite("select 1"));
        assertTrue(brokenRead.calls().isEmpty());
    }

    @Test
    void writeSideOfTheTwinIsTheSameTwin() {
        Connection twin = root(write, brokenRead).writeSide();

        assertSame(twin, twin.writeSide());
    }

    @Test
    void aSchemaOverTheRootUsesTheTwinAndChecksTablesOnWrite() {
        Connection root = root(write, brokenRead);

        Schema schema = SQLiteSchema.of(root);
        schema.hasTable("users");

        assertNotSame(root, schema.connection());
        assertSame(root.writeSide(), schema.connection());
        assertTrue(ranOnWrite("select"));
        assertTrue(brokenRead.calls().isEmpty());
    }

    @Test
    void migrationRepositoryReadsTheRanListOnWrite() {
        Connection root = root(write, brokenRead);
        DatabaseMigrationRepository repository = new DatabaseMigrationRepository(SQLiteSchema.of(root));

        List<String> ran = repository.getRan();

        assertTrue(ran.isEmpty());
        assertTrue(ranOnWrite("select"));
        assertTrue(brokenRead.calls().isEmpty());
    }

    @Test
    void truncateThroughTheQueryFactoryRunsItsLookupsOnWrite() {
        QueryFactory db = factory(root(write, brokenRead));

        db.truncate(List.of("users"));

        assertTrue(ranOnWrite("pragma_foreign_key_list"));
        assertEquals(List.of(), brokenRead.calls());
    }
}
