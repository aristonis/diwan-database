package org.aristonis.diwan.database;

import static org.aristonis.diwan.database.FakeDriver.failure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.event.ConnectionListener;
import org.aristonis.diwan.database.event.TransactionEvent;
import org.junit.jupiter.api.Test;

/** An outermost BEGIN that hits a lost connection runs once more on a new session; nothing else is retried. */
class LostConnectionBeginTest {

    private static final String WRITE = "insert into t values (1)";

    private final FakeDriver driver = new FakeDriver();
    private final RecordingListener listener = new RecordingListener();

    private static DriverException lost() {
        return failure("08006", DriverFailureKind.CONNECTION_LOST);
    }

    private Connection connection() {
        return Connection.builder().name("main").driver(driver).listener(listener).build();
    }

    private int count(String entry) {
        return Collections.frequency(driver.calls(), entry);
    }

    @Test
    void aLostBeginInTheCallbackFormRunsOnANewSessionAndTheCallbackRunsOnce() {
        driver.failsToBeginOnce(lost());
        AtomicInteger runs = new AtomicInteger();

        connection().transaction(tx -> {
            runs.incrementAndGet();
            return tx.insert(WRITE);
        });

        assertEquals(1, runs.get());
        assertEquals(2, driver.sessionsOpened());
        assertEquals(2, count("begin"));
        assertEquals(1, count("discard"));
        assertEquals(1, count("commit"));
        assertEquals(Arrays.asList("beginning:1", "committing:1", "committed:1"), listener.phases());
    }

    @Test
    void theFirstSessionIsDiscardedBeforeTheSecondOpens() {
        driver.failsToBeginOnce(lost());

        connection().transaction(tx -> tx.insert(WRITE));

        List<String> calls = driver.calls();
        int firstDiscard = calls.indexOf("discard");
        int secondOpen = calls.lastIndexOf("open");
        assertTrue(firstDiscard >= 0 && calls.indexOf("open") < secondOpen && firstDiscard < secondOpen,
                calls.toString());
    }

    @Test
    void aLostBeginDoesNotUseUpAnAttemptOfTheCallbackRetry() {
        driver.failsToBeginOnce(lost()).failsWithConcurrency("update t set a = 1", 1);
        AtomicInteger runs = new AtomicInteger();

        connection().transaction(tx -> {
            runs.incrementAndGet();
            return tx.update("update t set a = 1");
        }, 2);

        assertEquals(2, runs.get());
        assertEquals(1, count("discard"));
        assertEquals(1, count("commit"));
    }

    @Test
    void aLostBeginOnAScopeStillOpensTheScopeAndCommits() {
        driver.failsToBeginOnce(lost());

        try (TransactionScope tx = connection().beginTransaction()) {
            tx.insert(WRITE);
            tx.commit();
        }

        assertEquals(2, driver.sessionsOpened());
        assertEquals(1, count("discard"));
        assertEquals(1, count("commit"));
        assertEquals(Arrays.asList("beginning:1", "committing:1", "committed:1"), listener.phases());
    }

    @Test
    void aLostBeginOnAJoinedScopeStillOpensTheScope() {
        driver.failsToBeginOnce(lost());
        Connection db = connection();

        TransactionScope tx = db.beginJoinedTransaction();
        try {
            tx.insert(WRITE);
            tx.commit();
        } finally {
            tx.close();
        }

        assertEquals(2, driver.sessionsOpened());
        assertEquals(1, count("discard"));
        assertEquals(1, count("commit"));
    }

    @Test
    void aSecondLostBeginThrowsAndTheCallbackNeverRuns() {
        driver.failsToBeginTimes(lost(), 2);
        AtomicInteger runs = new AtomicInteger();

        assertThrows(QueryException.class, () -> connection().transaction(tx -> {
            runs.incrementAndGet();
            return tx.insert(WRITE);
        }));

        assertEquals(0, runs.get());
        assertEquals(2, count("discard"));
        assertEquals(2, driver.sessionsOpened());
    }

    @Test
    void aLostSavepointInsideAnExternalTransactionIsNotRetried() {
        driver.insideExternalTransaction().failsToSavepoint("diwan_1", lost());
        AtomicInteger runs = new AtomicInteger();

        assertThrows(QueryException.class, () -> connection().transaction(tx -> {
            runs.incrementAndGet();
            return tx.insert(WRITE);
        }));

        assertEquals(0, runs.get());
        assertEquals(1, driver.sessionsOpened());
        assertEquals(0, count("begin"));
    }

    @Test
    void aLostSavepointOfANestedTransactionIsNotRetried() {
        driver.failsToSavepoint("diwan_2", lost());
        AtomicInteger inner = new AtomicInteger();

        assertThrows(QueryException.class, () -> connection().transaction(tx -> tx.transaction(nested -> {
            inner.incrementAndGet();
            return nested.insert(WRITE);
        })));

        assertEquals(0, inner.get());
        assertEquals(1, driver.sessionsOpened());
        assertEquals(1, count("begin"));
    }

    @Test
    void aBeginningListenerThatThrowsIsNotRetried() {
        IllegalStateException veto = new IllegalStateException("not now");
        Connection db = Connection.builder().name("main").driver(driver).listener(new ConnectionListener() {
            @Override
            public void transactionBeginning(TransactionEvent event) {
                throw veto;
            }
        }).build();

        assertThrows(IllegalStateException.class, () -> db.transaction(tx -> tx.insert(WRITE)));

        assertEquals(1, count("open"));
        assertEquals(0, count("discard"));
    }

    @Test
    void aFailureToOpenTheSessionIsNotRetried() {
        driver.failsToOpen(failure("08001", DriverFailureKind.CONNECTION_LOST));
        AtomicInteger runs = new AtomicInteger();

        assertThrows(RuntimeException.class, () -> connection().transaction(tx -> {
            runs.incrementAndGet();
            return tx.insert(WRITE);
        }));

        assertEquals(0, runs.get());
        assertEquals(1, count("open"));
        assertEquals(0, count("begin"));
    }

    @Test
    void aSuccessfulBeginOpensOneSessionAndDiscardsNothing() {
        connection().transaction(tx -> tx.insert(WRITE));

        assertEquals(1, driver.sessionsOpened());
        assertEquals(1, count("begin"));
        assertFalse(driver.calls().contains("discard"), driver.calls().toString());
    }
}
