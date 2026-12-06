package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.junit.jupiter.api.Test;

/** Reads inside a transaction, a transaction scope, a session or a bound thread stay on the write side. */
class ReadWriteScopesTest {

    private static final String READ_SQL = "select * from users";
    private static final String READ_CALL = "query " + READ_SQL + " []";
    private static final List<Map<String, Object>> USERS = List.of(FakeDriver.row("id", 1));

    private final FakeDriver write = new FakeDriver().returns(READ_SQL, USERS);
    private final FakeDriver read = new FakeDriver().returns(READ_SQL, USERS);

    private DriverException readSideDown() {
        return FakeDriver.failure("08006", DriverFailureKind.CONNECTION_LOST);
    }

    private Connection connection(boolean isBound, boolean isStrict) {
        return Connection.builder().name("main").driver(write).readDriver(read)
                .threadBoundTransactions(isBound).strictTransactions(isStrict).build();
    }

    @Test
    void readsInsideATransactionCallbackRunOnTheWriteSide() {
        read.failsToOpen(readSideDown());
        Connection connection = connection(true, true);

        Rows rows = connection.transaction(tx -> tx.select(READ_SQL));

        assertEquals(USERS, rows.toMaps());
        assertTrue(write.calls().contains(READ_CALL), write.calls().toString());
        assertTrue(read.calls().isEmpty(), read.calls().toString());
    }

    @Test
    void readsOnATransactionScopeRunOnTheWriteSide() {
        read.failsToOpen(readSideDown());
        Connection connection = connection(true, true);

        try (TransactionScope tx = connection.beginTransaction()) {
            tx.select(READ_SQL);
            tx.commit();
        }

        assertTrue(write.calls().contains(READ_CALL), write.calls().toString());
        assertTrue(read.calls().isEmpty(), read.calls().toString());
    }

    @Test
    void readsInsideASessionRunOnTheWriteSide() {
        read.failsToOpen(readSideDown());
        Connection connection = connection(true, true);

        Rows rows = connection.session(session -> session.select(READ_SQL));

        assertEquals(USERS, rows.toMaps());
        assertTrue(write.calls().contains(READ_CALL), write.calls().toString());
        assertTrue(read.calls().isEmpty(), read.calls().toString());
    }

    @Test
    void rootReadsFromAThreadBoundByATransactionRunOnTheWriteSide() {
        read.failsToOpen(readSideDown());
        Connection connection = connection(true, true);

        Rows rows = connection.transaction(tx -> connection.select(READ_SQL));

        assertEquals(USERS, rows.toMaps());
        assertTrue(write.calls().contains(READ_CALL), write.calls().toString());
        assertTrue(read.calls().isEmpty(), read.calls().toString());
    }

    @Test
    void rootReadsFromAThreadBoundByAJoinedTransactionRunOnTheWriteSide() {
        read.failsToOpen(readSideDown());
        Connection connection = connection(true, true);

        try (TransactionScope tx = connection.beginJoinedTransaction()) {
            connection.select(READ_SQL);
            tx.commit();
        }

        assertTrue(write.calls().contains(READ_CALL), write.calls().toString());
        assertTrue(read.calls().isEmpty(), read.calls().toString());
    }

    @Test
    void strictModeRefusesARootReadInsideItsOwnTransactionScopeWithoutTouchingTheReadSide() {
        read.failsToOpen(readSideDown());
        Connection connection = connection(false, true);

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> {
            TransactionScope scope = connection.beginTransaction();
            try {
                connection.select(READ_SQL);
            } finally {
                scope.close();
            }
        });

        assertTrue(error.getMessage().contains("transaction"), error.getMessage());
        assertTrue(read.calls().isEmpty(), read.calls().toString());
        assertFalse(write.calls().contains(READ_CALL), write.calls().toString());
    }

    @Test
    void aRootReadAfterCommitOpensOnTheReadSide() {
        Connection connection = connection(true, true);
        connection.transaction(tx -> tx.select(READ_SQL));

        Rows rows = connection.select(READ_SQL);

        assertEquals(USERS, rows.toMaps());
        assertEquals(List.of("open", READ_CALL, "close"), read.calls());
    }

    @Test
    void rootReadsAndWritesFromABoundThreadBothJoinTheBoundTransaction() {
        read.failsToOpen(readSideDown());
        Connection connection = connection(true, true);

        connection.transaction(tx -> {
            connection.select(READ_SQL);
            connection.insert("insert into users values (2)");
            return null;
        });

        assertEquals(1, write.sessionsOpened());
        assertTrue(write.calls().contains(READ_CALL), write.calls().toString());
        assertTrue(write.calls().contains("execute insert into users values (2) []"), write.calls().toString());
        assertTrue(read.calls().isEmpty(), read.calls().toString());
    }
}
