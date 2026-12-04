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

/** On a held session, a commit refused with state 40001 is retried on the same session while attempts remain. */
class TransactionCommitRetrySessionTest {

    private static final String SERIALIZATION_STATE = "40001";

    private final FakeDriver driver = new FakeDriver();
    private final RecordingListener listener = new RecordingListener();
    private final List<String> callbacks = new ArrayList<>();
    private final AtomicInteger runs = new AtomicInteger();
    private final Connection db =
            Connection.builder().name("main").driver(driver).listener(listener).build();

    private String runInSession(int attempts) {
        return db.session(session -> session.transaction(tx -> {
            int run = runs.incrementAndGet();
            tx.afterCommit(() -> callbacks.add("commit" + run));
            tx.afterRollback(() -> callbacks.add("rollback" + run));
            return "result" + run;
        }, TransactionOptions.attempts(attempts)));
    }

    @Test
    void retriesACommitRefusedWithState40001OnTheSameSessionAndReturnsTheSecondResult() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE), 1);

        String result = runInSession(2);

        assertEquals("result2", result);
        assertEquals(2, runs.get());
        assertEquals(1, driver.sessionsOpened());
    }

    @Test
    void retriesACommitRefusedWithState40001AndTheConcurrencyKind() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE, DriverFailureKind.CONCURRENCY), 1);

        String result = runInSession(2);

        assertEquals("result2", result);
        assertEquals(2, runs.get());
        assertEquals(1, driver.sessionsOpened());
    }

    @Test
    void throwsACommitRefusedWithState40001WhenOnlyOneAttemptIsAllowed() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE, DriverFailureKind.CONCURRENCY), 1);

        QueryException thrown = assertThrows(QueryException.class, () -> runInSession(1));

        assertEquals(1, runs.get());
        assertEquals(SERIALIZATION_STATE, thrown.sqlState().orElse(""));
    }

    @Test
    void throwsTheCommitFailureOfTheLastAttemptWithoutMaskingItByTheRollback() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE, DriverFailureKind.CONCURRENCY), 2);

        QueryException thrown = assertThrows(QueryException.class, () -> runInSession(2));

        assertEquals(2, runs.get());
        assertEquals(SERIALIZATION_STATE, thrown.sqlState().orElse(""));
        assertTrue(thrown.getMessage().contains("commit"), thrown.getMessage());
    }

    @Test
    void doesNotRetryAConnectionStateFailureWhoseMessageLooksLike40001() {
        DriverException lookalike = new DriverException("serialization failure 40001", "08007", 0, null,
                EnumSet.of(DriverFailureKind.CONNECTION_LOST));
        driver.failsToCommit(lookalike);

        QueryException thrown = assertThrows(QueryException.class, () -> runInSession(3));

        assertEquals(1, runs.get());
        assertEquals("08007", thrown.sqlState().orElse(""));
    }

    @Test
    void reportsTheEndEventsOfTheFailedAttemptAndTheRetryInOrder() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE, DriverFailureKind.CONCURRENCY), 1);

        runInSession(2);

        assertEquals(Arrays.asList("beginning:1", "committing:1", "rolledBack:1", "beginning:1", "committing:1",
                "committed:1"), listener.phases());
    }

    @Test
    void reportsTheEndEventsOfAFailedOnlyAttemptOnce() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE), 1);

        assertThrows(QueryException.class, () -> runInSession(1));

        assertEquals(Arrays.asList("beginning:1", "committing:1", "rolledBack:1"), listener.phases());
    }

    @Test
    void runsTheRollbackCallbacksOfTheFailedAttemptAndTheCommitCallbacksOfTheRetryOnce() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE, DriverFailureKind.CONCURRENCY), 1);

        runInSession(2);

        assertEquals(Arrays.asList("rollback1", "commit2"), callbacks);
    }

    @Test
    void runsTheRollbackCallbacksOfEveryAttemptWhenTheLastCommitFails() {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE, DriverFailureKind.CONCURRENCY), 2);

        assertThrows(QueryException.class, () -> runInSession(2));

        assertEquals(Arrays.asList("rollback1", "rollback2"), callbacks);
    }
}
