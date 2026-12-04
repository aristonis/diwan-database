package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Validation, rounding and chaining of {@link TransactionOptions}. */
class TransactionOptionsTest {

    @Test
    void noneHasNoLockWaitAndOneAttempt() {
        TransactionOptions options = TransactionOptions.none();

        assertFalse(options.lockWaitMillis().isPresent());
        assertEquals(1, options.attempts());
    }

    @Test
    void zeroNegativeAndTooLargeDurationsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> TransactionOptions.lockWait(Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> TransactionOptions.lockWait(Duration.ofMillis(-5)));
        assertThrows(IllegalArgumentException.class,
                () -> TransactionOptions.lockWait(Duration.ofMillis(Integer.MAX_VALUE + 1L)));
        assertThrows(IllegalArgumentException.class, () -> TransactionOptions.lockWait(Duration.ofDays(400_000_000L)));
    }

    @Test
    void aNullDurationIsRefused() {
        assertThrows(NullPointerException.class, () -> TransactionOptions.lockWait(null));
    }

    @Test
    void aSubMillisecondDurationRoundsUpToOneMillisecond() {
        assertEquals(1L, TransactionOptions.lockWait(Duration.ofNanos(500_000)).lockWaitMillis().getAsLong());
        assertEquals(1L, TransactionOptions.lockWait(Duration.ofNanos(1)).lockWaitMillis().getAsLong());
    }

    @Test
    void aFractionalMillisecondRoundsUp() {
        assertEquals(3L, TransactionOptions.lockWait(Duration.ofNanos(2_000_001)).lockWaitMillis().getAsLong());
        assertEquals(1500L, TransactionOptions.lockWait(Duration.ofMillis(1500)).lockWaitMillis().getAsLong());
    }

    @Test
    void theLargestAllowedDurationIsAccepted() {
        long millis = TransactionOptions.lockWait(Duration.ofMillis(Integer.MAX_VALUE)).lockWaitMillis().getAsLong();

        assertEquals(Integer.MAX_VALUE, millis);
    }

    @Test
    void attemptsBelowOneAreRefusedWithTheUsualMessage() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> TransactionOptions.attempts(0));

        assertEquals("attempts must be at least 1, was 0", failure.getMessage());
        assertThrows(IllegalArgumentException.class, () -> TransactionOptions.none().withAttempts(-3));
    }

    @Test
    void chainingKeepsBothSettingsAndLeavesTheOriginalUntouched() {
        TransactionOptions base = TransactionOptions.lockWait(Duration.ofSeconds(2));

        TransactionOptions chained = base.withAttempts(3);
        TransactionOptions reversed = TransactionOptions.attempts(4).withLockWait(Duration.ofMillis(10));

        assertEquals(2000L, chained.lockWaitMillis().getAsLong());
        assertEquals(3, chained.attempts());
        assertEquals(1, base.attempts());
        assertEquals(10L, reversed.lockWaitMillis().getAsLong());
        assertEquals(4, reversed.attempts());
    }

    @Test
    void equalSettingsMakeEqualOptions() {
        assertEquals(TransactionOptions.attempts(2), TransactionOptions.none().withAttempts(2));
        assertSame(TransactionOptions.none(), TransactionOptions.none());
    }

    @Test
    void isolationLevelsAreTheThreeMembersInOrder() {
        assertArrayEquals(new TransactionIsolation[] {
                TransactionIsolation.READ_COMMITTED,
                TransactionIsolation.REPEATABLE_READ,
                TransactionIsolation.SERIALIZABLE}, TransactionIsolation.values());
    }

    @Test
    void noneHasNoIsolationAndIsNotReadOnly() {
        TransactionOptions options = TransactionOptions.none();

        assertFalse(options.isolation().isPresent());
        assertFalse(options.isReadOnly());
    }

    @Test
    void isolationFactorySetsOnlyTheIsolation() {
        TransactionOptions options = TransactionOptions.isolation(TransactionIsolation.SERIALIZABLE);

        assertEquals(TransactionIsolation.SERIALIZABLE, options.isolation().get());
        assertFalse(options.isReadOnly());
        assertFalse(options.lockWaitMillis().isPresent());
        assertEquals(1, options.attempts());
    }

    @Test
    void readOnlyFactorySetsOnlyTheReadOnlyFlag() {
        TransactionOptions options = TransactionOptions.readOnly();

        assertTrue(options.isReadOnly());
        assertFalse(options.isolation().isPresent());
        assertFalse(options.lockWaitMillis().isPresent());
        assertEquals(1, options.attempts());
    }

    @Test
    void withIsolationSetsOnlyTheIsolation() {
        TransactionOptions options = TransactionOptions.none().withIsolation(TransactionIsolation.REPEATABLE_READ);

        assertEquals(TransactionIsolation.REPEATABLE_READ, options.isolation().get());
        assertFalse(options.isReadOnly());
        assertEquals(1, options.attempts());
    }

    @Test
    void withReadOnlySetsOnlyTheReadOnlyFlag() {
        TransactionOptions options = TransactionOptions.none().withReadOnly();

        assertTrue(options.isReadOnly());
        assertFalse(options.isolation().isPresent());
        assertEquals(1, options.attempts());
    }

    @Test
    void chainingIsolationReadOnlyAndAttemptsInAnyOrderGivesEqualOptions() {
        TransactionOptions first = TransactionOptions.isolation(TransactionIsolation.READ_COMMITTED)
                .withReadOnly().withAttempts(3);
        TransactionOptions second = TransactionOptions.attempts(3)
                .withReadOnly().withIsolation(TransactionIsolation.READ_COMMITTED);
        TransactionOptions third = TransactionOptions.readOnly()
                .withAttempts(3).withIsolation(TransactionIsolation.READ_COMMITTED);

        assertEquals(first, second);
        assertEquals(second, third);
        assertEquals(first.hashCode(), third.hashCode());
        assertEquals(TransactionIsolation.READ_COMMITTED, first.isolation().get());
        assertTrue(first.isReadOnly());
        assertEquals(3, first.attempts());
    }

    @Test
    void aNullIsolationIsRefused() {
        assertThrows(NullPointerException.class, () -> TransactionOptions.isolation(null));
        assertThrows(NullPointerException.class, () -> TransactionOptions.none().withIsolation(null));
    }

    @Test
    void askingForIsolationTwiceReplacesTheFirstLevel() {
        TransactionOptions options = TransactionOptions.isolation(TransactionIsolation.READ_COMMITTED)
                .withIsolation(TransactionIsolation.SERIALIZABLE);

        assertEquals(TransactionIsolation.SERIALIZABLE, options.isolation().get());
    }

    @Test
    void askingForReadOnlyTwiceKeepsItReadOnly() {
        TransactionOptions options = TransactionOptions.readOnly().withReadOnly();

        assertTrue(options.isReadOnly());
        assertEquals(TransactionOptions.readOnly(), options);
    }

    @Test
    void optionsDifferingOnlyInIsolationAreNotEqualAndPrintDifferently() {
        TransactionOptions committed = TransactionOptions.isolation(TransactionIsolation.READ_COMMITTED);
        TransactionOptions serializable = TransactionOptions.isolation(TransactionIsolation.SERIALIZABLE);

        assertNotEquals(committed, serializable);
        assertNotEquals(committed.hashCode(), serializable.hashCode());
        assertNotEquals(committed.toString(), serializable.toString());
        assertNotEquals(TransactionOptions.none(), committed);
    }

    @Test
    void optionsDifferingOnlyInReadOnlyAreNotEqualAndPrintDifferently() {
        TransactionOptions writable = TransactionOptions.none();
        TransactionOptions readOnly = TransactionOptions.none().withReadOnly();

        assertNotEquals(writable, readOnly);
        assertNotEquals(writable.hashCode(), readOnly.hashCode());
        assertNotEquals(writable.toString(), readOnly.toString());
    }

    @Test
    void toStringNamesIsolationAndReadOnly() {
        String text = TransactionOptions.isolation(TransactionIsolation.REPEATABLE_READ).withReadOnly().toString();

        assertTrue(text.contains("isolation"));
        assertTrue(text.contains("REPEATABLE_READ"));
        assertTrue(text.contains("readOnly"));
    }
}
