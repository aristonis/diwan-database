package org.aristonis.diwan.database.pgsql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.Rows;
import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.event.ConnectionListener;
import org.aristonis.diwan.database.event.QueryExecuted;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.aristonis.diwan.database.query.LockStrength;
import org.junit.jupiter.api.Test;

/** Lock waits on the root connection while thread-bound transactions are on, against a real PostgreSQL server. */
class ThreadBoundLockWaitTest {

    private static final int WAIT_SECONDS = 30;
    private static final Duration ONE_SECOND = Duration.ofSeconds(1);
    private static final Duration SHORT_WAIT = Duration.ofMillis(200);

    private static Connection items() {
        Connection db = PostgresServer.newDatabase();
        PostgresSchema.of(db).create("items", t -> {
            t.id();
            t.string("name");
        });
        PostgresQuery.of(db).table("items").insert(Map.of("name", "a"));
        return db;
    }

    private static String lockTimeout(Connection connection) {
        return String.valueOf(connection.select("show lock_timeout", List.of()).get(0).get("lock_timeout"));
    }

    @Test
    void unboundThreadAppliesTheTransactionLockWaitAndRestoresIt() {
        Connection db = items();
        String before = lockTimeout(db);

        String inside = db.transaction(tx -> lockTimeout(db), TransactionOptions.lockWait(ONE_SECOND));
        String after = lockTimeout(db);

        assertEquals("1s", inside);
        assertEquals(before, after);
    }

    @Test
    void nestedRootTransactionWithLockWaitThrowsAndSendsNoSql() {
        Connection db = items();
        AtomicInteger statements = new AtomicInteger();
        db.events().addListener(new ConnectionListener() {
            @Override
            public void queryExecuted(QueryExecuted event) {
                statements.incrementAndGet();
            }
        });

        int[] sentBefore = new int[1];
        assertThrows(IllegalStateException.class, () -> db.transaction(tx -> {
            sentBefore[0] = statements.get();
            return db.transaction(inner -> inner.update("update items set name = 'x'"),
                    TransactionOptions.lockWait(ONE_SECOND));
        }));

        assertEquals(sentBefore[0], statements.get());
    }

    @Test
    void rootQueryWithLockTimeoutInsideABoundTransactionWorks() throws Exception {
        Connection db = items();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            pool.submit(() -> db.transaction(c -> {
                PostgresQuery.of(c).table("items").lockForUpdate().get();
                locked.countDown();
                try {
                    release.await(WAIT_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return null;
            }));
            assertTrue(locked.await(WAIT_SECONDS, TimeUnit.SECONDS), "The holder never took the lock");

            long started = System.nanoTime();
            QueryException error = assertThrows(QueryException.class, () -> db.transaction(tx ->
                    PostgresQuery.of(db).table("items").lock(LockStrength.UPDATE, SHORT_WAIT).get()));

            assertTrue(error.isConcurrencyFailure(), error.getMessage());
            assertTrue(Duration.ofNanos(System.nanoTime() - started).toSeconds() < WAIT_SECONDS);
        } finally {
            release.countDown();
            pool.shutdown();
            pool.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }

    @Test
    void rootQueryWithLockTimeoutRunsWhenTheRowIsFree() {
        Connection db = items();

        Rows rows = db.transaction(tx ->
                PostgresQuery.of(db).table("items").lock(LockStrength.UPDATE, SHORT_WAIT).get());

        assertEquals(1, rows.size());
        assertEquals("0", lockTimeout(db));
    }
}
