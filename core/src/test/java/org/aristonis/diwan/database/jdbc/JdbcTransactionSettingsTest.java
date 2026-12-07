package org.aristonis.diwan.database.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.TransactionIsolation;
import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.exception.DriverException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The statements a SQLite transaction sends for read-only and isolation options, on one real connection. */
class JdbcTransactionSettingsTest {

    private static final String ON = "sql PRAGMA query_only = ON";
    private static final String OFF = "sql PRAGMA query_only = OFF";
    private static final String BEGIN = "setAutoCommit false";
    private static final String END = "setAutoCommit true";
    private static final String SELECT_SQL = "select id from t";
    private static final String CALLBACK_SQL = "update t set id = 2";
    private static final int SQLITE_READONLY = 8;

    @TempDir
    Path folder;

    private RecordingSqliteSource source;

    @AfterEach
    void closeSource() throws SQLException {
        if (source != null) {
            source.close();
        }
    }

    private Connection open(boolean isImmediate) {
        source = new RecordingSqliteSource(folder.resolve(isImmediate ? "immediate.db" : "deferred.db"));
        if (isImmediate) {
            source.withImmediateTransactions();
        }
        Connection db = Connection.builder().name("settings").dataSource(source).build();
        db.statement("create table t (id integer)");
        db.insert("insert into t values (1)");
        source.clearEvents();
        return db;
    }

    private Connection open() {
        return open(false);
    }

    private static int readPragma(Connection db, String pragma) {
        return ((Number) db.select("PRAGMA " + pragma).get(0).toMap().values().iterator().next()).intValue();
    }

