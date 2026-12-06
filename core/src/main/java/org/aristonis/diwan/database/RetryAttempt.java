package org.aristonis.diwan.database;

import org.aristonis.diwan.database.exception.DriverException;
import java.util.Objects;

/**
 * Describes one failed run that Diwan is about to run again, for a {@link RetryPolicy} to judge.
 *
 * <p>An instance is immutable and safe to share between threads.
 */
public final class RetryAttempt {

    private final RetryKind kind;
    private final DriverException failure;
    private final int attempt;
    private final int maxAttempts;

    /**
     * Creates the description of a failed run.
     *
     * @param kind the kind of failure Diwan classified, never {@code null}
     * @param failure the failure of the run, never {@code null}
     * @param attempt the run that just failed, counted from 1 for the first run, greater than 0
     * @param maxAttempts the most runs allowed for the call, at least {@code attempt}
     * @throws NullPointerException if {@code kind} or {@code failure} is {@code null}
     * @throws IllegalArgumentException if {@code attempt} is 0 or negative, or {@code maxAttempts}
     *     is less than {@code attempt}
     */
    public RetryAttempt(RetryKind kind, DriverException failure, int attempt, int maxAttempts) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.failure = Objects.requireNonNull(failure, "failure");
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be greater than 0");
        }
        if (maxAttempts < attempt) {
            throw new IllegalArgumentException("maxAttempts must not be less than attempt");
        }
        this.attempt = attempt;
        this.maxAttempts = maxAttempts;
    }

    /**
     * Returns the kind of failure Diwan classified.
     *
     * @return the kind, never {@code null}
     */
    public RetryKind kind() {
        return kind;
    }

    /**
     * Returns the failure of the run that just failed.
     *
     * @apiNote With {@link ConnectionBuilder#sanitizeDriverCause(boolean) sanitizeDriverCause} on,
     *     the failure carries the sanitized cause, as the cleanup-failure handler receives it.
     * @return the failure, never {@code null}
     */
    public DriverException failure() {
        return failure;
    }

    /**
     * Returns the number of the run that just failed.
     *
     * @return the run number, where 1 is the first run
     */
    public int attempt() {
        return attempt;
    }

    /**
     * Returns the most runs the call allows.
     *
     * @return the run cap, at least {@link #attempt()}
     */
    public int maxAttempts() {
        return maxAttempts;
    }

    /**
     * Returns a short description of the attempt, without the failure message.
     *
     * @return the description, never {@code null}
     */
    @Override
    public String toString() {
        return "RetryAttempt{kind=" + kind + ", attempt=" + attempt + "/" + maxAttempts
                + ", failure=" + failure.getClass().getSimpleName() + "}";
    }
}
