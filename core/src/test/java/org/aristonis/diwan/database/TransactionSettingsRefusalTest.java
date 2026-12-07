package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** An isolation level and read-only are refused on a nested or externally begun transaction, before any savepoint. */
class TransactionSettingsRefusalTest {

    private static final String NESTED_MESSAGE =
            "An isolation level and read-only apply only to the outermost transaction";
    private static final String EXTERNAL_MESSAGE =
            "An isolation level and read-only cannot be changed in a transaction this library did not begin";
    private static final String LOCK_WAIT_NESTED_MESSAGE = "A lock wait applies only to the outermost transaction";
    private static final TransactionOptions ISOLATION = TransactionOptions.isolation(TransactionIsolation.SERIALIZABLE);
    private static final TransactionOptions READ_ONLY = TransactionOptions.readOnly();
    private static final TransactionOptions BOTH = ISOLATION.withReadOnly();

    private final FakeDriver driver = new FakeDriver().supportsTransactionSettings().supportsLockWait();

    private Connection connection() {
        return Connection.builder().name("main").driver(driver).build();
    }

    private Connection threadBoundConnection() {
        return Connection.builder().name("main").driver(driver).threadBoundTransactions(true).build();
    }

    private boolean hasCall(String prefix) {
        return driver.calls().stream().anyMatch(call -> call.startsWith(prefix));
    }

    private void assertNestedRefused(Connection connection, TransactionOptions options) {
        AtomicInteger ran = new AtomicInteger();

        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                connection.transaction(tx -> connection.transaction(inner -> ran.incrementAndGet(), options)));

        assertEquals(NESTED_MESSAGE, error.getMessage());
        assertEquals(0, ran.get());
        assertFalse(hasCall("savepoint"), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }

    private void assertNestedOnTxRefused(TransactionOptions options) {
        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                connection().transaction(tx -> tx.transaction(inner -> 1, options)));

        assertEquals(NESTED_MESSAGE, error.getMessage());
        assertFalse(hasCall("savepoint"), driver.calls().toString());
    }

    @Test
    void refusesANestedTransactionWithAnIsolationLevel() {
        assertNestedOnTxRefused(ISOLATION);
    }

    @Test
    void refusesANestedTransactionWithReadOnly() {
        assertNestedOnTxRefused(READ_ONLY);
    }

    @Test
    void refusesANestedTransactionWithBothSettings() {
        assertNestedOnTxRefused(BOTH);
    }

    @Test
    void refusesANestedTransactionWhoseSettingEqualsTheOuterOne() {
        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                connection().transaction(tx -> tx.transaction(inner -> 1, ISOLATION), ISOLATION));

        assertEquals(NESTED_MESSAGE, error.getMessage());
        assertFalse(hasCall("savepoint"), driver.calls().toString());
    }

    @Test
    void refusesAThreadBoundRootCallWithAnIsolationLevel() {
        assertNestedRefused(threadBoundConnection(), ISOLATION);
    }

    @Test
    void refusesAThreadBoundRootCallWithReadOnly() {
        assertNestedRefused(threadBoundConnection(), READ_ONLY);
    }

    @Test
    void refusesAThreadBoundRootCallWithBothSettings() {
        assertNestedRefused(threadBoundConnection(), BOTH);
    }

    @Test
    void refusesAThreadBoundRootCallWhoseSettingEqualsTheOuterOne() {
        Connection connection = threadBoundConnection();

        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                connection.transaction(tx -> connection.transaction(inner -> 1, READ_ONLY), READ_ONLY));

        assertEquals(NESTED_MESSAGE, error.getMessage());
        assertFalse(hasCall("savepoint"), driver.calls().toString());
    }

    @Test
    void stillRunsANestedTransactionWithAttemptsOnly() {
        int result = connection().transaction(tx -> tx.transaction(inner -> 7, TransactionOptions.attempts(2)));

        assertEquals(7, result);
        assertTrue(hasCall("savepoint"), driver.calls().toString());
        assertFalse(hasCall("settings"), driver.calls().toString());
    }

    @Test
    void refusesAnExternalTransactionWithAnIsolationLevelAndReleasesTheSession() {
        driver.insideExternalTransaction();

        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                connection().transaction(tx -> 1, ISOLATION));

        assertEquals(EXTERNAL_MESSAGE, error.getMessage());
        assertTrue(driver.calls().contains("close"), driver.calls().toString());
        assertFalse(hasCall("savepoint"), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void refusesAnExternalTransactionWithReadOnlyAndReleasesTheSession() {
        driver.insideExternalTransaction();

        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                connection().transaction(tx -> 1, READ_ONLY));

        assertEquals(EXTERNAL_MESSAGE, error.getMessage());
        assertTrue(driver.calls().contains("close"), driver.calls().toString());
        assertFalse(hasCall("savepoint"), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void stillTakesASavepointInAnExternalTransactionWithoutSettings() {
        driver.insideExternalTransaction();

        int result = connection().transaction(tx -> 3);

        assertEquals(3, result);
        assertTrue(hasCall("savepoint"), driver.calls().toString());
        assertFalse(hasCall("settings"), driver.calls().toString());
    }

    @Test
    void keepsTheLockWaitRefusalOfANestedTransaction() {
        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                connection().transaction(tx -> tx.transaction(inner -> 1,
                        TransactionOptions.lockWait(Duration.ofMillis(250)))));

        assertEquals(LOCK_WAIT_NESTED_MESSAGE, error.getMessage());
        assertFalse(hasCall("savepoint"), driver.calls().toString());
    }

    @Test
    void keepsIgnoringALockWaitInAnExternalTransaction() {
        driver.insideExternalTransaction();

        int result = connection().transaction(tx -> 5, TransactionOptions.lockWait(Duration.ofMillis(250)));

        assertEquals(5, result);
        assertFalse(hasCall("lockWait"), driver.calls().toString());
        assertTrue(hasCall("savepoint"), driver.calls().toString());
    }

    @Test
    void runsThePretendCallbackOnceWithAllThreeSettingsAndThrowsNothing() {
        AtomicInteger runs = new AtomicInteger();
        TransactionOptions options = BOTH.withLockWait(Duration.ofMillis(250));

        List<LoggedQuery> queries = connection().pretend(p ->
                p.transaction(tx -> runs.incrementAndGet(), options));

        assertEquals(1, runs.get());
        assertTrue(queries.isEmpty());
        assertEquals(0, driver.sessionsOpened());
    }

    @Test
    void keepsTheSamePublicMethodSetOnConnection() {
        List<String> expected = Arrays.asList("affectingStatement", "afterCommit", "afterRollback",
                "beginJoinedTransaction", "beginTransaction", "builder", "canDeferUntilCommit", "cursor",
                "delete", "events", "exactDecimalDigits", "getDriverInfo", "getName", "getTablePrefix",
                "insert", "pretend", "scalar", "select", "selectOne", "session", "statement", "stickyWrites",
                "transaction", "transactionLevel", "unprepared", "update", "withStatementLockWait", "writeSide");

        List<String> actual = new ArrayList<>(new TreeSet<>(Arrays.stream(Connection.class.getMethods())
                .map(Method::getName).toList()));

        assertEquals(expected, actual);
    }
}
