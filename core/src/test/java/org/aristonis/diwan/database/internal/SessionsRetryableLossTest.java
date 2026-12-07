package org.aristonis.diwan.database.internal;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.EnumSet;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class SessionsRetryableLossTest {

    private static DriverException failure(String sqlState, DriverFailureKind... kinds) {
        EnumSet<DriverFailureKind> set = EnumSet.noneOf(DriverFailureKind.class);
        Collections.addAll(set, kinds);
        return new DriverException("driver failure " + sqlState, sqlState, 0, null, set);
    }

    @Test
    void aConnectionLostKindIsRetryable() {
        assertTrue(Sessions.isRetryableLoss(failure("08006", DriverFailureKind.CONNECTION_LOST)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"08006", "08003", "57P01", "57P02", "57P03", "57P05"})
    void aLostConnectionSqlStateWithoutKindIsRetryable(String state) {
        assertTrue(Sessions.isRetryableLoss(failure(state)));
    }

    @Test
    void anUnknownCommitOutcomeOnALostFailureIsNotRetryable() {
        assertFalse(Sessions.isRetryableLoss(failure("08006",
                DriverFailureKind.CONNECTION_LOST, DriverFailureKind.COMMIT_OUTCOME_UNKNOWN)));
    }

    @Test
    void sqlState08007IsNotRetryableWithOrWithoutTheLostKind() {
        assertFalse(Sessions.isRetryableLoss(failure("08007", DriverFailureKind.CONNECTION_LOST)));
        assertFalse(Sessions.isRetryableLoss(failure("08007")));
    }

    @Test
    void aLostFailureAsTheCauseOfAWrapperIsRetryable() {
        RuntimeException wrapper = new RuntimeException("wrapped", failure("08006", DriverFailureKind.CONNECTION_LOST));
        assertTrue(Sessions.isRetryableLoss(wrapper));
    }

    @Test
    void aLostFailureSuppressedByAnotherFailureIsRetryable() {
        DriverException outer = failure("23505");
        outer.addSuppressed(failure("08006", DriverFailureKind.CONNECTION_LOST));
        assertTrue(Sessions.isRetryableLoss(outer));
    }

    @Test
    void failuresThatAreNotConnectionLossAreNotRetryable() {
        assertFalse(Sessions.isRetryableLoss(failure("23505")));
        assertFalse(Sessions.isRetryableLoss(failure("40001")));
        assertFalse(Sessions.isRetryableLoss(new IllegalStateException("plain")));
    }

    @ParameterizedTest
    @CsvSource({"57014,CANCELLED", "55P03,CONCURRENCY"})
    void aCancelledStatementOrAnUnavailableLockIsNotRetryable(String state, DriverFailureKind kind) {
        assertFalse(Sessions.isRetryableLoss(failure(state)));
        assertFalse(Sessions.isRetryableLoss(failure(state, kind)));
    }

    @Test
    void failuresSuppressingEachOtherWithoutLossTerminateAsNotRetryable() {
        DriverException a = failure("23505");
        DriverException b = failure("40001");
        a.addSuppressed(b);
        b.addSuppressed(a);
        assertFalse(Sessions.isRetryableLoss(a));
    }

    @Test
    void aLostCauseWithASuppressed08007FailureIsNotRetryable() {
        RuntimeException wrapper = new RuntimeException("wrapped", failure("08006", DriverFailureKind.CONNECTION_LOST));
        wrapper.addSuppressed(failure("08007"));
        assertFalse(Sessions.isRetryableLoss(wrapper));
    }
}
