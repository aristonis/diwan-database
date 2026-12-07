package org.aristonis.diwan.database.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.EnumSet;
import java.util.Set;
import org.aristonis.diwan.database.driver.DriverCapability;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.driver.DriverFailureMessages;
import org.aristonis.diwan.database.exception.DriverException;
import org.junit.jupiter.api.Test;

class JdbcFailuresTest {

    private static DriverException translate(String state, int code, String product) {
        return JdbcFailures.translate(new SQLException("raw text with secret@x", state, code), product);
    }

    @Test
    void recognisesUniqueViolationsOfEveryDatabase() {
        assertTrue(translate("23505", 0, "PostgreSQL").isUniqueViolation());
        assertTrue(translate("23000", 1062, "MySQL").isUniqueViolation());
        assertTrue(translate("23000", 1062, "MariaDB").isUniqueViolation());
        assertTrue(translate(null, 2067, "SQLite").isUniqueViolation());
        assertTrue(translate("23000", 2627, "Microsoft SQL Server").isUniqueViolation());
        assertTrue(translate("23000", 2601, "Microsoft SQL Server").isUniqueViolation());
        assertTrue(translate("23000", 1, "Oracle").isUniqueViolation());
    }

    @Test
    void readsSqliteUniqueViolationsFromThePrimaryCodeAndTheText() {
        SQLException sqlite = new SQLException("[SQLITE_CONSTRAINT_UNIQUE] A UNIQUE constraint failed", null, 19);

        assertTrue(JdbcFailures.translate(sqlite, "SQLite").isUniqueViolation());
        assertFalse(JdbcFailures.translate(new SQLException("[SQLITE_CONSTRAINT_NOTNULL]", null, 19), "SQLite")
                .isUniqueViolation());
    }

    @Test
    void treatsVendorCodeOneAsUniqueOnlyOnOracle() {
        assertFalse(translate(null, 1, "SQLite").isUniqueViolation());
        assertFalse(translate("HY000", 1, "MySQL").isUniqueViolation());
    }

    @Test
    void recognisesConcurrencyFailuresOfEveryDatabase() {
        assertTrue(translate("40001", 0, "PostgreSQL").isConcurrencyFailure());
        assertTrue(translate("40P01", 0, "PostgreSQL").isConcurrencyFailure());
        assertTrue(translate("40001", 1213, "MySQL").isConcurrencyFailure());
        assertTrue(translate("40001", 1205, "Microsoft SQL Server").isConcurrencyFailure());
        assertTrue(translate(null, 5, "SQLite").isConcurrencyFailure());
        assertTrue(translate(null, 6, "SQLite").isConcurrencyFailure());
    }

    @Test
    void neverTreatsALostConnectionAsAConcurrencyFailure() {
        SQLException lost = new SQLException("connection reset", "08006", 0);
        lost.setNextException(new SQLException("deadlock", "40001", 1213));

        assertFalse(JdbcFailures.translate(lost, "PostgreSQL").isConcurrencyFailure());
    }

    @Test
    void findsTheStateDeeperInTheChain() {
        SQLException outer = new SQLException("batch failed", null, 0);
        outer.setNextException(new SQLException("dup", "23505", 0));

        DriverException failure = JdbcFailures.translate(outer, "PostgreSQL");

        assertTrue(failure.isUniqueViolation());
    }

    @Test
    void survivesAChainThatLoops() {
        SQLException first = new SQLException("a", "XX000", 0);
        SQLException second = new SQLException("b", "XX000", 0);
        first.setNextException(second);
        second.setNextException(first);

        assertFalse(JdbcFailures.translate(first, "PostgreSQL").isUniqueViolation());
    }

    @Test
    void buildsItsMessageFromCodesOnlyAndKeepsTheOriginalAsCause() {
        SQLException original = new SQLException("Key (email)=(secret@x) already exists", "23505", 0);

        DriverException failure = JdbcFailures.translate(original, "PostgreSQL");

        assertFalse(failure.getMessage().contains("secret@x"));
        assertTrue(failure.getMessage().contains("23505"));
        assertSame(original, failure.getCause());
        assertEquals("23505", failure.sqlState().orElseThrow());
    }

