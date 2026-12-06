package org.aristonis.diwan.database;

import static org.aristonis.diwan.database.FakeDriver.failure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;

/**
 * A transaction retry asks the connection's retry policy after Diwan's own guards pass, on the root connection
 * and on a held session alike.
 */
class TransactionRetryPolicyTest {

    private static final String FAILING = "update t set a = 1";
    private static final String PROBE = "pragma probe";
    private static final String DEADLOCK_STATE = "40P01";
    private static final String SERIALIZATION_STATE = "40001";
    private static final String LOCK_NOT_AVAILABLE_STATE = "55P03";
    private static final String SECRET = "x@y.test";

    /** Where the transaction runs: straight on the connection, or through a held session. */
    enum Mode {
        ROOT,
        SESSION;

        <T> T run(Connection db, TransactionCallback<T> callback, TransactionOptions options) {
            if (this == ROOT) {
                return db.transaction(callback, options);
            }
            return db.session(session -> session.transaction(callback, options));
        }

        <T> T run(Connection db, TransactionCallback<T> callback, int attempts) {
            return run(db, callback, TransactionOptions.attempts(attempts));
        }
    }

    /** Policy that remembers every question and answers by a rule. */
    private static final class RecordingPolicy implements RetryPolicy {

        private final List<RetryAttempt> asked = new ArrayList<>();
        private final Predicate<RetryAttempt> decision;

        RecordingPolicy(Predicate<RetryAttempt> decision) {
            this.decision = decision;
        }

        @Override
        public boolean shouldRetry(RetryAttempt attempt) {
            asked.add(attempt);
            return decision.test(attempt);
        }
    }

    private final FakeDriver driver = new FakeDriver();
    private final RecordingListener listener = new RecordingListener();
    private final AtomicInteger runs = new AtomicInteger();
    private final List<String> callbacks = new ArrayList<>();

    private Connection connection(RetryPolicy policy) {
        return Connection.builder().name("main").driver(driver).listener(listener).retryPolicy(policy).build();
    }

    private Connection defaultConnection() {
        return Connection.builder().name("main").driver(driver).listener(listener).build();
    }

    private TransactionCallback<Integer> updating(String sql) {
        return tx -> {
            runs.incrementAndGet();
            return tx.update(sql);
        };
    }

    private static String stateOf(RetryAttempt attempt) {
        return attempt.failure().sqlState().orElse("");
    }

