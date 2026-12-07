package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** A retried transaction rebinds the calling thread to each attempt's own session and releases it in between. */
class ThreadBoundRetryTest {

    private static final String FAILING = "update t set a = 1";

    private final FakeDriver driver = new FakeDriver();
    private final List<String> ran = new ArrayList<>();

    private Connection connection() {
        return Connection.builder().name("main").driver(driver).build();
    }

    /** Number of the session (1-based, in opening order) that executed the first call containing the text. */
    private int sessionOf(String text) {
        int opened = 0;
        for (String call : driver.calls()) {
            if (call.equals("open")) {
                opened++;
            } else if (call.contains(text)) {
                return opened;
            }
        }
        throw new AssertionError("no call contains '" + text + "': " + driver.calls());
    }

    @Test
    void aRootWriteInEachAttemptLandsOnThatAttemptsSession() {
        driver.failsWithConcurrency(FAILING, 2);
        Connection db = connection();
        AtomicInteger attempt = new AtomicInteger();

        db.transaction(tx -> {
            int number = attempt.incrementAndGet();
            db.update("update t set root = " + number);
            return tx.update(FAILING);
        }, 3);

        assertEquals(3, attempt.get());
        assertEquals(3, driver.sessionsOpened());
        assertEquals(1, sessionOf("update t set root = 1"));
        assertEquals(2, sessionOf("update t set root = 2"));
        assertEquals(3, sessionOf("update t set root = 3"));
    }

    @Test
    void theAttemptsOptionBehavesLikeTheAttemptsArgument() {
        driver.failsWithConcurrency(FAILING, 2);
        Connection db = connection();
        AtomicInteger attempt = new AtomicInteger();

        db.transaction(tx -> {
            int number = attempt.incrementAndGet();
            db.update("update t set root = " + number);
            return tx.update(FAILING);
        }, TransactionOptions.attempts(3));

        assertEquals(3, driver.sessionsOpened());
        assertEquals(3, sessionOf("update t set root = 3"));
    }

    @Test
    void eachFailedAttemptEndsItsSessionBeforeTheNextOneOpens() {
        driver.failsWithConcurrency(FAILING, 2);
        Connection db = connection();

        db.transaction(tx -> {
            db.update("select 1");
            return tx.update(FAILING);
        }, 3);

        List<String> calls = driver.calls();
        int secondOpen = calls.indexOf("open") + 1 + calls.subList(calls.indexOf("open") + 1, calls.size()).indexOf("open");
        assertTrue(calls.subList(0, secondOpen).contains("rollback"), calls.toString());
        assertEquals(0, db.transactionLevel());
    }

    @Test
    void afterCommitAndAfterRollbackCallbacksRunOnceEachInOrderAfterAllAttempts() {
        driver.failsWithConcurrency(FAILING, 2);
        Connection db = connection();
        AtomicInteger attempt = new AtomicInteger();

        db.transaction(tx -> {
            int number = attempt.incrementAndGet();
            db.afterCommit(() -> ran.add("commit-" + number));
            db.afterRollback(() -> ran.add("rollback-" + number));
            ran.add("attempt-" + number);
            return tx.update(FAILING);
        }, 3);

        assertEquals(Arrays.asList("attempt-1", "attempt-2", "attempt-3",
                "rollback-1", "rollback-2", "commit-3"), ran);
    }

    @Test
    void callbacksRunAfterTheThreadLeftAndMayCallTheRootOnTheirOwnSession() {
        driver.failsWithConcurrency(FAILING, 2);
        Connection db = connection();
        AtomicInteger levelInCallback = new AtomicInteger(-1);

        db.transaction(tx -> {
            tx.afterRollback(() -> db.update("update t set after = 'rollback'"));
            tx.afterCommit(() -> {
                levelInCallback.set(db.transactionLevel());
                db.update("update t set after = 'commit'");
            });
            return tx.update(FAILING);
        }, 3);

        assertEquals(0, levelInCallback.get());
        assertTrue(sessionOf("update t set after = 'rollback'") > 3, driver.calls().toString());
        assertTrue(sessionOf("update t set after = 'commit'") > 3, driver.calls().toString());
        assertEquals(0, db.transactionLevel());
    }
}
