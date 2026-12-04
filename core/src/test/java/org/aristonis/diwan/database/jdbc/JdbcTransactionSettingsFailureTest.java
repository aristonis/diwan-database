package org.aristonis.diwan.database.jdbc;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.driver.DriverSession;
import org.aristonis.diwan.database.driver.LockWaitGuard;
import org.aristonis.diwan.database.exception.DatabaseException;
import org.aristonis.diwan.database.exception.DriverException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What a read-only transaction leaves behind on a SQLite connection when it, or its cleanup, fails. */
class JdbcTransactionSettingsFailureTest {

    private static final String ON = "PRAGMA query_only = ON";
    private static final String OFF = "PRAGMA query_only = OFF";

    @TempDir
    Path folder;

    private RecordingSqliteSource source;
    private JdbcConnectionProvider pool;

    @BeforeEach
    void openSource() throws SQLException {
        useSource(new RecordingSqliteSource(folder.resolve("settings.db")));
        try (Statement statement = source.independentConnection().createStatement()) {
            statement.execute("create table t (id integer)");
        }
    }

    @AfterEach
    void closeSource() throws SQLException {
        source.close();
    }

    private void useSource(RecordingSqliteSource replacement) {
        source = replacement;
        pool = replacement.provider(false);
    }

    private Connection db() {
        return Connection.builder().name("pooled").connectionProvider(pool).build();
    }

    private int queryOnly() throws SQLException {
        return source.queryOnly();
    }

    private int count(String sql) {
        return source.count(sql);
    }

    private void failOn(String sql) {
        source.failNext(sql, Integer.MAX_VALUE, new SQLException("forced failure on " + sql));
    }

    /** Opens a session on the one connection and runs the read-only begin steps by hand. */
    private JdbcSession beginReadOnlySession(LockWaitGuard[] guardOut) {
        JdbcSession session = (JdbcSession) new JdbcDriver(pool).open();
        LockWaitGuard guard = session.transactionSettings(TransactionOptions.readOnly());
        guard.beforeBegin();
        session.begin();
        guard.afterBegin();
        guardOut[0] = guard;
        return session;
    }

    @Test
    void queryOnlyIsOffAfterACallbackFailure() throws SQLException {
        IllegalStateException boom = new IllegalStateException("boom");

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> db().transaction(tx -> {
                    throw boom;
                }, TransactionOptions.readOnly()));

