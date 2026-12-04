package org.aristonis.diwan.database;

import static org.aristonis.diwan.database.FakeDriver.failure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.junit.jupiter.api.Test;

/** The isolation and read-only guard of a transaction: its order, its restore on every exit and its retries. */
class TransactionSettingsTest {

    private static final String INSERT = "insert into t values (1)";
    private static final String INSERT_CALL = "execute insert into t values (1) []";
    private static final TransactionOptions READ_ONLY_SERIALIZABLE =
            TransactionOptions.isolation(TransactionIsolation.SERIALIZABLE).withReadOnly();

    private final FakeDriver driver = new FakeDriver().supportsTransactionSettings().supportsLockWait();

    private Connection connection() {
        return Connection.builder().name("main").driver(driver).build();
    }

    private long count(String call) {
        return driver.calls().stream().filter(call::equals).count();
    }

    @Test
    void theSettingsAreAppliedAfterBeginAndRestoredAfterCommit() {
        String result = connection().transaction(tx -> {
            tx.insert(INSERT);
            return "ok";
        }, READ_ONLY_SERIALIZABLE);

        assertEquals("ok", result);
        assertEquals(Arrays.asList("open", "settings SERIALIZABLE ro", "begin", "isolation SERIALIZABLE",
                "read-only on", INSERT_CALL, "commit", "read-only off", "close"), driver.calls());
    }

    @Test
    void aFailedApplyAfterBeginRollsBackEndsTheSessionAndRethrowsTheFailure() {
        DriverException refused = failure("25006");
        driver.failsSettingsStep(FakeDriver.SettingsStep.AFTER_BEGIN, refused, 1);

        QueryException thrown = assertThrows(QueryException.class,
                () -> connection().transaction(tx -> tx.insert(INSERT), TransactionOptions.readOnly()));

        assertSame(refused, thrown.getCause());
        assertEquals(Arrays.asList("open", "settings none ro", "begin", "rollback", "close"), driver.calls());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void aFailedStepBeforeBeginAppliesNothingAndRestoresNothing() {
        DriverException refused = failure("25006");
        driver.failsSettingsStep(FakeDriver.SettingsStep.BEFORE_BEGIN, refused, 1);

        QueryException thrown = assertThrows(QueryException.class,
                () -> connection().transaction(tx -> tx.insert(INSERT), TransactionOptions.readOnly()));

        assertSame(refused, thrown.getCause());
        assertFalse(driver.calls().contains("begin"), driver.calls().toString());
        assertFalse(driver.calls().contains("read-only on"), driver.calls().toString());
        assertFalse(driver.calls().contains("read-only off"), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void aFailedRestoreAfterSuccessIsThrownAndTheSessionIsDropped() {
        DriverException restoreFailure = failure("HY000");
        driver.failsSettingsStep(FakeDriver.SettingsStep.RESTORE, restoreFailure, 1);

        DriverException thrown = assertThrows(DriverException.class,
                () -> connection().transaction(tx -> tx.insert(INSERT), TransactionOptions.readOnly()));

        assertSame(restoreFailure, thrown);
        assertTrue(driver.calls().contains("commit"), driver.calls().toString());
        assertTrue(driver.calls().contains("discard"), driver.calls().toString());
        assertFalse(driver.calls().contains("close"), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void aFailedRestoreAfterACallbackFailureIsSuppressedOnIt() {
        DriverException restoreFailure = failure("HY000");
        driver.failsSettingsStep(FakeDriver.SettingsStep.RESTORE, restoreFailure, 1);
        IllegalArgumentException boom = new IllegalArgumentException("boom");

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> connection().transaction(tx -> {
                    throw boom;
                }, TransactionOptions.readOnly()));

        assertSame(boom, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(restoreFailure, thrown.getSuppressed()[0]);
        assertTrue(driver.calls().contains("rollback"), driver.calls().toString());
        assertTrue(driver.calls().contains("discard"), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void everyRetryAppliesAndRestoresTheSettingsAgain() {
        driver.failsWithConcurrency(INSERT, 2);
        AtomicInteger runs = new AtomicInteger();

        connection().transaction(tx -> {
            runs.incrementAndGet();
            return tx.insert(INSERT);
        }, READ_ONLY_SERIALIZABLE.withAttempts(3));

        assertEquals(3, runs.get());
        assertEquals(3, count("settings SERIALIZABLE ro"));
        assertEquals(3, count("isolation SERIALIZABLE"));
        assertEquals(3, count("read-only on"));
        assertEquals(3, count("read-only off"));
        assertEquals(0, driver.openSessions());
    }

    @Test
    void theSettingsComeBeforeTheLockWaitAndAreRestoredInReverse() {
        connection().transaction(tx -> tx.insert(INSERT),
                READ_ONLY_SERIALIZABLE.withLockWait(Duration.ofMillis(250)));

        assertEquals(Arrays.asList("open", "settings SERIALIZABLE ro", "lockWait 250", "begin",
                "isolation SERIALIZABLE", "read-only on", "lock-timeout 250", INSERT_CALL, "commit",
                "read-only off", "close"), driver.calls());
    }

    @Test
    void optionsWithAttemptsOnlyProduceTheCallsOfAPlainTransaction() {
        connection().transaction(tx -> tx.insert(INSERT), TransactionOptions.attempts(3));

        assertEquals(Arrays.asList("open", "begin", INSERT_CALL, "commit", "close"), driver.calls());
    }

    @Test
    void noOptionsProduceTheCallsOfAPlainTransaction() {
        connection().transaction(tx -> tx.insert(INSERT), TransactionOptions.none());

        assertEquals(Arrays.asList("open", "begin", INSERT_CALL, "commit", "close"), driver.calls());
    }

    @Test
    void aPlainBeginTransactionRecordsNoSettingsCall() {
        try (TransactionScope scope = connection().beginTransaction()) {
            scope.insert(INSERT);
            scope.commit();
        }

        assertTrue(driver.calls().stream().noneMatch(call -> call.startsWith("settings")),
                driver.calls().toString());
        assertEquals(Arrays.asList("open", "begin", INSERT_CALL, "commit", "close"), driver.calls());
    }
}
