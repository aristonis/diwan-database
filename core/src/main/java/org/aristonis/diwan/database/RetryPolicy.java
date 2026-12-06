package org.aristonis.diwan.database;

/**
 * Decides whether Diwan runs a failed call again, set with
 * {@link ConnectionBuilder#retryPolicy(RetryPolicy)}.
 *
 * <p>The policy answers one question, "run it again?". Whether a failure is a lost connection or a
 * concurrency failure stays Diwan's call, because a lost connection also discards the session.
 * It is asked only after Diwan classified the failure and every guard passed, and it is asked last.
 * The guards cannot be overridden: only a {@code SELECT} is run again after a lost connection, and
 * only once; work inside a transaction the caller owns is never run again here; a failure after
 * the commit was sent, other than a serialization failure ({@code 40001}) the server reports at
 * commit, or a lost connection in state {@code 08007}, is never run again; and the attempt cap of
 * the call is never exceeded.
 *
 * @implSpec An implementation must be safe to call from any thread that uses the connection. It
 *     must not use the connection, and it should be fast: for a pooled call it runs after the
 *     session is given back, inside {@code session(...)} the session is still held, and in strict
 *     mode the calling thread is still inside the transaction. If it throws, the call is not run
 *     again, the original failure stays the primary one, and the thrown error is added to it as a
 *     suppressed exception.
 */
@FunctionalInterface
public interface RetryPolicy {

    /**
     * The default policy: run again, except a lost connection whose SQL state is {@code 08004} or
     * {@code 08P01}.
     */
    RetryPolicy DEFAULT = new DefaultRetryPolicy();

    /** A policy that never runs a failed call again. */
    RetryPolicy NEVER = attempt -> false;

    /**
     * Decides whether the failed call is run again.
     *
     * @param attempt the failed run, never {@code null}
     * @return {@code true} to run the call again, {@code false} to fail with the original failure
     */
    boolean shouldRetry(RetryAttempt attempt);
}
