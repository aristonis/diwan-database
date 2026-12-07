package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** A root asked on the thread joined over a caller-owned transaction must refuse to defer, and only there. */
class ThreadBoundCanDeferTest {

    private static final long WAIT_SECONDS = 5;

    @Test
    void refusesDeferralOnTheJoinedThreadOverACallerOwnedTransaction() {
        FakeDriver driver = new FakeDriver().insideExternalTransaction();
        Connection root = Connection.builder().name("main").driver(driver).build();

        TransactionScope joined = root.beginJoinedTransaction();
        try {
            assertFalse(root.canDeferUntilCommit());
        } finally {
            joined.close();
        }
    }

    @Test
    void allowsDeferralOnAnotherThreadWhileACallerOwnedTransactionIsJoined() throws InterruptedException {
        FakeDriver driver = new FakeDriver().insideExternalTransaction();
        Connection root = Connection.builder().name("main").driver(driver).build();

        TransactionScope joined = root.beginJoinedTransaction();
        try {
            assertTrue(canDeferOnOtherThread(root));
        } finally {
            joined.close();
        }
    }

    @Test
    void allowsDeferralOnTheJoinedThreadOverAnOwnedTransaction() {
        Connection root = Connection.builder().name("main").driver(new FakeDriver()).build();

        TransactionScope joined = root.beginJoinedTransaction();
        try {
            assertTrue(root.canDeferUntilCommit());
        } finally {
            joined.close();
        }
    }

    private static boolean canDeferOnOtherThread(Connection root) throws InterruptedException {
        AtomicReference<Boolean> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread other = new Thread(() -> {
            try {
                result.set(root.canDeferUntilCommit());
            } catch (Throwable error) {
                failure.set(error);
            }
        });

        other.start();
        other.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));

        assertFalse(other.isAlive(), "the other thread did not finish within the wait bound");
        assertNull(failure.get(), () -> "the other thread failed: " + failure.get());
        return Boolean.TRUE.equals(result.get());
    }
}