    // default policy

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void theDefaultPolicyRetriesADeadlockUpToTheAttempts(Mode mode) {
        driver.failsWithConcurrency(FAILING, 2);

        int changed = mode.run(defaultConnection(), updating(FAILING), 3);

        assertEquals(0, changed);
        assertEquals(3, runs.get());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void theDefaultPolicyGivesUpAtTheAttemptCap(Mode mode) {
        driver.failsWithConcurrency(FAILING, 5);

        QueryException thrown = assertThrows(QueryException.class,
                () -> mode.run(defaultConnection(), updating(FAILING), 3));

        assertTrue(thrown.isConcurrencyFailure());
        assertEquals(3, runs.get());
    }

    // a policy that refuses by state

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void aPolicyRefusingLockNotAvailableStopsAfterTheFirstAttemptForThatState(Mode mode) {
        driver.failsTimes(FAILING, failure(LOCK_NOT_AVAILABLE_STATE, DriverFailureKind.CONCURRENCY), 1);
        RecordingPolicy policy = new RecordingPolicy(attempt -> !LOCK_NOT_AVAILABLE_STATE.equals(stateOf(attempt)));

        QueryException thrown = assertThrows(QueryException.class,
                () -> mode.run(connection(policy), updating(FAILING), 3));

        assertEquals(1, runs.get());
        assertEquals(1, policy.asked.size());
        assertEquals(LOCK_NOT_AVAILABLE_STATE, thrown.sqlState().orElse(""));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void aPolicyRefusingLockNotAvailableStillRetriesADeadlock(Mode mode) {
        driver.failsTimes(FAILING, failure(DEADLOCK_STATE, DriverFailureKind.CONCURRENCY), 1);
        RecordingPolicy policy = new RecordingPolicy(attempt -> !LOCK_NOT_AVAILABLE_STATE.equals(stateOf(attempt)));

        int changed = mode.run(connection(policy), updating(FAILING), 3);

        assertEquals(0, changed);
        assertEquals(2, runs.get());
        assertEquals(1, policy.asked.size());
    }

    // NEVER

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void theNeverPolicyRunsTheCallbackOnceWhateverTheAttempts(Mode mode) {
        driver.failsWithConcurrency(FAILING, 5);

        QueryException thrown = assertThrows(QueryException.class,
                () -> mode.run(connection(RetryPolicy.NEVER), updating(FAILING), 5));

        assertTrue(thrown.isConcurrencyFailure());
        assertEquals(1, runs.get());
    }

    // what the policy is told

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void thePolicyIsToldTheKindTheFailedRunTheCapAndTheDriversState(Mode mode) {
        driver.failsWithConcurrency(FAILING, 2);
        RecordingPolicy policy = new RecordingPolicy(attempt -> true);

        mode.run(connection(policy), updating(FAILING), 4);

        assertEquals(3, runs.get());
        assertEquals(2, policy.asked.size());
        for (int i = 0; i < policy.asked.size(); i++) {
            RetryAttempt asked = policy.asked.get(i);
            assertEquals(RetryKind.CONCURRENCY, asked.kind());
            assertEquals(i + 1, asked.attempt());
            assertEquals(4, asked.maxAttempts());
            assertEquals(SERIALIZATION_STATE, stateOf(asked));
        }
    }

    // guards the policy cannot override

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void anAlwaysYesPolicyStillStopsAtTheAttemptCap(Mode mode) {
        driver.failsWithConcurrency(FAILING, 9);
        RecordingPolicy policy = new RecordingPolicy(attempt -> true);

        assertThrows(QueryException.class, () -> mode.run(connection(policy), updating(FAILING), 3));

        assertEquals(3, runs.get());
        assertEquals(2, policy.asked.size());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void anAlwaysYesPolicyDoesNotRetryAfterTheCommitWasSent(Mode mode) {
        driver.failsToCommit(failure(DEADLOCK_STATE, DriverFailureKind.CONCURRENCY));
        RecordingPolicy policy = new RecordingPolicy(attempt -> true);

        assertThrows(QueryException.class, () -> mode.run(connection(policy), updating(FAILING), 3));

        assertEquals(1, runs.get());
        assertTrue(policy.asked.isEmpty());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void aCommitRefusedWithState40001IsStillRetriedAndAsksThePolicy(Mode mode) {
        driver.failsToCommitTimes(failure(SERIALIZATION_STATE), 1);
        RecordingPolicy policy = new RecordingPolicy(attempt -> true);

        mode.run(connection(policy), updating(FAILING), 2);

        assertEquals(2, runs.get());
        assertEquals(1, policy.asked.size());
        assertEquals(SERIALIZATION_STATE, stateOf(policy.asked.get(0)));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void anAlwaysYesPolicyDoesNotRetryACallerOwnedTransaction(Mode mode) {
        driver.insideExternalTransaction().failsWithConcurrency(FAILING, 1);
        RecordingPolicy policy = new RecordingPolicy(attempt -> true);

        assertThrows(QueryException.class, () -> mode.run(connection(policy), updating(FAILING), 3));

        assertEquals(1, runs.get());
        assertTrue(policy.asked.isEmpty());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void anAlwaysYesPolicyDoesNotRetryAConcurrencyFailureFromAnotherSession(Mode mode) {
        QueryException foreign = new QueryException("other", "update x set a = 1", Arrays.asList(),
                failure(SERIALIZATION_STATE, DriverFailureKind.CONCURRENCY), false);
        RecordingPolicy policy = new RecordingPolicy(attempt -> true);

        assertThrows(IllegalStateException.class, () -> mode.run(connection(policy), tx -> {
            runs.incrementAndGet();
            throw new IllegalStateException("wrapped", foreign);
        }, 3));

        assertEquals(1, runs.get());
        assertTrue(policy.asked.isEmpty());
    }

    // when the policy is not asked

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void thePolicyIsNotAskedWhenOnlyOneAttemptIsAllowed(Mode mode) {
        driver.failsWithConcurrency(FAILING, 1);
        RecordingPolicy policy = new RecordingPolicy(attempt -> true);

        assertThrows(QueryException.class, () -> mode.run(connection(policy), updating(FAILING), 1));

        assertEquals(1, runs.get());
        assertTrue(policy.asked.isEmpty());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void thePolicyIsNotAskedForAFailureThatIsNotAConcurrencyFailure(Mode mode) {
        driver.failsOn(FAILING, failure("42P01"));
        RecordingPolicy policy = new RecordingPolicy(attempt -> true);

        assertThrows(QueryException.class, () -> mode.run(connection(policy), updating(FAILING), 3));

        assertEquals(1, runs.get());
        assertTrue(policy.asked.isEmpty());
    }

    // a throwing policy

    private void assertPolicyFailureSuppressed(Throwable thrown, String message) {
        boolean isFound = false;
        for (Throwable suppressed : thrown.getSuppressed()) {
            if (suppressed instanceof IllegalArgumentException && message.equals(suppressed.getMessage())) {
                isFound = true;
            }
        }
        assertTrue(isFound, Arrays.toString(thrown.getSuppressed()));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void aThrowingPolicyMeansNoRetryAndTheOriginalFailureStaysPrimary(Mode mode) {
        driver.failsWithConcurrency(FAILING, 3);
        RetryPolicy policy = attempt -> {
            throw new IllegalArgumentException("policy broke");
        };

        QueryException thrown = assertThrows(QueryException.class,
                () -> mode.run(connection(policy), updating(FAILING), 3));

        assertEquals(1, runs.get());
        assertTrue(thrown.isConcurrencyFailure());
        assertPolicyFailureSuppressed(thrown, "policy broke");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void aPolicyThatThrowsAnErrorMeansNoRetryAndTheOriginalFailureStaysPrimary(Mode mode) {
        driver.failsWithConcurrency(FAILING, 3);
        AssertionError error = new AssertionError("policy error");
        RetryPolicy policy = attempt -> {
            throw error;
        };

        QueryException thrown = assertThrows(QueryException.class,
                () -> mode.run(connection(policy), updating(FAILING), 3));

        assertEquals(1, runs.get());
        assertTrue(Arrays.asList(thrown.getSuppressed()).contains(error), Arrays.toString(thrown.getSuppressed()));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void aPolicyThatSneakyThrowsACheckedExceptionMeansNoRetryAndTheOriginalFailureStaysPrimary(Mode mode) {
        driver.failsWithConcurrency(FAILING, 3);
        java.io.IOException checked = new java.io.IOException("policy io");
        RetryPolicy policy = attempt -> TransactionRetryPolicyTest.<RuntimeException>sneakyThrow(checked);

        QueryException thrown = assertThrows(QueryException.class,
                () -> mode.run(connection(policy), updating(FAILING), 3));

        assertEquals(1, runs.get());
        assertTrue(Arrays.asList(thrown.getSuppressed()).contains(checked), Arrays.toString(thrown.getSuppressed()));
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> boolean sneakyThrow(Throwable failure) throws E {
        throw (E) failure;
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void aThrowingPolicyUnderSanitizedCausesStillSuppressesItsFailureOnTheOriginal(Mode mode) {
        driver.failsWithConcurrency(FAILING, 3);
        RetryPolicy policy = attempt -> {
            throw new IllegalArgumentException("policy broke");
        };
        Connection db = Connection.builder().name("main").driver(driver).retryPolicy(policy)
                .sanitizeDriverCause(true).build();

        QueryException thrown = assertThrows(QueryException.class, () -> mode.run(db, updating(FAILING), 3));

        assertEquals(1, runs.get());
        assertPolicyFailureSuppressed(thrown, "policy broke");
    }

    // sanitized cause

    private DriverException failureWithRawCause(SQLException raw) {
        return new DriverException("driver failure " + DEADLOCK_STATE, DEADLOCK_STATE, 7,
                "deadlock detected for " + SECRET, raw, EnumSet.of(DriverFailureKind.CONCURRENCY));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void thePolicyGetsTheSanitizedCauseWhenSanitizeDriverCauseIsOn(Mode mode) {
        SQLException raw = new SQLException("deadlock for " + SECRET, DEADLOCK_STATE, 7);
        driver.failsTimes(FAILING, failureWithRawCause(raw), 1);
        RecordingPolicy policy = new RecordingPolicy(attempt -> true);
        Connection db = Connection.builder().name("main").driver(driver).retryPolicy(policy)
                .sanitizeDriverCause(true).build();

        mode.run(db, updating(FAILING), 2);

        DriverException seen = policy.asked.get(0).failure();
        assertInstanceOf(SQLException.class, seen.getCause());
        assertNotSame(raw, seen.getCause());
        assertFalse(String.valueOf(seen.getCause().getMessage()).contains(SECRET));
        assertEquals(DEADLOCK_STATE, ((SQLException) seen.getCause()).getSQLState());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void thePolicyGetsTheRawCauseWhenSanitizeDriverCauseIsOff(Mode mode) {
        SQLException raw = new SQLException("deadlock for " + SECRET, DEADLOCK_STATE, 7);
        driver.failsTimes(FAILING, failureWithRawCause(raw), 1);
        RecordingPolicy policy = new RecordingPolicy(attempt -> true);

        mode.run(connection(policy), updating(FAILING), 2);

        assertSame(raw, policy.asked.get(0).failure().getCause());
    }

    // restore failure after a commit, held session

    @Test
    void aLockWaitRestoreFailureAfterACommitEndsTheTransactionOnceAndDoesNotAskThePolicy() {
        DriverException restoreFailure = failure(SERIALIZATION_STATE, DriverFailureKind.CONCURRENCY);
        driver.supportsTransactionSettings().failsSettingsStep(FakeDriver.SettingsStep.RESTORE, restoreFailure, 1);
        RecordingPolicy policy = new RecordingPolicy(attempt -> true);
        Connection db = connection(policy);

        DriverException thrown = assertThrows(DriverException.class, () -> db.session(session ->
                session.transaction(tx -> {
                    runs.incrementAndGet();
                    tx.afterCommit(() -> callbacks.add("commit"));
                    tx.afterRollback(() -> callbacks.add("rollback"));
                    return tx.update(FAILING);
                }, TransactionOptions.readOnly().withAttempts(3))));

        assertSame(restoreFailure, thrown);
        assertEquals(1, runs.get());
        assertTrue(policy.asked.isEmpty());
        assertEquals(Arrays.asList("beginning:1", "committing:1", "committed:1"), listener.phases());
        assertEquals(Arrays.asList("commit"), callbacks);
    }

    // session loop with a refusing policy

    @Test
    void aRefusedRetryInASessionEndsTheAttemptOnceAndRunsItsRollbackCallbackOnce() {
        driver.failsWithConcurrency(FAILING, 1);
        RecordingPolicy policy = new RecordingPolicy(attempt -> false);
        Connection db = connection(policy);

        assertThrows(QueryException.class, () -> db.session(session -> session.transaction(tx -> {
            runs.incrementAndGet();
            tx.afterCommit(() -> callbacks.add("commit"));
            tx.afterRollback(() -> callbacks.add("rollback"));
            return tx.update(FAILING);
        }, 3)));

        assertEquals(1, runs.get());
        assertEquals(1, policy.asked.size());
        assertEquals(Arrays.asList("beginning:1", "rolledBack:1"), listener.phases());
        assertEquals(Arrays.asList("rollback"), callbacks);
    }

    @Test
    void anAcceptedRetryInASessionKeepsTheEventOrderAndRunsEachAttemptsCallbacksOnce() {
        driver.failsWithConcurrency(FAILING, 1);
        RecordingPolicy policy = new RecordingPolicy(attempt -> true);
        Connection db = connection(policy);

        db.session(session -> session.transaction(tx -> {
            int run = runs.incrementAndGet();
            tx.afterCommit(() -> callbacks.add("commit" + run));
            tx.afterRollback(() -> callbacks.add("rollback" + run));
            return tx.update(FAILING);
        }, 3));

        assertEquals(2, runs.get());
        assertEquals(Arrays.asList("beginning:1", "rolledBack:1", "beginning:1", "committing:1", "committed:1"),
                listener.phases());
        assertEquals(Arrays.asList("rollback1", "commit2"), callbacks);
    }

    // thread binding

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void nothingIsBoundToTheThreadWhileThePolicyRuns(Mode mode) {
        driver.failsWithConcurrency(FAILING, 1);
        AtomicInteger levelInPolicy = new AtomicInteger(-1);
        AtomicReference<Connection> holder = new AtomicReference<>();
        RetryPolicy policy = attempt -> {
            levelInPolicy.set(holder.get().transactionLevel());
            holder.get().statement(PROBE);
            return true;
        };
        Connection db = Connection.builder().name("main").driver(driver).retryPolicy(policy)
                .threadBoundTransactions(true).strictTransactions(false).build();
        holder.set(db);

        mode.run(db, updating(FAILING), 2);

        List<String> calls = driver.calls();
        int probe = calls.indexOf("execute " + PROBE + " []");
        assertEquals(0, levelInPolicy.get());
        assertEquals(2, runs.get());
        assertTrue(probe > calls.indexOf("rollback"), calls.toString());
        assertEquals(0, db.transactionLevel());
    }

    @Test
    void aPolicyThatUsesTheRootInStrictModeIsRefusedAndTheOriginalFailureStaysPrimary() {
        driver.failsWithConcurrency(FAILING, 1);
        AtomicReference<Connection> holder = new AtomicReference<>();
        RetryPolicy policy = attempt -> {
            holder.get().statement(PROBE);
            return true;
        };
        Connection db = Connection.builder().name("main").driver(driver).retryPolicy(policy).build();
        holder.set(db);

        QueryException thrown = assertThrows(QueryException.class, () -> Mode.ROOT.run(db, updating(FAILING), 2));

        assertEquals(1, runs.get());
        assertTrue(thrown.isConcurrencyFailure());
        assertTrue(Arrays.stream(thrown.getSuppressed()).anyMatch(IllegalStateException.class::isInstance),
                Arrays.toString(thrown.getSuppressed()));
    }

    // The recorded concurrency failure: a swallowed one leaves the transaction rollback-only, so
    // no second statement can record another

    private TransactionCallback<Integer> swallowingAFailureThenThrowingADifferentOne() {
        return tx -> {
            runs.incrementAndGet();
            swallow(() -> tx.update(FAILING));
            throw new IllegalStateException("different");
        };
    }

    private static void swallow(Runnable statement) {
        try {
            statement.run();
        } catch (QueryException expected) {
            // the callback hides the failure on purpose
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Mode.class)
    void thePolicyGetsTheRecordedConcurrencyFailureAndTheCallbacksOwnFailureStaysPrimary(Mode mode) {
        driver.failsTimes(FAILING, failure(DEADLOCK_STATE, DriverFailureKind.CONCURRENCY), 1);
        RecordingPolicy policy = new RecordingPolicy(attempt -> false);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> mode.run(connection(policy), swallowingAFailureThenThrowingADifferentOne(), 3));

        assertEquals("different", thrown.getMessage());
        assertEquals(1, runs.get());
        assertEquals(1, policy.asked.size());
        assertEquals(DEADLOCK_STATE, stateOf(policy.asked.get(0)));
    }
}
