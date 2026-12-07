package org.aristonis.diwan.database;

import org.aristonis.diwan.database.exception.QueryException;
import static org.aristonis.diwan.database.FakeDriver.failure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import org.aristonis.diwan.database.event.ConnectionListener;
import org.aristonis.diwan.database.event.TransactionEvent;
import org.junit.jupiter.api.Test;

class ConnectionSessionTest {

    private final FakeDriver driver = new FakeDriver();
    private final Connection db = Connection.builder().name("main").driver(driver).build();

    @Test
    void everyCallInASessionUsesOneDriverSession() {
        String result = db.session(session -> {
            session.statement("pragma a");
            session.transaction(tx -> tx.statement("insert x"));
            session.statement("pragma b");
            return "done";
        });

        assertEquals("done", result);
        assertEquals(1, driver.sessionsOpened());
        assertEquals(Arrays.asList("open", "execute pragma a []", "begin", "execute insert x []", "commit",
                "execute pragma b []", "close"), driver.calls());
    }

    @Test
    void aFailedSessionDropsTheConnectionInsteadOfReturningIt() {
        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> db.session(session -> {
            session.statement("pragma off");
            throw new IllegalStateException("could not restore");
        }));

        assertEquals("could not restore", thrown.getMessage());
        assertEquals("discard", driver.calls().get(driver.calls().size() - 1));
        assertEquals(0, driver.openSessions());
    }

    @Test
    void aFailedTransactionInsideASessionRollsBackAndKeepsTheSession() {
        driver.failsOn("insert bad", failure("23000"));

        db.session(session -> {
            assertThrows(QueryException.class, () -> session.transaction(tx -> tx.statement("insert bad")));
            session.statement("pragma after");
            return null;
        });

        assertEquals(Arrays.asList("open", "begin", "execute insert bad []", "rollback", "execute pragma after []",
                "close"), driver.calls());
    }

    @Test
    void aSessionTransactionRetriesOnTheSameSession() {
        driver.failsWithConcurrency("update x", 1);

        db.session(session -> session.transaction(tx -> tx.update("update x"), 2));

        assertEquals(1, driver.sessionsOpened());
        assertTrue(driver.calls().contains("commit"));
    }

    @Test
    void aSessionConnectionCannotBeUsedAfterItsCallback() {
        AtomicReference<Connection> leaked = new AtomicReference<>();
        db.session(session -> {
            leaked.set(session);
            return null;
        });

        assertThrows(IllegalStateException.class, () -> leaked.get().statement("late"));
    }

    @Test
    void aSessionRefusesScopesAndReportsLevelZero() {
        db.session(session -> {
            assertEquals(0, session.transactionLevel());
            assertThrows(UnsupportedOperationException.class, session::beginTransaction);
            assertEquals(1, session.pretend(p -> p.statement("x")).size());
            return null;
        });
    }

    @Test
    void insideATransactionASessionIsThatTransaction() {
        db.transaction(tx -> {
            assertSame(tx, tx.session(session -> session));
            return null;
        });
    }

    @Test
    void aSessionTransactionRefusesBadAttempts() {
        db.session(session -> {
            assertThrows(IllegalArgumentException.class, () -> session.transaction(tx -> null, 0));
            return null;
        });
        assertThrows(NullPointerException.class, () -> db.session(null));
    }

    @Test
    void aSessionWithAForeignTransactionIsDiscardedNotClosedOnSuccess() {
        driver.reportsForeignTransaction();

        String result = db.session(session -> {
            session.statement("pragma a");
            return "done";
        });

        assertEquals("done", result);
        assertEquals("discard", driver.calls().get(driver.calls().size() - 1));
        assertFalse(driver.calls().contains("close"));
        assertEquals(0, driver.openSessions());
    }

    @Test
    void aSessionOpenedInsideAnExternalTransactionIsClosedEvenWithAnOpenTransaction() {
        driver.insideExternalTransaction().reportsForeignTransaction();

        db.session(session -> {
            session.statement("pragma a");
            return null;
        });

        assertEquals("close", driver.calls().get(driver.calls().size() - 1));
        assertFalse(driver.calls().contains("discard"));
    }

    @Test
    void aCaughtBeginningListenerFailureWithAFailedUndoDiscardsTheSessionOnSuccess() {
        driver.failsToRollback(failure("08006"));
        IllegalArgumentException refused = new IllegalArgumentException("refused");
        Connection refusing = Connection.builder().name("main").driver(driver).listener(new ConnectionListener() {
            @Override
            public void transactionBeginning(TransactionEvent event) {
                throw refused;
            }
        }).build();

        refusing.session(session -> {
            assertThrows(IllegalArgumentException.class, () -> session.transaction(tx -> tx.statement("insert x")));
            return null;
        });

        assertEquals("discard", driver.calls().get(driver.calls().size() - 1));
        assertFalse(driver.calls().contains("close"));
    }

    @Test
    void aCaughtBeginningListenerDriverFailureWithAFailedUndoDiscardsTheSessionOnSuccess() {
        driver.failsToRollback(failure("08006"));
        Connection refusing = Connection.builder().name("main").driver(driver).listener(new ConnectionListener() {
            @Override
            public void transactionBeginning(TransactionEvent event) {
                throw failure("08006");
            }
        }).build();

        refusing.session(session -> {
            assertThrows(QueryException.class, () -> session.transaction(tx -> tx.statement("insert x")));
            return null;
        });

        assertEquals("discard", driver.calls().get(driver.calls().size() - 1));
        assertFalse(driver.calls().contains("close"));
    }

    @Test
    void aCleanSessionIsClosedNotDiscarded() {
        db.session(session -> {
            session.statement("pragma a");
            return null;
        });

        assertEquals("close", driver.calls().get(driver.calls().size() - 1));
        assertFalse(driver.calls().contains("discard"));
    }
}
