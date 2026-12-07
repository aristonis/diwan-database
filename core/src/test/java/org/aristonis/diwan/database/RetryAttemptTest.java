package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.EnumSet;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.junit.jupiter.api.Test;

class RetryAttemptTest {

    private static DriverException failure() {
        return new DriverException("driver failure", "08006", 0, null, EnumSet.noneOf(DriverFailureKind.class));
    }

    @Test
    void returnsWhatItWasGiven() {
        DriverException failure = failure();

        RetryAttempt attempt = new RetryAttempt(RetryKind.CONCURRENCY, failure, 2, 5);

        assertEquals(RetryKind.CONCURRENCY, attempt.kind());
        assertSame(failure, attempt.failure());
        assertEquals(2, attempt.attempt());
        assertEquals(5, attempt.maxAttempts());
    }

    @Test
    void printsTheKindAndAttemptButNotTheFailureMessage() {
        DriverException failure = new DriverException("password=secret", "08006", 0, null,
                EnumSet.noneOf(DriverFailureKind.class));

        String text = new RetryAttempt(RetryKind.LOST_CONNECTION, failure, 1, 2).toString();

        assertEquals("RetryAttempt{kind=LOST_CONNECTION, attempt=1/2, failure=DriverException}", text);
        assertFalse(text.contains("secret"));
    }

    @Test
    void acceptsTheLastAttempt() {
        RetryAttempt attempt = new RetryAttempt(RetryKind.LOST_CONNECTION, failure(), 3, 3);

        assertEquals(3, attempt.attempt());
        assertEquals(3, attempt.maxAttempts());
    }

    @Test
    void refusesANullKind() {
        DriverException failure = failure();

        assertThrows(NullPointerException.class, () -> new RetryAttempt(null, failure, 1, 2));
    }

    @Test
    void refusesANullFailure() {
        assertThrows(NullPointerException.class, () -> new RetryAttempt(RetryKind.LOST_CONNECTION, null, 1, 2));
    }

    @Test
    void refusesAnAttemptBelowOne() {
        DriverException failure = failure();

        assertThrows(IllegalArgumentException.class,
                () -> new RetryAttempt(RetryKind.LOST_CONNECTION, failure, 0, 2));
    }

    @Test
    void refusesAMaximumBelowTheAttempt() {
        DriverException failure = failure();

        assertThrows(IllegalArgumentException.class,
                () -> new RetryAttempt(RetryKind.CONCURRENCY, failure, 3, 2));
    }
}
