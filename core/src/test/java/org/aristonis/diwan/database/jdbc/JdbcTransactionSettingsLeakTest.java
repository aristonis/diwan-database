package org.aristonis.diwan.database.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.event.ConnectionListener;
import org.aristonis.diwan.database.event.TransactionEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Whether a read-only transaction leaves {@code query_only} on after an early failure, on real SQLite. */
class JdbcTransactionSettingsLeakTest {

    private static final String QUERY_ONLY = "PRAGMA query_only";
    private static final String QUERY_ONLY_OFF = "PRAGMA query_only = OFF";
    private static final String BUSY_STATEMENT = "select 'busy'";
    private static final int SQLITE_BUSY = 5;
    private static final int SQLITE_IOERR = 10;
    // The OFF sent before the rollback and the OFF of the core restore both fail; a later OFF works.
    private static final int OFF_FAILURES = 2;

    @TempDir
    Path folder;

    private RecordingSqliteSource source;

    @BeforeEach
    void openSource() {
        source = new RecordingSqliteSource(folder.resolve("leak.db"));
    }

    @AfterEach
    void closeEveryPhysicalConnection() throws SQLException {
        source.close();
    }

    private void failOffAndBusy() {
        source.failNext(QUERY_ONLY_OFF, OFF_FAILURES, new SQLException("disk I/O error", "HY000", SQLITE_IOERR));
        source.failNext(BUSY_STATEMENT, 1, new SQLException("database is locked", "", SQLITE_BUSY));
    }

    private static Connection connection(DataSource dataSource, ConnectionListener... listeners) {
        org.aristonis.diwan.database.ConnectionBuilder builder = Connection.builder().name("sqlite")
                .dataSource(dataSource);
        for (ConnectionListener listener : listeners) {
            builder.listener(listener);
        }
        return builder.build();
    }

    private static ConnectionListener refusingBeginning(RuntimeException refusal) {
        return new ConnectionListener() {
            @Override
            public void transactionBeginning(TransactionEvent event) {
                throw refusal;
            }
        };
    }

    private static long queryOnly(Connection db) {
        return ((Number) db.scalar(QUERY_ONLY).get()).longValue();
    }

    private void assertEveryPhysicalConnectionIsWritable() throws SQLException {
        for (java.sql.Connection physical : source.physicalConnections()) {
            assertEquals(0, RecordingSqliteSource.queryOnly(physical));
        }
    }

    @Test
    void aBeginningListenerFailureOnTheRootLeavesQueryOnlyOff() throws SQLException {
        IllegalArgumentException refused = new IllegalArgumentException("refused");
        Connection db = connection(source, refusingBeginning(refused));

        assertThrows(IllegalArgumentException.class,
                () -> db.transaction(tx -> tx.select("select 1"), TransactionOptions.readOnly()));

        assertEveryPhysicalConnectionIsWritable();
    }

    @Test
    void aBeginningListenerFailureInAHeldSessionLeavesQueryOnlyOffOnTheSession() {
        IllegalArgumentException refused = new IllegalArgumentException("refused");
        Connection db = connection(source, refusingBeginning(refused));

        long inSession = db.session(session -> {
            assertThrows(IllegalArgumentException.class,
                    () -> session.transaction(tx -> tx.select("select 1"), TransactionOptions.readOnly()));
            return queryOnly(session);
        });

        assertEquals(0L, inSession);
    }

    @Test
    void anErrorThrownByTheCallbackReachesTheCallerAndLeavesQueryOnlyOffOnTheRoot() throws SQLException {
        Connection db = connection(source);
        AssertionError error = new AssertionError("callback broke");

        AssertionError thrown = assertThrows(AssertionError.class, () -> db.transaction(tx -> {
            throw error;
        }, TransactionOptions.readOnly()));

        assertSame(error, thrown);
        assertEveryPhysicalConnectionIsWritable();
    }

    @Test
    void anErrorThrownByTheCallbackInAHeldSessionLeavesQueryOnlyOffOnTheSession() {
        Connection db = connection(source);
        AssertionError error = new AssertionError("callback broke");

        long inSession = db.session(session -> {
            AssertionError thrown = assertThrows(AssertionError.class, () -> session.transaction(tx -> {
                throw error;
            }, TransactionOptions.readOnly()));
            assertSame(error, thrown);
            return queryOnly(session);
        });

        assertEquals(0L, inSession);
    }

    @Test
    void aRetryAfterAFailedOffRunsOnTheSameSessionAndEndsWithQueryOnlyOff() throws SQLException {
        Connection db = connection(source);
        AtomicInteger runs = new AtomicInteger();

        String result = db.session(session -> session.transaction(tx -> {
            if (runs.incrementAndGet() == 1) {
                failOffAndBusy();
                tx.select(BUSY_STATEMENT);
            }
            return "second attempt";
        }, TransactionOptions.readOnly().withAttempts(2)));

        assertEquals("second attempt", result);
        assertEquals(2, runs.get());
        assertEquals(0, source.abortedConnections().size());
        assertEveryPhysicalConnectionIsWritable();
    }

    @Test
    void aFailedOffOnTheLastAttemptThrowsTheCallbackFailureAndTheDroppedSessionHasQueryOnlyOff()
            throws SQLException {
        Connection db = connection(source);
        AtomicInteger runs = new AtomicInteger();

        assertThrows(org.aristonis.diwan.database.exception.QueryException.class,
                () -> db.session(session -> session.transaction(tx -> {
                    runs.incrementAndGet();
                    failOffAndBusy();
                    tx.select(BUSY_STATEMENT);
                    return null;
                }, TransactionOptions.readOnly().withAttempts(1))));

        assertEquals(1, runs.get());
        assertEquals(1, source.abortedConnections().size());
        assertEquals(0L, RecordingSqliteSource.queryOnly(source.abortedConnections().get(0)));
    }
}
