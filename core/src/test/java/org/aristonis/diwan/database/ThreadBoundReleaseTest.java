package org.aristonis.diwan.database;

import static org.aristonis.diwan.database.FakeDriver.failure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.concurrent.atomic.AtomicReference;
import org.aristonis.diwan.database.event.ConnectionListener;
import org.aristonis.diwan.database.event.TransactionEvent;
import org.aristonis.diwan.database.exception.QueryException;
import org.junit.jupiter.api.Test;

/** The thread binding of a root transaction is released however the transaction ends or fails to start. */
class ThreadBoundReleaseTest {

    private static final String ROOT_SQL = "insert into audit values (1)";
    private static final long JOIN_MILLIS = 5000;

    private final FakeDriver driver = new FakeDriver();

    private Connection connection() {
        return Connection.builder().name("main").driver(driver).build();
    }

    /** A root call from this thread must open a session of its own: an ended transaction would refuse it. */
    private void assertRootCallRunsOnItsOwnSession(Connection db) {
        int before = driver.sessionsOpened();

        db.insert(ROOT_SQL);

        assertEquals(before + 1, driver.sessionsOpened());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void releasesTheThreadAfterACommit() {
        Connection db = connection();

        db.transaction(tx -> tx.insert("insert into t values (1)"));

        assertRootCallRunsOnItsOwnSession(db);
    }

    @Test
    void releasesTheThreadWhenTheCallbackThrowsARuntimeException() {
        Connection db = connection();

        assertThrows(IllegalStateException.class, () -> db.transaction(tx -> {
            throw new IllegalStateException("business rule");
        }));

        assertRootCallRunsOnItsOwnSession(db);
    }

    @Test
    void releasesTheThreadWhenTheCallbackThrowsAnError() {
        Connection db = connection();

        assertThrows(Error.class, () -> db.transaction(tx -> {
            throw new Error("fatal");
        }));

        assertRootCallRunsOnItsOwnSession(db);
    }

    @Test
    void releasesTheThreadWhenTheCommitFails() {
        driver.failsToCommit(failure("08003"));
        Connection db = connection();

        assertThrows(QueryException.class, () -> db.transaction(tx -> tx.insert("insert into t values (1)")));
        driver.failsToCommit(null);

        assertRootCallRunsOnItsOwnSession(db);
    }

    @Test
    void releasesTheThreadWhenTheRollbackFails() {
        driver.failsToRollback(failure("08006"));
        Connection db = connection();

        assertThrows(IllegalStateException.class, () -> db.transaction(tx -> {
            throw new IllegalStateException("undo");
        }));
        driver.failsToRollback(null);

        assertRootCallRunsOnItsOwnSession(db);
    }

    @Test
    void releasesTheThreadAfterAScopeIsRolledBackByClose() {
        Connection db = connection();

        TransactionScope tx = db.beginJoinedTransaction();
        tx.close();

        assertRootCallRunsOnItsOwnSession(db);
    }

    @Test
    void doesNotBindTheThreadWhenTheBeginFails() {
        driver.failsToBegin(failure("XX000"));
        Connection db = connection();

        assertThrows(QueryException.class, () -> db.transaction(tx -> tx.insert("insert into t values (1)")));
        driver.failsToBegin(null);

        assertEquals(0, db.transactionLevel());
        assertRootCallRunsOnItsOwnSession(db);
    }

    @Test
    void doesNotBindTheThreadWhenABeginningListenerThrows() {
        ConnectionListener failing = new ConnectionListener() {
            @Override
            public void transactionBeginning(TransactionEvent event) {
                throw new IllegalStateException("listener refuses");
            }
        };
        Connection db = Connection.builder().name("main").driver(driver).listener(failing).build();

        assertThrows(RuntimeException.class, () -> db.transaction(tx -> tx.insert("insert into t values (1)")));

        assertEquals(0, db.transactionLevel());
        assertEquals(0, driver.openSessions());
        assertRootCallRunsOnItsOwnSession(db);
    }

    @Test
    void aScopeClosedOnAnotherThreadFreesTheOpeningThread() throws Exception {
        Connection db = connection();
        TransactionScope tx = db.beginJoinedTransaction();
        AtomicReference<Throwable> closeFailure = new AtomicReference<>();
        Thread closer = new Thread(() -> {
            try {
                tx.close();
            } catch (Throwable e) {
                closeFailure.set(e);
            }
        });

        closer.start();
        closer.join(JOIN_MILLIS);

        assertFalse(closer.isAlive());
        assertEquals(null, closeFailure.get());
        assertEquals(0, db.transactionLevel());
        assertRootCallRunsOnItsOwnSession(db);
    }

    @Test
    void underStrictModeAScopeClosedOnAnotherThreadLeavesTheOpeningThreadUnrefused() throws Exception {
        Connection db = Connection.builder().name("main").driver(driver)
                .threadBoundTransactions(true).strictTransactions(true).build();
        TransactionScope tx = db.beginJoinedTransaction();
        Thread closer = new Thread(tx::close);

        closer.start();
        closer.join(JOIN_MILLIS);

        assertFalse(closer.isAlive());
        assertRootCallRunsOnItsOwnSession(db);
    }

    @Test
    void strictRefusalAppliesOnlyToTheThreadInsideItsTransaction() throws Exception {
        Connection db = Connection.builder().name("main").driver(driver)
                .threadBoundTransactions(false).strictTransactions(true).build();
        AtomicReference<Throwable> otherFailure = new AtomicReference<>();
        AtomicReference<Throwable> ownFailure = new AtomicReference<>();

        db.transaction(tx -> {
            Thread other = new Thread(() -> {
                try {
                    db.insert(ROOT_SQL);
                } catch (Throwable e) {
                    otherFailure.set(e);
                }
            });
            other.start();
            try {
                other.join(JOIN_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            try {
                db.insert(ROOT_SQL);
            } catch (IllegalStateException e) {
                ownFailure.set(e);
            }
            return null;
        });

        assertEquals(null, otherFailure.get());
        assertNotNull(ownFailure.get());
    }
}