    private static int vendorCodeOf(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof DriverException) {
                return ((DriverException) cause).vendorCode();
            }
        }
        throw new AssertionError("no driver failure in the cause chain of " + failure);
    }

    private static int count(List<String> events, String event) {
        return Collections.frequency(events, event);
    }

    private List<String> eventsOfTransaction(Connection db, TransactionOptions options) {
        db.transaction(tx -> tx.update(CALLBACK_SQL), options);
        return source.events();
    }

    private List<String> readOnlyEvents(Connection db, TransactionOptions options) {
        db.transaction(tx -> tx.select(SELECT_SQL), options);
        return source.events();
    }

    private void assertReadOnlyRefused(Consumer<Connection> statement) {
        Connection db = open();

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> db.transaction(tx -> {
                    statement.accept(tx);
                    return null;
                }, TransactionOptions.readOnly()));

        assertEquals(SQLITE_READONLY, vendorCodeOf(failure));
        assertEquals(0, readPragma(db, "query_only"));
        assertEquals(1, db.select("select id from t").size());
    }

    @Test
    void aPlainTransactionSendsOnlyItsOwnStatements() {
        Connection db = open();

        List<String> events = eventsOfTransaction(db, TransactionOptions.none());

        assertEquals(Arrays.asList(BEGIN, "sql " + CALLBACK_SQL, END), events);
    }

    @Test
    void aReadOnlyTransactionTurnsQueryOnlyOnAfterTheBeginAndOffAfterTheCommit() {
        Connection db = open();

        List<String> events = readOnlyEvents(db, TransactionOptions.readOnly());

        assertEquals(Arrays.asList(BEGIN, ON, "sql " + SELECT_SQL, END, OFF), events);
    }

    @Test
    void aReadOnlyTransactionThatRollsBackSendsOffRightBeforeTheRollback() {
        Connection db = open();

        assertThrows(IllegalStateException.class, () -> db.transaction(tx -> {
            tx.select("select id from t");
            throw new IllegalStateException("stop");
        }, TransactionOptions.readOnly()));

        List<String> events = source.events();
        assertEquals(Arrays.asList(BEGIN, ON, "sql " + SELECT_SQL, OFF, "rollback"), events.subList(0, 5));
        assertEquals(1, count(events, OFF));
    }

    @Test
    void aReadOnlyTransactionSendsExactlyTwoExtraStatementsAndNeverReadsTheOldValue() {
        Connection db = open();
        List<String> plain = readOnlyEvents(db, TransactionOptions.none());
        source.clearEvents();

        List<String> readOnly = readOnlyEvents(db, TransactionOptions.readOnly());

        List<String> expected = new ArrayList<>(plain);
        expected.add(1, ON);
        expected.add(OFF);
        assertEquals(expected, readOnly);
        assertFalse(readOnly.contains("sql PRAGMA query_only"));
    }

    @Test
    void eachIsolationLevelAloneSendsTheSameStatementsAsAPlainTransaction() {
        Connection db = open();
        List<String> plain = eventsOfTransaction(db, TransactionOptions.none());

        for (TransactionIsolation level : TransactionIsolation.values()) {
            source.clearEvents();
            List<String> events = eventsOfTransaction(db, TransactionOptions.isolation(level));

            assertEquals(plain, events, "isolation " + level);
        }
    }

    @Test
    void isolationCombinedWithReadOnlySendsTheReadOnlyStatementsOnly() {
        Connection db = open();

        List<String> events = readOnlyEvents(db,
                TransactionOptions.isolation(TransactionIsolation.SERIALIZABLE).withReadOnly());

        assertEquals(Arrays.asList(BEGIN, ON, "sql " + SELECT_SQL, END, OFF), events);
    }

    @Test
    void queryOnlyReadsZeroAfterACommitAndAfterARollback() {
        Connection db = open();

        db.transaction(tx -> tx.select("select id from t"), TransactionOptions.readOnly());
        int afterCommit = readPragma(db, "query_only");
        assertThrows(IllegalStateException.class, () -> db.transaction(tx -> {
            throw new IllegalStateException("stop");
        }, TransactionOptions.readOnly()));
        int afterRollback = readPragma(db, "query_only");

        assertEquals(0, afterCommit);
        assertEquals(0, afterRollback);
    }

    @Test
    void anInsertInsideAReadOnlyTransactionFailsWithTheReadOnlyCode() {
        assertReadOnlyRefused(tx -> tx.insert("insert into t values (3)"));
    }

    @Test
    void anUpdateInsideAReadOnlyTransactionFailsWithTheReadOnlyCode() {
        assertReadOnlyRefused(tx -> tx.update(CALLBACK_SQL));
    }

    @Test
    void aDeleteInsideAReadOnlyTransactionFailsWithTheReadOnlyCode() {
        assertReadOnlyRefused(tx -> tx.delete("delete from t"));
    }

    @Test
    void aSchemaChangeInsideAReadOnlyTransactionFailsWithTheReadOnlyCode() {
        assertReadOnlyRefused(tx -> tx.statement("create table other (id integer)"));
    }

    @Test
    void aSelectInsideAReadOnlyTransactionWorks() {
        Connection db = open();

        List<?> rows = db.transaction(tx -> tx.select("select id from t"), TransactionOptions.readOnly());

        assertNotNull(rows);
        assertEquals(1, rows.size());
    }

    @Test
    void aReadOnlyTransactionCommitsAndRollsBackInAnImmediateModeDataSource() {
        Connection db = open(true);

        db.transaction(tx -> tx.select("select id from t"), TransactionOptions.readOnly());
        List<String> afterCommit = source.events();
        source.clearEvents();
        assertThrows(IllegalStateException.class, () -> db.transaction(tx -> {
            tx.select("select id from t");
            throw new IllegalStateException("stop");
        }, TransactionOptions.readOnly()));
        List<String> afterRollback = source.events();

        assertEquals(1, count(afterCommit, OFF));
        assertEquals(1, count(afterRollback, OFF));
        assertTrue(afterRollback.indexOf(OFF) + 1 == afterRollback.indexOf("rollback"));
        assertEquals(0, readPragma(db, "query_only"));
        assertEquals(1, db.select("select id from t").size());
    }

    @Test
    void aReadOnlyTransactionWithALockWaitRestoresBusyTimeoutBeforeQueryOnly() {
        Connection db = open();
        int original = readPragma(db, "busy_timeout");
        source.clearEvents();

        db.transaction(tx -> tx.select("select id from t"),
                TransactionOptions.readOnly().withLockWait(Duration.ofMillis(250)));
        List<String> events = source.events();

        int restoreBusy = events.lastIndexOf("sql PRAGMA busy_timeout = " + original);
        assertTrue(events.contains("sql PRAGMA busy_timeout = 250"));
        assertTrue(restoreBusy > events.indexOf("sql PRAGMA busy_timeout = 250"));
        assertTrue(restoreBusy < events.indexOf(OFF), "busy_timeout is restored first: " + events);
        assertEquals(1, count(events, OFF));
        assertEquals(original, readPragma(db, "busy_timeout"));
        assertEquals(0, readPragma(db, "query_only"));
    }
}
