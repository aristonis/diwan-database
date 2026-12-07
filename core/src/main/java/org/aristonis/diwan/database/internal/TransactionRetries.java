package org.aristonis.diwan.database.internal;

import java.util.function.Supplier;
import org.aristonis.diwan.database.RetryAttempt;
import org.aristonis.diwan.database.RetryKind;
import org.aristonis.diwan.database.RetryPolicy;
import org.aristonis.diwan.database.exception.DriverException;

/**
 * Runs a transaction callback again after a concurrency failure, for the root connection and for a
 * held session alike.
 *
 * <p>The guards are Diwan's and are checked first; the {@link RetryPolicy} is asked last and can only
 * decline a retry the guards allow.
 */
final class TransactionRetries {

    private static final String MISSING_CAUSE = "concurrency failure without a driver cause";

    /** One run of the callback on a freshly begun transaction. */
    @FunctionalInterface
    interface Attempt<T> {

        /**
         * Runs one attempt.
         *
         * @param state the transaction the attempt runs on
         * @return the callback's result
         */
        T run(TransactionState state);
    }

    private TransactionRetries() {
    }

    /**
     * Runs the body on a new transaction until it succeeds, fails without a retry, or the attempts run out.
     *
     * @param <T> the result type
     * @param attempts the cap on runs, at least one
     * @param policy the policy asked last
     * @param begin opens a transaction; its failures are never retried here
     * @param body runs one attempt on the opened transaction
     * @return the result of the first successful attempt
     */
    static <T> T run(int attempts, RetryPolicy policy, Supplier<TransactionState> begin, Attempt<T> body) {
        for (int attempt = 1; ; attempt++) {
            TransactionState state = begin.get();
            try {
                return body.run(state);
            } catch (RuntimeException | Error failure) {
                if (!shouldRetry(state, attempt, attempts, policy, failure)) {
                    throw failure;
                }
            }
        }
    }

    // A retry runs the whole callback again, on a fresh session. Only a concurrency failure
    // raised on the attempt's own session before the commit was sent is retried: a failed commit
    // may have landed, and a concurrency failure from elsewhere says nothing about this transaction.
    private static boolean shouldRetry(TransactionState state, int attempt, int attempts, RetryPolicy policy,
            Throwable failure) {
        if (state.isExternal() || state.isCommitAttempted() || !state.hasOwnConcurrencyFailure()
                || attempt >= attempts) {
            return false;
        }
        Throwable recorded = state.concurrencyFailure();
        DriverException concurrency = Sessions.findDriverFailure(recorded, DriverException::isConcurrencyFailure);
        if (concurrency == null) {
            // A commit refused with state 40001 is recorded by its state, with or without the kind.
            concurrency = Sessions.findDriverFailure(recorded, driverFailure -> true);
        }
        if (concurrency == null) {
            IllegalStateException broken = new IllegalStateException(MISSING_CAUSE);
            broken.addSuppressed(failure);
            throw broken;
        }
        return Retries.ask(policy, new RetryAttempt(RetryKind.CONCURRENCY, concurrency, attempt, attempts), failure);
    }
}
