package org.aristonis.diwan.database;

import static org.aristonis.diwan.database.FakeDriver.failure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.junit.jupiter.api.Test;

/** A commit refused with serialization failure state 40001 is retried while attempts remain, and nothing else is. */
class TransactionCommitRetryTest {

    private static final String SERIALIZATION_STATE = "40001";
    private static final List<String> RETRIED_EVENTS = Arrays.asList(
            "beginning:1", "committing:1", "rolledBack:1", "beginning:1", "committing:1", "committed:1");

    private final FakeDriver driver = new FakeDriver();
    private final RecordingListener listener = new RecordingListener();
    private final List<String> callbacks = new ArrayList<>();
    private final AtomicInteger runs = new AtomicInteger();

    private Connection connection() {
        return Connection.builder().name("main").driver(driver).listener(listener).build();
    }

    private String runWithCallbacks(Connection db, int attempts) {
        return db.transaction(tx -> {
            int run = runs.incrementAndGet();
            tx.afterCommit(() -> callbacks.add("commit" + run));
            tx.afterRollback(() -> callbacks.add("rollback" + run));
            return "result" + run;
        }, attempts);
    }

    private QueryException assertThrownAfterOneRun(DriverException commitFailure, String expectedState) {
        driver.failsToCommit(commitFailure);

        QueryException thrown = assertThrows(QueryException.class, () -> runWithCallbacks(connection(), 3));

        assertEquals(1, runs.get());
        assertEquals(expectedState, thrown.sqlState().orElse(""));
        return thrown;
    }

    @Test
    void retriesACommitRefusedWithState40001AndReturnsTheSecondResult() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE), 1);

        String result = runWithCallbacks(connection(), 2);

        assertEquals("result2", result);
        assertEquals(2, runs.get());
    }

    @Test
    void retriesACommitRefusedWithState40001AndTheConcurrencyKind() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE, DriverFailureKind.CONCURRENCY), 1);

        String result = runWithCallbacks(connection(), 2);

        assertEquals("result2", result);
        assertEquals(2, runs.get());
    }

    @Test
    void throwsACommitRefusedWithState40001WhenOnlyOneAttemptIsAllowed() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE, DriverFailureKind.CONCURRENCY), 1);

        QueryException thrown = assertThrows(QueryException.class, () -> runWithCallbacks(connection(), 1));

        assertEquals(1, runs.get());
        assertEquals(SERIALIZATION_STATE, thrown.sqlState().orElse(""));
        assertEquals(Arrays.asList("beginning:1", "committing:1", "rolledBack:1"), listener.phases());
        assertEquals(Arrays.asList("rollback1"), callbacks);
    }

    @Test
    void throwsTheCommitFailureOfTheLastAttemptWithoutMaskingItByTheRollback() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE, DriverFailureKind.CONCURRENCY), 2);

        QueryException thrown = assertThrows(QueryException.class, () -> runWithCallbacks(connection(), 2));

        assertEquals(2, runs.get());
        assertEquals(SERIALIZATION_STATE, thrown.sqlState().orElse(""));
        assertTrue(thrown.getMessage().contains("commit"), thrown.getMessage());
        assertEquals(Arrays.asList("rollback1", "rollback2"), callbacks);
    }

    @Test
    void doesNotRetryADeadlockRefusedAtCommit() {
        assertThrownAfterOneRun(failure("40P01", DriverFailureKind.CONCURRENCY), "40P01");
    }

    @Test
    void doesNotRetryALostConnectionAtCommit() {
        assertThrownAfterOneRun(failure("08006", DriverFailureKind.CONNECTION_LOST), "08006");
    }

    @Test
    void doesNotRetryAConnectionStateFailureWhoseMessageLooksLike40001() {
        DriverException lookalike = new DriverException("serialization failure 40001", "08007", 0, null,
                EnumSet.of(DriverFailureKind.CONNECTION_LOST));

        assertThrownAfterOneRun(lookalike, "08007");
    }

    @Test
    void doesNotRetryAUniqueViolationAtCommit() {
        assertThrownAfterOneRun(failure("23505", DriverFailureKind.UNIQUE_VIOLATION), "23505");
    }

    @Test
    void reportsTheEndEventsOfTheFailedAttemptAndTheRetryInOrder() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE, DriverFailureKind.CONCURRENCY), 1);

        runWithCallbacks(connection(), 2);

        assertEquals(RETRIED_EVENTS, listener.phases());
    }

    @Test
    void reportsTheEndEventsInTheSameOrderWhenTheCommitFailureHasNoKind() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE), 1);

        runWithCallbacks(connection(), 2);

        assertEquals(RETRIED_EVENTS, listener.phases());
    }

    @Test
    void runsTheRollbackCallbacksOfTheFailedAttemptAndTheCommitCallbacksOfTheRetryOnce() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE, DriverFailureKind.CONCURRENCY), 1);

        runWithCallbacks(connection(), 2);

        assertEquals(Arrays.asList("rollback1", "commit2"), callbacks);
    }
}
