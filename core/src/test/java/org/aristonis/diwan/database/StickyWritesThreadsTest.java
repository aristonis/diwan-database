package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class StickyWritesThreadsTest {

    private static final String UPDATE = "update t set a = 1";
    private static final String SELECT_A = "select a from thread_a";
    private static final String SELECT_B = "select b from thread_b";
    private static final String SELECT_AFTER = "select c from after_failure";
    private static final int ROUNDS = 10_000;
    private static final long TIMEOUT_SECONDS = 60;

    private final FakeDriver write = new FakeDriver();
    private final FakeDriver read = new FakeDriver();

    private Connection splitRoot() {
        return Connection.builder().name("main").driver(write).readDriver(read).build();
    }

    private static long count(FakeDriver driver, String sql) {
        return driver.calls().stream().filter(call -> call.startsWith("query " + sql)).count();
    }

    @Test
    void keepsOneThreadsStickyScopeFromRoutingAnotherThreadsReads() throws Exception {
        Connection root = splitRoot();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> scoped = pool.submit(() -> {
                start.await();
                return root.stickyWrites(c -> {
                    c.affectingStatement(UPDATE);
                    for (int i = 0; i < ROUNDS; i++) {
                        c.select(SELECT_A);
                    }
                    return null;
                });
            });
            Future<?> plain = pool.submit(() -> {
                start.await();
                for (int i = 0; i < ROUNDS; i++) {
                    root.select(SELECT_B);
                }
                return null;
            });

            start.countDown();
            scoped.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            plain.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }

        assertEquals(ROUNDS, count(write, SELECT_A));
        assertEquals(0, count(read, SELECT_A));
        assertEquals(ROUNDS, count(read, SELECT_B));
        assertEquals(0, count(write, SELECT_B));
        assertEquals(1, write.calls().stream().filter(call -> call.startsWith("update " + UPDATE)).count());
    }

    @Test
    void returnsReadsToTheReadSideAfterAScopeLeftByException() {
        Connection root = splitRoot();

        assertThrows(IllegalStateException.class, () -> root.stickyWrites(c -> {
            c.affectingStatement(UPDATE);
            throw new IllegalStateException("callback failed");
        }));
        root.select(SELECT_AFTER);

        assertEquals(1, count(read, SELECT_AFTER));
        assertEquals(0, count(write, SELECT_AFTER));
    }
}
