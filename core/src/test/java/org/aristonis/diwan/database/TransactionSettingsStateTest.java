package org.aristonis.diwan.database;

import static org.aristonis.diwan.database.FakeDriver.failure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.junit.jupiter.api.Test;

/** A settings guard takes back only what it applied, so a begin that never applied anything restores nothing. */
class TransactionSettingsStateTest {

    private static final String WRITE = "insert into t values (1)";
    private static final String UPDATE = "update t set a = 1";
    private static final String READ_ONLY_ON = "read-only on";
    private static final String READ_ONLY_OFF = "read-only off";

    private final FakeDriver driver = new FakeDriver().supportsTransactionSettings();
    private final Connection db = Connection.builder().name("main").driver(driver).build();

    private static DriverException lost() {
        return failure("08006", DriverFailureKind.CONNECTION_LOST);
    }

    private int count(String entry) {
        return Collections.frequency(driver.calls(), entry);
    }

    @Test
    void aLostBeginGivesTheFreshSessionTheSettingsAndTheDeadSessionRecordsNoReadOnlyOff() {
        driver.failsToBeginOnce(lost());
        AtomicInteger runs = new AtomicInteger();

        db.transaction(tx -> {
            runs.incrementAndGet();
            return tx.insert(WRITE);
        }, TransactionOptions.readOnly());

        List<String> calls = driver.calls();
        assertEquals(1, runs.get());
        assertEquals(2, driver.sessionsOpened());
        assertEquals(2, count("settings none ro"));
        assertEquals(1, count(READ_ONLY_ON));
        assertEquals(1, count(READ_ONLY_OFF));
        assertTrue(calls.indexOf(READ_ONLY_ON) < calls.indexOf(READ_ONLY_OFF), calls.toString());
        assertTrue(calls.indexOf("discard") < calls.indexOf(READ_ONLY_ON), calls.toString());
    }

    @Test
    void aBeginFailureThatIsNotALossIsRethrownEvenWhenAnUnappliedRestoreWouldLookLost() {
        DriverException beginFailure = failure("42000");
        driver.failsToBeginOnce(beginFailure)
                .failsSettingsStep(FakeDriver.SettingsStep.RESTORE, lost(), 1);
        AtomicInteger runs = new AtomicInteger();

        QueryException thrown = assertThrows(QueryException.class, () -> db.transaction(tx -> {
            runs.incrementAndGet();
            return tx.insert(WRITE);
        }, TransactionOptions.readOnly()));

        assertSame(beginFailure, thrown.getCause());
        assertEquals(0, runs.get());
        assertEquals(1, driver.sessionsOpened());
        assertEquals(1, count("begin"));
        assertFalse(driver.calls().contains(READ_ONLY_OFF), driver.calls().toString());
    }

    @Test
    void aFailingReadOnlyOffIsThrownAndTheSessionIsDiscardedNotReturned() {
        // The extra best-effort OFF on discard belongs to the JDBC session and is tested there.
        DriverException offFailure = failure("57000");
        driver.failsSettingsStep(FakeDriver.SettingsStep.RESTORE, offFailure, 1);

        assertThrows(RuntimeException.class,
                () -> db.transaction(tx -> tx.insert(WRITE), TransactionOptions.readOnly()));

        assertEquals(1, count(READ_ONLY_ON));
        assertEquals(1, count(READ_ONLY_OFF), driver.calls().toString());
        assertEquals(1, count("discard"));
        assertEquals(0, count("close"));
    }

    @Test
    void aFailedOffInAHeldSessionAttemptStillRetriesOnTheSameSessionAndTheSecondAttemptCommits() {
        driver.failsWithConcurrency(UPDATE, 1)
                .failsSettingsStep(FakeDriver.SettingsStep.RESTORE, failure("57000"), 1);
        AtomicInteger runs = new AtomicInteger();

        Integer result = db.session(session -> session.transaction(tx -> {
            runs.incrementAndGet();
            return tx.update(UPDATE);
        }, TransactionOptions.readOnly().withAttempts(2)));

        assertEquals(2, runs.get());
        assertEquals(1, driver.sessionsOpened());
        assertEquals(2, count("begin"));
        assertEquals(2, count(READ_ONLY_ON));
        assertEquals(2, count(READ_ONLY_OFF));
        assertEquals(1, count("commit"));
        assertEquals(1, count("rollback"));
        assertFalse(driver.calls().contains("discard"), driver.calls().toString());
        assertEquals(Integer.valueOf(0), result);
    }
}