    @Test
    void reportsCapabilitiesPerDatabase() {
        Set<DriverCapability> postgres = JdbcDriver.capabilities("PostgreSQL");
        Set<DriverCapability> mysql = JdbcDriver.capabilities("MySQL");
        Set<DriverCapability> sqlServer = JdbcDriver.capabilities("Microsoft SQL Server");
        Set<DriverCapability> oracle = JdbcDriver.capabilities("Oracle");

        assertTrue(postgres.contains(DriverCapability.SAVEPOINT_RELEASE)
                && postgres.contains(DriverCapability.TRANSACTIONAL_DDL));
        assertTrue(mysql.contains(DriverCapability.SAVEPOINT_RELEASE)
                && !mysql.contains(DriverCapability.TRANSACTIONAL_DDL));
        assertTrue(!sqlServer.contains(DriverCapability.SAVEPOINT_RELEASE)
                && sqlServer.contains(DriverCapability.TRANSACTIONAL_DDL));
        assertTrue(postgres.contains(DriverCapability.STREAMS_IN_TRANSACTION));
        assertFalse(mysql.contains(DriverCapability.STREAMS_IN_TRANSACTION)
                || sqlServer.contains(DriverCapability.STREAMS_IN_TRANSACTION)
                || JdbcDriver.capabilities("SQLite").contains(DriverCapability.STREAMS_IN_TRANSACTION));
        assertTrue(oracle.isEmpty());
        assertTrue(JdbcDriver.capabilities("SomethingElse").isEmpty());
    }

    @Test
    void readsVendorCodesOnlyForTheDatabaseThatOwnsThem() {
        assertFalse(translate("72000", 1555, "Oracle").isUniqueViolation());
        assertFalse(translate("72000", 2067, "Oracle").isUniqueViolation());
        assertFalse(translate(null, 5, "Oracle").isConcurrencyFailure());
        assertFalse(translate("HY000", 1213, "PostgreSQL").isConcurrencyFailure());
        assertFalse(translate("HY000", 2627, "MySQL").isUniqueViolation());
    }

    @Test
    void recognisesOracleDeadlocksAndSerializationFailures() {
        assertTrue(translate("61000", 60, "Oracle").isConcurrencyFailure());
        assertTrue(translate("72000", 8177, "Oracle").isConcurrencyFailure());
    }

    @Test
    void busyMessageNamesTheKind() {
        DriverException busy = translate(null, 5, "SQLite");

        assertEquals("Database failure (SQL state unknown, vendor code 5): concurrency, SQLITE_BUSY"
                + " [DWN-TXN-0001 concurrency]", busy.getMessage());
    }

    @Test
    void messageHoldsNoDatabaseText() {
        SQLException locked = new SQLException("database is locked, value secret-value-42", null, 5);

        DriverException failure = JdbcFailures.translate(locked, "SQLite");

        assertFalse(failure.getMessage().contains("secret-value-42"));
        assertFalse(failure.getMessage().contains("database is locked"));
    }

    @Test
    void commitOutcomeUnknownIsInTheMessage() {
        String message = DriverFailureMessages.message(
                EnumSet.of(DriverFailureKind.CONNECTION_LOST, DriverFailureKind.COMMIT_OUTCOME_UNKNOWN),
                "08006", 0, null);

        assertTrue(message.contains("connection lost, commit outcome unknown"), message);
    }

    @Test
    void mapsPostgresStatementCancelToCancelledOnly() {
        DriverException failure = translate("57014", 0, "PostgreSQL");

        assertTrue(failure.kinds().contains(DriverFailureKind.CANCELLED));
        assertFalse(failure.kinds().contains(DriverFailureKind.CONCURRENCY));
        assertFalse(failure.kinds().contains(DriverFailureKind.CONNECTION_LOST));
    }

