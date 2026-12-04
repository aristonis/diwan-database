package org.aristonis.diwan.database;

import static org.aristonis.diwan.database.FakeDriver.failure;
import static org.aristonis.diwan.database.FakeDriver.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.junit.jupiter.api.Test;

/** Reads that fail with a lost connection are never run again when they belong to a transaction, a session or a pretend. */
class LostConnectionNoRetryPathsTest {

    private static final String SELECT = "select * from t";
    private static final List<Map<String, Object>> ROWS = Arrays.asList(row("id", 1L), row("id", 2L));

    private final FakeDriver driver = new FakeDriver().returns(SELECT, ROWS);

    private Connection connection() {
        return Connection.builder().name("main").driver(driver).build();
    }

    private static DriverException lost() {
        return failure("08006", DriverFailureKind.CONNECTION_LOST);
    }

    private long queryRuns() {
        return driver.calls().stream().filter(call -> call.startsWith("query ")).count();
    }

    @Test
    void aSelectThroughTheTransactionCallbackThatLosesTheConnectionFailsTheTransactionOnOneSession() {
        driver.failsOnce(SELECT, lost());
        Connection connection = connection();

        assertThrows(QueryException.class, () -> connection.transaction(tx -> tx.select(SELECT)));

        assertEquals(1, driver.sessionsOpened());
        assertEquals(1, queryRuns());
    }

    @Test
    void aSelectThroughATransactionScopeThatLosesTheConnectionThrowsOnOneSession() {
        driver.failsOnce(SELECT, lost());
        Connection connection = connection();

        try (TransactionScope scope = connection.beginTransaction()) {
            assertThrows(QueryException.class, () -> scope.select(SELECT));
        }

        assertEquals(1, driver.sessionsOpened());
        assertEquals(1, queryRuns());
    }

    @Test
    void aRootSelectFromAThreadBoundToATransactionThatLosesTheConnectionThrowsWithoutASecondSession() {
        driver.failsOnce(SELECT, lost());
        Connection connection = connection();

        assertThrows(QueryException.class, () -> connection.transaction(tx -> connection.select(SELECT)));

        assertEquals(1, driver.sessionsOpened());
        assertEquals(1, queryRuns());
    }

    @Test
    void aSelectInsideASessionCallbackThatLosesTheConnectionThrowsAndTheSessionIsNotReopened() {
        driver.failsOnce(SELECT, lost());
        Connection connection = connection();

        assertThrows(QueryException.class, () -> connection.session(s -> s.select(SELECT)));

        assertEquals(1, driver.sessionsOpened());
        assertEquals(1, queryRuns());
    }

    @Test
    void pretendOpensNoDriverSession() {
        driver.failsOnce(SELECT, lost());
        Connection connection = connection();

        connection.pretend(p -> p.select(SELECT));

        assertEquals(0, driver.sessionsOpened());
        assertEquals(0, queryRuns());
    }

    @Test
    void aFailureToOpenASessionWithALostStateOnARootSelectThrowsAfterOneOpenAttempt() {
        driver.failsToOpen(lost());
        Connection connection = connection();

        assertThrows(RuntimeException.class, () -> connection.select(SELECT));

        assertEquals(Arrays.asList("open"), driver.calls());
        assertEquals(0, driver.sessionsOpened());
    }

    @Test
    void aRootSelectOutsideItsOwnTransactionRetriesOnASecondSessionWhenBindingAndStrictModeAreOff() {
        driver.failsOnce(SELECT, lost());
        Connection connection = Connection.builder().name("main").driver(driver)
                .threadBoundTransactions(false).strictTransactions(false).build();

        List<Map<String, Object>> result = connection.transaction(tx -> connection.select(SELECT));

        assertEquals(ROWS, result);
        assertEquals(3, driver.sessionsOpened(), "the transaction session plus two own sessions for the root select");
        assertEquals(2, queryRuns());
        assertEquals(1, driver.calls().stream().filter("begin"::equals).count());
        assertEquals(1, driver.calls().stream().filter("commit"::equals).count());
        assertEquals(1, driver.calls().stream().filter("discard"::equals).count());
        assertFalse(driver.calls().contains("rollback"));
        assertEquals(0, driver.openSessions());
    }
}
