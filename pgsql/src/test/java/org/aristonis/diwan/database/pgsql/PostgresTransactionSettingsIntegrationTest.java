package org.aristonis.diwan.database.pgsql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.TransactionIsolation;
import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.junit.jupiter.api.Test;

/** The isolation level and read-only mode of a transaction against a real PostgreSQL server. */
class PostgresTransactionSettingsIntegrationTest {

    private static final String READ_ONLY_VIOLATION = "25006";
    private static final String SERVER_DEFAULT_ISOLATION = "read committed";
    private static final Duration TWO_SECONDS = Duration.ofSeconds(2);

    private static Connection over(DataSource source, String name) {
        return Connection.builder().name(name).dataSource(source).build();
    }

    private static void createItems(Connection db) {
        PostgresSchema.of(db).create("items", t -> {
            t.id();
            t.string("name");
        });
        db.insert("insert into items (name) values ('a')");
    }

    private static String show(Connection db, String setting) {
        return String.valueOf(db.scalar("show " + setting).get());
    }

    private static long count(Connection db) {
        return ((Number) db.scalar("select count(*) from items").get()).longValue();
    }

    private static String sqlStateOf(QueryException error) {
        return ((DriverException) error.getCause()).sqlState().orElse("");
    }

    private static TransactionOptions at(TransactionIsolation level) {
        return TransactionOptions.isolation(level);
    }

    private static void assertIsolation(String expected, TransactionIsolation level) {
        Connection db = PostgresServer.newDatabase();

        String inside = db.transaction(tx -> show(tx, "transaction_isolation"), at(level));

        assertEquals(expected, inside);
    }

    @Test
    void readCommittedIsAppliedInsideTheTransaction() {
        assertIsolation("read committed", TransactionIsolation.READ_COMMITTED);
    }

    @Test
    void repeatableReadIsAppliedInsideTheTransaction() {
        assertIsolation("repeatable read", TransactionIsolation.REPEATABLE_READ);
    }

    @Test
    void serializableIsAppliedInsideTheTransaction() {
        assertIsolation("serializable", TransactionIsolation.SERIALIZABLE);
    }

    @Test
    void isolationAndLockWaitAreBothInEffectInsideTheTransaction() {
        Connection db = PostgresServer.newDatabase();
        TransactionOptions options = at(TransactionIsolation.SERIALIZABLE).withLockWait(TWO_SECONDS);

        String[] inside = db.transaction(
                tx -> new String[] {show(tx, "transaction_isolation"), show(tx, "lock_timeout")}, options);

        assertEquals("serializable", inside[0]);
        assertEquals("2s", inside[1]);
    }

    @Test
    void repeatableReadKeepsOneSnapshotForTheWholeTransaction() {
        String database = PostgresServer.newDatabaseName();
        Connection db = over(PostgresServer.dataSource(database), "main");
        Connection other = over(PostgresServer.dataSource(database), "other");
        createItems(db);

        long[] counts = db.transaction(tx -> {
            long first = count(tx);
            other.insert("insert into items (name) values ('b')");
            return new long[] {first, count(tx)};
        }, at(TransactionIsolation.REPEATABLE_READ));

        assertEquals(1L, counts[0]);
        assertEquals(1L, counts[1]);
        assertEquals(2L, count(db));
    }

    private static void assertSecondReadSeesNewRow(TransactionOptions options) {
        String database = PostgresServer.newDatabaseName();
        Connection db = over(PostgresServer.dataSource(database), "main");
        Connection other = over(PostgresServer.dataSource(database), "other");
        createItems(db);

        long[] counts = db.transaction(tx -> {
            long first = count(tx);
            other.insert("insert into items (name) values ('b')");
            return new long[] {first, count(tx)};
        }, options);

        assertEquals(1L, counts[0]);
        assertEquals(2L, counts[1]);
    }

    @Test
    void readCommittedSeesARowCommittedByAnotherConnectionMidTransaction() {
        assertSecondReadSeesNewRow(at(TransactionIsolation.READ_COMMITTED));
    }

    @Test
    void noOptionsSeesARowCommittedByAnotherConnectionMidTransaction() {
        assertSecondReadSeesNewRow(TransactionOptions.none());
    }

    private static void assertReadOnlyRejects(Consumer<Connection> statement, Consumer<Connection> afterwards) {
        Connection db = PostgresServer.newDatabase();
        createItems(db);

        QueryException error = assertThrows(QueryException.class,
                () -> db.transaction(tx -> {
                    statement.accept(tx);
                    return null;
                }, TransactionOptions.readOnly()));

        assertEquals(READ_ONLY_VIOLATION, sqlStateOf(error));
        afterwards.accept(db);
    }

    private static void assertRowUntouched(Connection db) {
        assertEquals(1L, count(db));
        assertEquals("a", String.valueOf(db.scalar("select name from items").get()));
    }

    @Test
    void readOnlyTransactionRejectsAnInsertAndRollsBack() {
        assertReadOnlyRejects(tx -> tx.insert("insert into items (name) values ('b')"),
                PostgresTransactionSettingsIntegrationTest::assertRowUntouched);
    }

    @Test
    void readOnlyTransactionRejectsAnUpdateAndRollsBack() {
        assertReadOnlyRejects(tx -> tx.update("update items set name = 'x'"),
                PostgresTransactionSettingsIntegrationTest::assertRowUntouched);
    }

    @Test
    void readOnlyTransactionRejectsADeleteAndRollsBack() {
        assertReadOnlyRejects(tx -> tx.delete("delete from items"),
                PostgresTransactionSettingsIntegrationTest::assertRowUntouched);
    }

    @Test
    void readOnlyTransactionRejectsCreateTableAndRollsBack() {
        assertReadOnlyRejects(tx -> tx.statement("create table extra (id int)"),
                db -> assertNull(db.scalar("select to_regclass('extra')").orElse(null)));
    }

    @Test
    void readOnlyTransactionStillReads() {
        Connection db = PostgresServer.newDatabase();
        createItems(db);

        long rows = db.transaction(PostgresTransactionSettingsIntegrationTest::count,
                TransactionOptions.readOnly());

        assertEquals(1L, rows);
    }

    private static void assertSessionBackToDefaults(Connection db) {
        assertEquals(SERVER_DEFAULT_ISOLATION, show(db, "transaction_isolation"));
        assertEquals("off", show(db, "transaction_read_only"));
        db.transaction(tx -> tx.insert("insert into items (name) values ('after')"));
        assertEquals(2L, count(db));
    }

    private static Connection oneConnectionItems() {
        String database = PostgresServer.newDatabaseName();
        Connection db = over(new HeldConnectionDataSource(PostgresServer.dataSource(database)), "held");
        createItems(db);
        return db;
    }

    @Test
    void settingsDoNotLeakToTheConnectionAfterACommit() {
        Connection db = oneConnectionItems();
        TransactionOptions options = at(TransactionIsolation.SERIALIZABLE).withReadOnly().withLockWait(TWO_SECONDS);

        String inside = db.transaction(tx -> show(tx, "transaction_read_only"), options);

        assertEquals("on", inside);
        assertSessionBackToDefaults(db);
    }

    @Test
    void settingsDoNotLeakToTheConnectionAfterARollback() {
        Connection db = oneConnectionItems();
        TransactionOptions options = at(TransactionIsolation.SERIALIZABLE).withReadOnly();

        assertThrows(QueryException.class, () -> db.transaction(tx -> {
            tx.insert("insert into items (name) values ('b')");
            return null;
        }, options));

        assertSessionBackToDefaults(db);
    }
}
