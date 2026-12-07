package org.aristonis.diwan.database.pgsql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.TransactionIsolation;
import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.junit.jupiter.api.Test;

/** Serialization failures of SERIALIZABLE transactions against a real PostgreSQL server, at a statement and at commit. */
class PostgresSerializationRetryIntegrationTest {

    private static final int WAIT_SECONDS = 30;
    private static final long LOSER_BLOCKS_MILLIS = 500;
    private static final String SERIALIZATION_FAILURE = "40001";
    private static final String UNIQUE_VIOLATION = "23505";
    private static final String SERIALIZABLE = "serializable";
    private static final TransactionOptions TWO_ATTEMPTS = TransactionOptions
            .isolation(TransactionIsolation.SERIALIZABLE).withAttempts(2);
    private static final TransactionOptions ONE_ATTEMPT = TransactionOptions
            .isolation(TransactionIsolation.SERIALIZABLE).withAttempts(1);

    @Test
    void aSerializationFailureAtAStatementIsRetriedAtSerializableIsolation() throws Exception {
        Connection db = PostgresServer.newDatabase();
        db.statement("create table counters (id integer primary key, v integer not null)");
        db.insert("insert into counters values (1, 0)");
        CyclicBarrier bothHaveRead = new CyclicBarrier(2);
        CountDownLatch winnerUpdated = new CountDownLatch(1);
        AtomicInteger loserRuns = new AtomicInteger();
        List<String> loserIsolation = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> winner = pool.submit(() -> db.transaction(tx -> {
                tx.scalar("select v from counters where id = 1");
                awaitQuietly(bothHaveRead);
                tx.update("update counters set v = v + 1 where id = 1");
                winnerUpdated.countDown();
                sleepQuietly(LOSER_BLOCKS_MILLIS);
                return null;
            }, ONE_ATTEMPT));
            Future<?> loser = pool.submit(() -> db.transaction(tx -> {
                boolean isFirstRun = loserRuns.incrementAndGet() == 1;
                tx.scalar("select v from counters where id = 1");
                if (isFirstRun) {
                    awaitQuietly(bothHaveRead);
                    awaitQuietly(winnerUpdated);
                }
                loserIsolation.add(String.valueOf(tx.scalar("show transaction_isolation").orElseThrow()));
                return tx.update("update counters set v = v + 1 where id = 1");
            }, TWO_ATTEMPTS));
            winner.get(WAIT_SECONDS, TimeUnit.SECONDS);
            loser.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertEquals(2, loserRuns.get(), "the loser ran again after the failed update");
        assertEquals(List.of(SERIALIZABLE, SERIALIZABLE), loserIsolation);
        assertEquals(2, ((Number) db.scalar("select v from counters where id = 1").orElseThrow()).intValue());
    }

    @Test
    void aSerializationFailureAtCommitIsRetriedWhenAttemptsRemain() throws Exception {
        Connection db = writeSkewTable();
        AtomicInteger runs = new AtomicInteger();
        List<String> isolation = new ArrayList<>();

        List<Throwable> failures = runWriteSkew(db, TWO_ATTEMPTS, runs, isolation);

        assertTrue(failures.isEmpty(), () -> "no side failed: " + failures);
        assertEquals(3, runs.get(), "one of the two transactions ran a second time");
        assertTrue(isolation.stream().allMatch(SERIALIZABLE::equals), "every run was serializable: " + isolation);
        assertEquals(2, ((Number) db.scalar("select count(*) from marks").orElseThrow()).intValue());
    }

    @Test
    void aSerializationFailureAtCommitIsThrownWhenNoAttemptRemains() throws Exception {
        Connection db = writeSkewTable();
        AtomicInteger runs = new AtomicInteger();

        List<Throwable> failures = runWriteSkew(db, ONE_ATTEMPT, runs, new ArrayList<>());

        assertEquals(1, failures.size(), "exactly one side failed: " + failures);
        QueryException e = assertThrows(QueryException.class, () -> {
            throw failures.get(0);
        });
        assertEquals(Optional.of(SERIALIZATION_FAILURE), e.sqlState());
        assertEquals(2, runs.get());
        assertEquals(1, ((Number) db.scalar("select count(*) from marks").orElseThrow()).intValue());
    }

    @Test
    void aUniqueViolationAtCommitIsNotRetried() {
        Connection db = PostgresServer.newDatabase();
        db.statement("create table unique_ids (id integer, constraint unique_ids_id unique (id) "
                + "deferrable initially deferred)");
        AtomicInteger runs = new AtomicInteger();

        QueryException e = assertThrows(QueryException.class, () -> db.transaction(tx -> {
            runs.incrementAndGet();
            tx.insert("insert into unique_ids (id) values (1)");
            return tx.insert("insert into unique_ids (id) values (1)");
        }, TWO_ATTEMPTS));

        assertEquals(Optional.of(UNIQUE_VIOLATION), e.sqlState());
        assertEquals(1, runs.get(), "the callback ran once");
        assertEquals(0, ((Number) db.scalar("select count(*) from unique_ids").orElseThrow()).intValue());
    }

    private static Connection writeSkewTable() {
        Connection db = PostgresServer.newDatabase();
        db.statement("create table marks (id integer primary key, grp integer not null)");
        return db;
    }

    /**
     * Runs two transactions that each read the other's group and then write their own, so PostgreSQL must fail one
     * of them. Both read before either writes. A run after a failure waits until the other side's transaction has
     * ended: run while that transaction is still open, it meets the same conflict again and spends the last attempt.
     *
     * @return the failures that reached the caller, one per side that failed.
     */
    private static List<Throwable> runWriteSkew(Connection db, TransactionOptions options, AtomicInteger runs,
            List<String> isolation) throws InterruptedException, TimeoutException {
        CyclicBarrier bothHaveRead = new CyclicBarrier(2);
        CountDownLatch[] ended = {new CountDownLatch(1), new CountDownLatch(1)};
        List<Throwable> failures = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> left = pool.submit(() -> skewSide(db, options, bothHaveRead, ended, runs, isolation, 1));
            Future<?> right = pool.submit(() -> skewSide(db, options, bothHaveRead, ended, runs, isolation, 2));
            collect(left, failures);
            collect(right, failures);
        } finally {
            pool.shutdownNow();
        }
        return failures;
    }

    private static Object skewSide(Connection db, TransactionOptions options, CyclicBarrier bothHaveRead,
            CountDownLatch[] ended, AtomicInteger runs, List<String> isolation, int group) {
        AtomicInteger mine = new AtomicInteger();
        try {
            return db.transaction(tx -> {
                runs.incrementAndGet();
                boolean isFirstRun = mine.incrementAndGet() == 1;
                if (!isFirstRun) {
                    awaitQuietly(ended[2 - group]);
                }
                synchronized (isolation) {
                    isolation.add(String.valueOf(tx.scalar("show transaction_isolation").orElseThrow()));
                }
                tx.scalar("select count(*) from marks where grp = ?", 3 - group);
                if (isFirstRun) {
                    awaitQuietly(bothHaveRead);
                }
                return tx.insert("insert into marks (id, grp) values (?, ?)", group, group);
            }, options);
        } finally {
            ended[group - 1].countDown();
        }
    }

    private static void collect(Future<?> side, List<Throwable> failures)
            throws InterruptedException, TimeoutException {
        try {
            side.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            failures.add(e.getCause());
        }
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

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            if (!latch.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("The latch was never released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
