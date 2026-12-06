package org.aristonis.diwan.database.internal;

import org.aristonis.diwan.database.RetryAttempt;
import org.aristonis.diwan.database.RetryKind;
import org.aristonis.diwan.database.RetryPolicy;
import org.aristonis.diwan.database.exception.DriverException;

/** Asks the connection's {@link RetryPolicy} whether a failed call runs again. */
final class Retries {

    // A lost connection is run again once: the failed run is the first of two.
    private static final int LOST_ATTEMPT = 1;
    private static final int LOST_MAX_ATTEMPTS = 2;

    private Retries() {
    }

    static boolean askLost(RetryPolicy policy, DriverException lost, Throwable primary) {
        return ask(policy, new RetryAttempt(RetryKind.LOST_CONNECTION, lost, LOST_ATTEMPT, LOST_MAX_ATTEMPTS),
                primary);
    }

    // A policy that throws means no retry: the original failure stays primary and the policy's
    // throwable rides along as suppressed. Throwable is caught because a policy can sneaky-throw a
    // checked exception.
    static boolean ask(RetryPolicy policy, RetryAttempt attempt, Throwable primary) {
        try {
            return policy.shouldRetry(attempt);
        } catch (Throwable thrown) {
            Sessions.suppress(primary, thrown);
            return false;
        }
    }
}
