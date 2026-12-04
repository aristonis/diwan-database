package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.aristonis.diwan.database.event.ConnectionListener;
import org.aristonis.diwan.database.event.TransactionEvent;
import org.junit.jupiter.api.Test;

/** The strict-mode matrix: every combination of thread binding and strict transactions for a root call. */
class ThreadBoundStrictTest {

    private static final String AUDIT_SQL = "insert into audit values (1)";
    private static final String AUDIT_CALL = "execute " + AUDIT_SQL + " []";

    private final FakeDriver driver = new FakeDriver();

    @Test
    void strictModeDoesNotRefuseARootCallWhileBindingIsOn() {
        Connection connection = Connection.builder().name("main").driver(driver)
                .threadBoundTransactions(true).strictTransactions(true).build();

        connection.transaction(tx -> connection.insert(AUDIT_SQL));

        assertEquals(Arrays.asList("open", "begin", AUDIT_CALL, "commit", "close"), driver.calls());
        assertEquals(1, driver.sessionsOpened());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void refusesARootCallInsideItsOwnTransactionWhenBindingIsOffAndStrictModeIsOn() {
        Connection connection = Connection.builder().name("main").driver(driver)
                .threadBoundTransactions(false).strictTransactions(true).build();

        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                connection.transaction(tx -> connection.insert(AUDIT_SQL)));

        assertTrue(error.getMessage().contains("transaction"));
        assertEquals(1, driver.sessionsOpened());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void keepsARootWriteThatRunsOutsideARolledBackTransactionWhenBindingAndStrictModeAreOff() {
        Connection connection = Connection.builder().name("main").driver(driver)
                .threadBoundTransactions(false).strictTransactions(false).build();
        IllegalArgumentException rollback = new IllegalArgumentException("roll back");

        IllegalArgumentException caught = assertThrows(IllegalArgumentException.class, () ->
                connection.transaction(tx -> {
                    connection.insert(AUDIT_SQL);
                    throw rollback;
                }));

        assertSame(rollback, caught);
        List<String> calls = driver.calls();
        int audit = calls.indexOf(AUDIT_CALL);
        assertTrue(audit > calls.indexOf("begin"), calls.toString());
        assertTrue(audit < calls.indexOf("rollback"), calls.toString());
        assertFalse(calls.contains("commit"), calls.toString());
        assertEquals(2, driver.sessionsOpened());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void refusesARootCallFromARolledBackListenerWhenStrictModeIsOn() {
        RootInsertListener listener = new RootInsertListener(Phase.ROLLED_BACK);
        Connection connection = connectionWith(listener, true);
        IllegalArgumentException rollback = new IllegalArgumentException("roll back");

        IllegalArgumentException caught = assertThrows(IllegalArgumentException.class, () ->
                connection.transaction(tx -> {
                    throw rollback;
                }));

        assertSame(rollback, caught);
        RuntimeException refused = listener.thrown();
        assertNotNull(refused);
        assertInstanceOf(IllegalStateException.class, refused);
        assertEquals(1, driver.sessionsOpened());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void runsARootCallFromARolledBackListenerOnItsOwnSessionWhenStrictModeIsOff() {
        RootInsertListener listener = new RootInsertListener(Phase.ROLLED_BACK);
        Connection connection = connectionWith(listener, false);
        IllegalArgumentException rollback = new IllegalArgumentException("roll back");

        IllegalArgumentException caught = assertThrows(IllegalArgumentException.class, () ->
                connection.transaction(tx -> {
                    throw rollback;
                }));

        assertSame(rollback, caught);
        assertNull(listener.thrown());
        List<String> calls = driver.calls();
        assertTrue(calls.indexOf(AUDIT_CALL) > calls.indexOf("rollback"), calls.toString());
        assertEquals(2, driver.sessionsOpened());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void refusesARootCallFromABeginningListenerWhenStrictModeIsOn() {
        RootInsertListener listener = new RootInsertListener(Phase.BEGINNING);
        Connection connection = connectionWith(listener, true);

        connection.transaction(tx -> tx.insert("insert into t values (1)"));

        assertInstanceOf(IllegalStateException.class, listener.thrown());
        assertEquals(1, driver.sessionsOpened());
        assertEquals(0, driver.openSessions());
    }

    private Connection connectionWith(RootInsertListener listener, boolean isStrict) {
        Connection connection = Connection.builder().name("main").driver(driver).listener(listener)
                .threadBoundTransactions(true).strictTransactions(isStrict).build();
        listener.attachTo(connection);
        return connection;
    }

    /** The transaction phase a {@link RootInsertListener} sends its root insert from. */
    private enum Phase {
        BEGINNING,
        ROLLED_BACK
    }

    /**
     * Sends one root insert from one transaction phase and keeps what the insert threw, so the test
     * can assert on the refusal without the failure escaping the transaction.
     */
    private static final class RootInsertListener implements ConnectionListener {

        private final Phase at;
        private final AtomicReference<Connection> root = new AtomicReference<>();
        private final AtomicReference<RuntimeException> thrown = new AtomicReference<>();

        RootInsertListener(Phase at) {
            this.at = at;
        }

        void attachTo(Connection connection) {
            root.set(connection);
        }

        RuntimeException thrown() {
            return thrown.get();
        }

        @Override
        public void transactionBeginning(TransactionEvent event) {
            insertAt(Phase.BEGINNING);
        }

        @Override
        public void transactionRolledBack(TransactionEvent event) {
            insertAt(Phase.ROLLED_BACK);
        }

        private void insertAt(Phase phase) {
            if (phase != at) {
                return;
            }
            try {
                root.get().insert(AUDIT_SQL);
            } catch (RuntimeException refused) {
                thrown.set(refused);
            }
        }
    }
}
