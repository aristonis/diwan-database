package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.junit.jupiter.api.Test;

class RetryPolicyTest {

    private static RetryAttempt attempt(RetryKind kind, String sqlState) {
        DriverException failure = new DriverException("driver failure", sqlState, 0, null,
                EnumSet.noneOf(DriverFailureKind.class));
        return new RetryAttempt(kind, failure, 1, 3);
    }

    @Test
    void defaultSkipsALostConnectionWithStateProtocolViolation() {
        assertFalse(RetryPolicy.DEFAULT.shouldRetry(attempt(RetryKind.LOST_CONNECTION, "08P01")));
    }

    @Test
    void defaultSkipsALostConnectionWithStateRejectedConnection() {
        assertFalse(RetryPolicy.DEFAULT.shouldRetry(attempt(RetryKind.LOST_CONNECTION, "08004")));
    }

    @Test
    void defaultRetriesALostConnectionWithStateConnectionFailure() {
        assertTrue(RetryPolicy.DEFAULT.shouldRetry(attempt(RetryKind.LOST_CONNECTION, "08006")));
    }

    @Test
    void defaultRetriesALostConnectionWithStateAdminShutdown() {
        assertTrue(RetryPolicy.DEFAULT.shouldRetry(attempt(RetryKind.LOST_CONNECTION, "57P01")));
    }

    @Test
    void defaultRetriesALostConnectionWithoutAState() {
        assertTrue(RetryPolicy.DEFAULT.shouldRetry(attempt(RetryKind.LOST_CONNECTION, null)));
    }

    @Test
    void defaultRetriesConcurrencyFailuresWhateverTheState() {
        assertTrue(RetryPolicy.DEFAULT.shouldRetry(attempt(RetryKind.CONCURRENCY, "40001")));
        assertTrue(RetryPolicy.DEFAULT.shouldRetry(attempt(RetryKind.CONCURRENCY, "40P01")));
        assertTrue(RetryPolicy.DEFAULT.shouldRetry(attempt(RetryKind.CONCURRENCY, "55P03")));
    }

    @Test
    void defaultSkipListAppliesOnlyToLostConnections() {
        assertTrue(RetryPolicy.DEFAULT.shouldRetry(attempt(RetryKind.CONCURRENCY, "08P01")));
        assertTrue(RetryPolicy.DEFAULT.shouldRetry(attempt(RetryKind.CONCURRENCY, "08004")));
    }

    @Test
    void neverRefusesEveryAttempt() {
        assertFalse(RetryPolicy.NEVER.shouldRetry(attempt(RetryKind.LOST_CONNECTION, "08006")));
        assertFalse(RetryPolicy.NEVER.shouldRetry(attempt(RetryKind.LOST_CONNECTION, null)));
        assertFalse(RetryPolicy.NEVER.shouldRetry(attempt(RetryKind.CONCURRENCY, "40001")));
    }
}