    @Test
    void mapsPostgresLockNotAvailableToConcurrencyOnly() {
        DriverException failure = translate("55P03", 0, "PostgreSQL");

        assertTrue(failure.kinds().contains(DriverFailureKind.CONCURRENCY));
        assertFalse(failure.kinds().contains(DriverFailureKind.CANCELLED));
        assertFalse(failure.kinds().contains(DriverFailureKind.CONNECTION_LOST));
    }

    @Test
    void stateTablesGiveTheStableCodes() {
        assertEquals("DWN-TXN-0001", translate("40001", 0, "PostgreSQL").error().code());
        assertEquals("DWN-TXN-0001", translate(null, 5, "SQLite").error().code());
        assertEquals("DWN-QRY-0001", translate("57014", 0, "PostgreSQL").error().code());
        assertEquals("DWN-CNX-0001", translate("08006", 0, "PostgreSQL").error().code());
        assertEquals("DWN-CST-0003", translate("23514", 0, "PostgreSQL").error().code());
        assertEquals("DWN-CST-0004", translate("23502", 0, "PostgreSQL").error().code());
        assertEquals("DWN-UNK-0000", translate("42P01", 0, "PostgreSQL").error().code());
    }

    @Test
    void sqliteCheckAndNotNullAreReadFromTheText() {
        DriverException check = JdbcFailures.translate(new SQLException(
                "[SQLITE_CONSTRAINT_CHECK] A CHECK constraint failed (CHECK constraint failed: positive)", null, 19),
                "SQLite");
        DriverException notNull = JdbcFailures.translate(new SQLException(
                "[SQLITE_CONSTRAINT_NOTNULL] A NOT NULL constraint failed (NOT NULL constraint failed: t.a)", null,
                19), "SQLite");

        assertTrue(check.kinds().contains(DriverFailureKind.CHECK_VIOLATION));
        assertEquals("positive", check.error().key().orElseThrow());
        assertTrue(notNull.kinds().contains(DriverFailureKind.NOT_NULL_VIOLATION));
        assertEquals(java.util.Arrays.asList("a"), notNull.error().columns());
        assertTrue(notNull.getMessage().endsWith(" [DWN-CST-0004 not null violation (a)]"));
    }

    @Test
    void mapsPostgresAdminShutdownAndCrashShutdownToConnectionLost() {
        assertTrue(translate("57P02", 0, "PostgreSQL").kinds().contains(DriverFailureKind.CONNECTION_LOST));
        assertTrue(translate("57P03", 0, "PostgreSQL").kinds().contains(DriverFailureKind.CONNECTION_LOST));
    }

    @Test
    void mapsPostgresIdleSessionTimeoutToConnectionLost() {
        assertTrue(translate("57P05", 0, "PostgreSQL").kinds().contains(DriverFailureKind.CONNECTION_LOST));
        assertFalse(translate("57P05", 0, "PostgreSQL").kinds().contains(DriverFailureKind.CONCURRENCY));
    }

    /** Stands in for the PostgreSQL driver's exception, which exposes the server's error message by name. */
    public static final class ServerSideException extends SQLException {

        private static final long serialVersionUID = 1L;

        private final transient Object serverMessage;

        ServerSideException(String state, Object serverMessage) {
            super("raw text", state);
            this.serverMessage = serverMessage;
        }

        /** Returns the server error message, or {@code null} for a failure the driver raised itself. */
        public Object getServerErrorMessage() {
            return serverMessage;
        }
    }

    @Test
    void aPostgresFailureWithoutAServerMessageIsNotFromTheServer() {
        DriverException failure = JdbcFailures.translate(new ServerSideException("22P02", null), "PostgreSQL");

        assertFalse(failure.isFromServer());
    }

    @Test
    void aPostgresFailureWithAServerMessageIsFromTheServer() {
        DriverException failure = JdbcFailures.translate(new ServerSideException("23505", new Object()),
                "PostgreSQL");

        assertTrue(failure.isFromServer());
    }

    @Test
    void failuresOfOtherDatabasesAreAlwaysFromTheServer() {
        assertTrue(translate("23505", 0, "SQLite").isFromServer());
        assertTrue(translate("23505", 0, "MySQL").isFromServer());
    }
}
