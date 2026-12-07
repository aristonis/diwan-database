package org.aristonis.diwan.database.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.sql.SQLException;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.TransactionIsolation;
import org.aristonis.diwan.database.TransactionOptions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Isolation and read-only settings on SQLite where the session is held by the caller, where the
 * thread is bound to its transaction, and where the transaction belongs to someone else.
 */
class JdbcTransactionSettingsSessionTest {

    private static final String REFUSED = "An isolation level and read-only cannot be changed in a transaction"
            + " this library did not begin";

    private static final String QUERY_ONLY_ON = "PRAGMA query_only = ON";

    private static final String QUERY_ONLY_OFF = "PRAGMA query_only = OFF";

    @TempDir
    Path folder;

    private RecordingSqliteSource source;

    @BeforeEach
    void createTable() throws SQLException {
        source = new RecordingSqliteSource(folder.resolve("settings.db"));
        try (java.sql.Statement setup = source.independentConnection().createStatement()) {
            setup.execute("create table t (id integer primary key, v)");
        }
    }

    @AfterEach
    void closeSource() throws SQLException {
        source.close();
    }

    @Test
    void aConnectionWithAutoCommitOffRefusesAnIsolationLevelAndReleasesTheConnection() {
        source.withAutoCommitOff();
        Connection db = externalConnection();

        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> db.transaction(
                tx -> tx.select("select 1"), TransactionOptions.isolation(TransactionIsolation.SERIALIZABLE)));

        assertEquals(REFUSED, failure.getMessage());
        assertEquals(0, source.openBorrows());
    }

    @Test
    void aConnectionWithAutoCommitOffRefusesReadOnlyAndReleasesTheConnection() {
        source.withAutoCommitOff();
        Connection db = externalConnection();

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> db.transaction(tx -> tx.select("select 1"), TransactionOptions.readOnly()));

        assertEquals(REFUSED, failure.getMessage());
        assertEquals(0, source.openBorrows());
    }

    @Test
    void aPlainTransactionStillRunsOnAConnectionWithAutoCommitOff() {
        source.withAutoCommitOff();
        Connection db = externalConnection();

        Number inside = db.transaction(tx -> {
            tx.insert("insert into t (id, v) values (1, 'a')");
            return (Number) tx.scalar("select count(*) from t").orElseThrow();
        });

        assertEquals(1, inside.intValue());
        assertEquals(0, source.openBorrows());
    }

    @Test
    void anAttemptsOnlyTransactionStillRunsOnAConnectionWithAutoCommitOff() {
        source.withAutoCommitOff();
        Connection db = externalConnection();

        Number inside = db.transaction(tx -> {
            tx.insert("insert into t (id, v) values (1, 'a')");
            return (Number) tx.scalar("select count(*) from t").orElseThrow();
        }, TransactionOptions.attempts(2));

        assertEquals(1, inside.intValue());
        assertEquals(0, source.openBorrows());
    }

    @Test
    void aHeldSessionSendsOffOncePerTransactionAndEndsWithQueryOnlyOff() throws SQLException {
        Connection db = Connection.builder().name("held").dataSource(source).build();

        Object atEnd = db.session(session -> {
            session.transaction(tx -> tx.select("select count(*) from t"), TransactionOptions.readOnly());
            session.transaction(tx -> tx.select("select count(*) from t"), TransactionOptions.readOnly());
            return session.select("pragma query_only").get(0).toMap().values().iterator().next();
        });

        assertEquals(0, ((Number) atEnd).intValue());
        assertEquals(2, source.count(QUERY_ONLY_ON));
        assertEquals(2, source.count(QUERY_ONLY_OFF));
        assertEquals(0, source.queryOnly());
    }

    @Test
    void aThreadBoundTransactionSendsOffOnceAndEndsWithQueryOnlyOff() throws SQLException {
        Connection db = Connection.builder().name("bound").dataSource(source)
                .threadBoundTransactions(true).build();

        db.transaction(tx -> db.select("select count(*) from t"), TransactionOptions.readOnly());

        assertEquals(1, source.count(QUERY_ONLY_ON));
        assertEquals(1, source.count(QUERY_ONLY_OFF));
        assertEquals(0, source.queryOnly());
    }

    private Connection externalConnection() {
        return Connection.builder().name("external").connectionProvider(source.provider(true)).build();
    }
}
