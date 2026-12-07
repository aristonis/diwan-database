package org.aristonis.diwan.database;

import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

/**
 * The policy behind {@link RetryPolicy#DEFAULT}: run again, except a lost connection that the
 * server refused to open or that broke the wire protocol.
 */
final class DefaultRetryPolicy implements RetryPolicy {

    // 08004: the server rejected the connection; 08P01: protocol violation. A new run usually fails the same way.
    private static final Set<String> NOT_RETRIED_LOST_STATES =
            Collections.unmodifiableSet(new TreeSet<String>(Arrays.asList("08004", "08P01")));

    @Override
    public boolean shouldRetry(RetryAttempt attempt) {
        if (attempt.kind() != RetryKind.LOST_CONNECTION) {
            return true;
        }
        return !attempt.failure().sqlState().map(NOT_RETRIED_LOST_STATES::contains).orElse(false);
    }
}
