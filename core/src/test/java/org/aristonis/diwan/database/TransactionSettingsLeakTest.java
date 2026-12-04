package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Collections;
import org.aristonis.diwan.database.event.ConnectionListener;
import org.aristonis.diwan.database.event.TransactionEvent;
import org.junit.jupiter.api.Test;

/** A read-only setting is taken back exactly once on every way a transaction can end. */
class TransactionSettingsLeakTest {

    private static final String APPLY = "read-only on";
    private static final String RESTORE = "read-only off";
    private static final String UPDATE_CALL = "update update t set a = 1 []";
    private static final String UPDATE_SQL = "update t set a = 1";

    private final FakeDriver driver = new FakeDriver().supportsTransactionSettings();

    private Connection connection(boolean isThreadBound, ConnectionListener listener) {
        ConnectionBuilder builder = Connection.builder().name("main").driver(driver)
                .threadBoundTransactions(isThreadBound);
        if (listener != null) {
            builder.listener(listener);
        }
        return builder.build();
    }

    private static ConnectionListener refusing(RuntimeException refusal) {
        return new ConnectionListener() {
            @Override
            public void transactionBeginning(TransactionEvent event) {
                throw refusal;
            }
        };
    }

    private int count(String call) {
        return Collections.frequency(driver.calls(), call);
    }

    @Test
    void aBeginningListenerFailureRestoresReadOnlyOnceOnTheRootConnection() {
        IllegalArgumentException refused = new IllegalArgumentException("refused");
        Connection db = connection(false, refusing(refused));

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> db.transaction(tx -> tx.update(UPDATE_SQL), TransactionOptions.readOnly()));

        assertSame(refused, thrown);
        assertEquals(1, count(APPLY), driver.calls().toString());
        assertEquals(1, count(RESTORE), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void aBeginningListenerFailureRestoresReadOnlyOnceThroughAHeldSession() {
        IllegalArgumentException refused = new IllegalArgumentException("refused");
        Connection db = connection(false, refusing(refused));

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> db.session(session -> session.transaction(tx -> tx.update(UPDATE_SQL),
                        TransactionOptions.readOnly())));

        assertSame(refused, thrown);
        assertEquals(1, count(APPLY), driver.calls().toString());
        assertEquals(1, count(RESTORE), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void aCallbackErrorRestoresReadOnlyOnceAndReachesTheCaller() {
        AssertionError error = new AssertionError("callback broke");
        Connection db = connection(false, null);

        AssertionError thrown = assertThrows(AssertionError.class, () -> db.transaction(tx -> {
            tx.update(UPDATE_SQL);
            throw error;
        }, TransactionOptions.readOnly()));

        assertSame(error, thrown);
        assertEquals(1, count(RESTORE), driver.calls().toString());
        assertEquals(1, count("rollback"), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void aCallbackErrorThroughAHeldSessionRestoresReadOnlyOnceAndEndsTheSession() {
        AssertionError error = new AssertionError("callback broke");
        Connection db = connection(false, null);

        AssertionError thrown = assertThrows(AssertionError.class, () -> db.session(session ->
                session.transaction(tx -> {
                    tx.update(UPDATE_SQL);
                    throw error;
                }, TransactionOptions.readOnly())));

        assertSame(error, thrown);
        assertEquals(1, count(RESTORE), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void severalTransactionsInAHeldSessionEachApplyAndRestoreReadOnlyOnce() {
        Connection db = connection(false, null);

        db.session(session -> {
            for (int i = 0; i < 3; i++) {
                session.transaction(tx -> tx.update(UPDATE_SQL), TransactionOptions.readOnly());
            }
            return null;
        });

        assertEquals(1, driver.sessionsOpened());
        assertEquals(3, count(APPLY), driver.calls().toString());
        assertEquals(3, count(RESTORE), driver.calls().toString());
        assertEquals(3, count(UPDATE_CALL), driver.calls().toString());
        assertEquals(3, count("commit"), driver.calls().toString());
    }

    @Test
    void severalThreadBoundTransactionsInAHeldSessionEachApplyAndRestoreReadOnlyOnce() {
        Connection db = connection(true, null);

        db.session(session -> {
            for (int i = 0; i < 3; i++) {
                session.transaction(tx -> tx.update(UPDATE_SQL), TransactionOptions.readOnly());
            }
            return null;
        });

        assertEquals(1, driver.sessionsOpened());
        assertEquals(3, count(APPLY), driver.calls().toString());
        assertEquals(3, count(RESTORE), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void severalThreadBoundRootTransactionsEachApplyAndRestoreReadOnlyOnce() {
        Connection db = connection(true, null);

        for (int i = 0; i < 3; i++) {
            db.transaction(tx -> db.update(UPDATE_SQL), TransactionOptions.readOnly());
        }

        assertEquals(3, driver.sessionsOpened());
        assertEquals(3, count(APPLY), driver.calls().toString());
        assertEquals(3, count(RESTORE), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void aBeginningListenerFailureWithThreadBindingRestoresReadOnlyOnce() {
        IllegalArgumentException refused = new IllegalArgumentException("refused");
        Connection db = connection(true, refusing(refused));

        assertThrows(IllegalArgumentException.class,
                () -> db.transaction(tx -> tx.update(UPDATE_SQL), TransactionOptions.readOnly()));

        assertEquals(1, count(APPLY), driver.calls().toString());
        assertEquals(1, count(RESTORE), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }

    @Test
    void aCallbackErrorWithThreadBindingRestoresReadOnlyOnceAndReachesTheCaller() {
        AssertionError error = new AssertionError("callback broke");
        Connection db = connection(true, null);

        AssertionError thrown = assertThrows(AssertionError.class, () -> db.transaction(tx -> {
            db.update(UPDATE_SQL);
            throw error;
        }, TransactionOptions.readOnly()));

        assertSame(error, thrown);
        assertEquals(1, count(RESTORE), driver.calls().toString());
        assertEquals(0, driver.openSessions());
    }
}
