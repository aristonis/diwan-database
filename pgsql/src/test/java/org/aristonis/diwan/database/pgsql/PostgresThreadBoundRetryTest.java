package org.aristonis.diwan.database.pgsql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.junit.jupiter.api.Test;

/** Retried transactions whose callbacks write through the root connection; skipped when no server is installed. */
class PostgresThreadBoundRetryTest {

    private static final int WAIT_SECONDS = 30;
    private static final int ATTEMPTS = 5;

    @Test
    void aDeadlockLoserThatWritesThroughTheRootConnectionIsRetriedWithoutLeavingDuplicates() throws Exception {
        Connection db = PostgresServer.newDatabase();
        db.statement("create table counters (id integer primary key, v integer not null)");
        db.statement("create table audit (worker integer not null)");
        db.insert("insert into counters values (1, 0), (2, 0)");
        CyclicBarrier bothHoldTheirFirstRow = new CyclicBarrier(2);
        AtomicInteger attempts = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> left = pool.submit(() -> crossUpdate(db, bothHoldTheirFirstRow, attempts, 1, 2));
            Future<?> right = pool.submit(() -> crossUpdate(db, bothHoldTheirFirstRow, attempts, 2, 1));
            left.get(WAIT_SECONDS, TimeUnit.SECONDS);
            right.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertTrue(attempts.get() >= 3, "the deadlock loser ran again");
        assertEquals(2, ((Number) db.scalar("select v from counters where id = 1").orElseThrow()).intValue());
        assertEquals(2, ((Number) db.scalar("select v from counters where id = 2").orElseThrow()).intValue());
        assertEquals(2, ((Number) db.scalar("select count(*) from audit").orElseThrow()).intValue());
        assertEquals(1, ((Number) db.scalar("select count(*) from audit where worker = 1").orElseThrow()).intValue());
        assertEquals(1, ((Number) db.scalar("select count(*) from audit where worker = 2").orElseThrow()).intValue());
    }

    private static void crossUpdate(Connection db, CyclicBarrier barrier, AtomicInteger attempts, int first,
            int second) {
        AtomicInteger mine = new AtomicInteger();
        db.transaction(tx -> {
            attempts.incrementAndGet();
            db.update("update counters set v = v + 1 where id = ?", first);
            db.insert("insert into audit (worker) values (?)", first);
            if (mine.incrementAndGet() == 1) {
                awaitQuietly(barrier);
            }
            return db.update("update counters set v = v + 1 where id = ?", second);
        }, ATTEMPTS);
    }

    private static void awaitQuietly(CyclicBarrier barrier) {
        try {
            barrier.await(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (BrokenBarrierException | TimeoutException e) {
            throw new IllegalStateException(e);
        }
    }
}