        assertSame(boom, thrown);
        assertEquals(0, queryOnly());
    }

    @Test
    void queryOnlyIsOffAfterABeginThatFailed() throws SQLException {
        RecordingSqliteSource immediate = new RecordingSqliteSource(folder.resolve("settings.db"))
                .withImmediateTransactions().withBusyTimeout(0);
        source.close();
        useSource(immediate);
        java.sql.Connection holder = source.independentConnection();
        holder.setAutoCommit(false);
        holder.createStatement().execute("insert into t values (9)");
        try {
            assertThrows(DatabaseException.class,
                    () -> db().transaction(tx -> tx.select("select 1"), TransactionOptions.readOnly()));

            assertEquals(0, queryOnly());
            for (java.sql.Connection dropped : source.abortedConnections()) {
                assertEquals(0, RecordingSqliteSource.queryOnly(dropped));
            }
        } finally {
            holder.rollback();
        }
    }

    @Test
    void queryOnlyIsOffAfterAnOnThatFailed() throws SQLException {
        failOn(ON);

        assertThrows(DatabaseException.class,
                () -> db().transaction(tx -> tx.select("select 1"), TransactionOptions.readOnly()));

        assertEquals(0, queryOnly());
        assertEquals(1, count(OFF));
    }

    @Test
    void discardSendsOffBeforeTheConnectionIsAborted() {
        LockWaitGuard[] guard = new LockWaitGuard[1];
        JdbcSession session = beginReadOnlySession(guard);

        session.discard();

        List<String> events = source.events();
        assertEquals(1, count(ON));
        assertEquals(1, count(OFF));
        assertTrue(events.lastIndexOf("sql " + OFF) > events.lastIndexOf("sql " + ON));
        assertEquals(1, events.stream().filter("abort"::equals).count());
        assertTrue(events.lastIndexOf("abort") > events.lastIndexOf("sql " + OFF));
        assertEquals(1, source.closeCount());
    }

    @Test
    void rollbackAfterACallbackFailureInImmediateModeSucceedsWithOneOff() throws SQLException {
        useImmediateMode();
        IllegalStateException boom = new IllegalStateException("boom");

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> db().transaction(tx -> {
                    throw boom;
                }, TransactionOptions.readOnly()));

        assertSame(boom, thrown);
        assertEquals(0, thrown.getSuppressed().length);
        assertEquals(1, count(OFF));
        assertEquals(0, queryOnly());
    }

    @Test
    void closingAReadOnlySessionMidTransactionInImmediateModeSucceedsWithOneOff() throws SQLException {
        useImmediateMode();
        LockWaitGuard[] guard = new LockWaitGuard[1];
        DriverSession session = beginReadOnlySession(guard);

        assertDoesNotThrow(session::close);

        assertEquals(1, count(OFF));
        assertEquals(0, queryOnly());
    }

    @Test
    void offIsCountedOnceAfterACommit() throws SQLException {
        db().transaction(tx -> tx.select("select 1"), TransactionOptions.readOnly());

        assertEquals(1, count(ON));
        assertEquals(1, count(OFF));
        assertEquals(0, queryOnly());
    }

    @Test
    void offIsCountedOnceAfterACallbackFailure() throws SQLException {
        assertThrows(IllegalStateException.class, () -> db().transaction(tx -> {
            throw new IllegalStateException("boom");
        }, TransactionOptions.readOnly()));

        assertEquals(1, count(ON));
        assertEquals(1, count(OFF));
        assertEquals(0, queryOnly());
    }

    @Test
    void offIsCountedOncePerTransactionAcrossTwoTransactions() throws SQLException {
        Connection db = db();

        db.transaction(tx -> tx.select("select 1"), TransactionOptions.readOnly());
        db.transaction(tx -> tx.select("select 1"), TransactionOptions.readOnly());

        assertEquals(2, count(ON));
        assertEquals(2, count(OFF));
        assertEquals(0, queryOnly());
    }

    @Test
    void aFailingOffIsSuppressedOnACallbackFailureAndTheOffIsTriedAgainOnDiscard() {
        failOn(OFF);
        IllegalStateException boom = new IllegalStateException("boom");

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> db().transaction(tx -> {
                    throw boom;
                }, TransactionOptions.readOnly()));

        assertSame(boom, thrown);
        assertTrue(Arrays.stream(thrown.getSuppressed()).anyMatch(DatabaseException.class::isInstance));
        // Three attempts in total: one before the rollback, one when the transaction's settings are
        // restored (the failed OFF keeps the mark), and one when the failed session is discarded.
        assertEquals(3, count(OFF));
    }

    @Test
    void aFailingOffAfterASuccessfulCallbackIsThrown() {
        failOn(OFF);

        assertThrows(DatabaseException.class,
                () -> db().transaction(tx -> tx.select("select 1"), TransactionOptions.readOnly()));

        // Two attempts in total: one at the end of the transaction, one when the failed session is discarded.
        assertEquals(2, count(OFF));
    }

    @Test
    void aSessionWhoseOffFailedIsNotReusedAndDiscardSendsExactlyOneMoreOff() {
        failOn(OFF);
        LockWaitGuard[] guard = new LockWaitGuard[1];
        JdbcSession session = beginReadOnlySession(guard);

        assertThrows(DriverException.class, session::rollback);
        assertEquals(1, count(OFF));
        session.discard();

        // Two OFF attempts in total on this path: the failed one at the rollback, then one at discard.
        assertEquals(2, count(OFF));
        assertEquals(1, source.closeCount());
    }

    @Test
    void discardAfterANormalEndSendsNoExtraStatement() {
        LockWaitGuard[] guard = new LockWaitGuard[1];
        JdbcSession session = beginReadOnlySession(guard);
        session.commit();
        guard[0].restore();
        int sentBefore = source.statements().size();

        session.discard();

        assertEquals(sentBefore, source.statements().size());
        assertEquals(1, count(OFF));
    }

    @Test
    void aOneConnectionPoolHandsTheNextBorrowerACleanConnection() throws SQLException {
        Connection db = db();
        assertThrows(IllegalStateException.class, () -> db.transaction(tx -> {
            throw new IllegalStateException("boom");
        }, TransactionOptions.readOnly()));

        db.transaction(tx -> tx.insert("insert into t values (1)"));

        assertEquals(0, queryOnly());
        assertEquals(1, ((Number) db.scalar("select count(*) from t").orElseThrow()).intValue());
    }

    private void useImmediateMode() throws SQLException {
        source.close();
        useSource(new RecordingSqliteSource(folder.resolve("settings.db")).withImmediateTransactions());
    }
}
