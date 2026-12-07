package org.aristonis.diwan.database.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.aristonis.diwan.database.Row;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.TransactionScope;
import org.aristonis.diwan.database.query.QueryCursor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

/**
 * A default root connection binds the thread of a {@code transaction(...)} callback, so its root
 * calls join that transaction; an outermost scope does not bind.
 */
class ThreadBoundTransactionTest {

    private static final String COUNT = "select count(*) as n from t";

    private static final String INSERT_ONE = "insert into t (id, v) values (1, 'a')";

    @TempDir
    Path folder;

    private SQLiteDataSource dataSource;

    private Connection root;

    @BeforeEach
    void connect() {
        dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + folder.resolve("bound.db"));
        dataSource.setBusyTimeout(0);
        root = Connection.builder().name("sqlite").dataSource(dataSource).build();
        root.statement("create table t (id integer primary key, v)");
    }

    private long count() {
        return ((Number) root.select(COUNT).get(0).get("n")).longValue();
    }

    @Test
    void rootWritesInsideATransactionJoinItAndCommitKeepsThem() {
        root.transaction(tx -> {
            root.insert(INSERT_ONE);

            assertEquals(1, count());
            return null;
        });

        assertEquals(1, count());
    }

    @Test
    void throwingFromTheCallbackRollsBackRootWrites() {
        assertThrows(IllegalArgumentException.class, () -> root.transaction(tx -> {
            root.insert(INSERT_ONE);
            throw new IllegalArgumentException("boom");
        }));

        assertEquals(0, count());
        assertEquals(0, root.transactionLevel());
    }

    @Test
    void anOutermostBeginTransactionDoesNotBindTheThread() {
        try (TransactionScope scope = root.beginTransaction()) {
            assertThrows(IllegalStateException.class, () -> root.insert(INSERT_ONE));
            scope.insert(INSERT_ONE);
            scope.commit();
        }

        assertEquals(1, count());

        try (TransactionScope scope = root.beginTransaction()) {
            scope.insert("insert into t (id, v) values (2, 'b')");
        }

        assertEquals(1, count());
        assertEquals(0, root.transactionLevel());
    }

    @Test
    void rootTransactionLevelIsOneInsideAndZeroAfter() {
        assertEquals(0, root.transactionLevel());

        root.transaction(tx -> {
            assertEquals(1, root.transactionLevel());
            return null;
        });

        assertEquals(0, root.transactionLevel());
    }

    @Test
    void rootCursorOpenedInsideReadsTheUncommittedRowAndIsClosedWhenItsLevelEnds() {
        AtomicReference<QueryCursor<Row>> opened = new AtomicReference<>();

        root.transaction(tx -> {
            root.insert(INSERT_ONE);
            QueryCursor<Row> cursor = root.cursor("select id from t");
            opened.set(cursor);

            assertTrue(cursor.iterator().hasNext());
            assertFalse(cursor.isClosed());
            return null;
        });

        assertTrue(opened.get().isClosed());
    }

    @Test
    void rootSessionInsideSeesTheUncommittedRow() {
        root.transaction(tx -> {
            root.insert(INSERT_ONE);
            long seen = root.session(connection -> ((Number) connection.select(COUNT).get(0).get("n")).longValue());

            assertEquals(1L, seen);
            return null;
        });
    }

    @Test
    void nestedRootTransactionIsASavepointWhoseThrowRollsBackOnlyItsPart() {
        root.transaction(tx -> {
            root.insert(INSERT_ONE);
            assertThrows(IllegalArgumentException.class, () -> root.transaction(inner -> {
                assertEquals(2, root.transactionLevel());
                root.insert("insert into t (id, v) values (2, 'inner')");
                throw new IllegalArgumentException("boom");
            }));

            assertEquals(1, count());
            assertEquals(1, root.transactionLevel());
            return null;
        });

        assertEquals(1, count());
    }

    @Test
    void nestedRootBeginTransactionOpensANestedScopeThatRollsBackAlone() {
        root.transaction(outer -> {
            root.insert(INSERT_ONE);
            try (TransactionScope nested = root.beginTransaction()) {
                assertNotNull(nested);
                root.insert("insert into t (id, v) values (2, 'inner')");

                assertEquals(2, root.transactionLevel());
            }

            assertEquals(1, count());
            assertEquals(1, root.transactionLevel());
            return null;
        });

        assertEquals(1, count());
    }

    @Test
    void aSecondNestedBeginTransactionWhileTheFirstIsOpenIsRefused() {
        root.transaction(outer -> {
            try (TransactionScope first = root.beginTransaction()) {
                assertNotNull(first);

                assertThrows(IllegalStateException.class, root::beginTransaction);
            }

            assertEquals(1, root.transactionLevel());
            return null;
        });
    }

    private static final long WAIT_SECONDS = 10;

    private static long countIn(Connection connection) {
        return ((Number) connection.select(COUNT).get(0).get("n")).longValue();
    }

    private Connection openLenient() {
        return Connection.builder().name("sqlite").dataSource(dataSource).strictTransactions(false).build();
    }

    private static long countOnAnotherThread(Connection connection) throws InterruptedException {
        AtomicReference<Long> seen = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread other = new Thread(() -> {
            try {
                seen.set(countIn(connection));
            } catch (RuntimeException | Error error) {
                failure.set(error);
            }
        });
        other.start();
        other.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));

        assertFalse(other.isAlive());
        assertNull(failure.get());
        return seen.get();
    }

    private static long countOnAnotherThreadUnchecked(Connection connection) {
        try {
            return countOnAnotherThread(connection);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    @Test
    void anotherThreadOnADefaultRootUsesItsOwnSessionAndIsNotRefused() throws InterruptedException {
        root.transaction(tx -> {
            root.insert(INSERT_ONE);

            assertEquals(0L, countOnAnotherThreadUnchecked(root));
            assertEquals(1, count());
            return null;
        });
    }

    @Test
    void anotherThreadOnANonStrictRootUsesItsOwnSessionAndIsNotRefused() throws InterruptedException {
        Connection lenient = openLenient();

        lenient.transaction(tx -> {
            lenient.insert(INSERT_ONE);

            assertEquals(0L, countOnAnotherThreadUnchecked(lenient));
            assertEquals(1L, countIn(lenient));
            return null;
        });
    }

    @Test
    void anExecutorTaskInsideTheTransactionIsNotJoinedSoItsWriteSurvivesTheRollback() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            assertThrows(IllegalArgumentException.class, () -> root.transaction(tx -> {
                try {
                    executor.submit(() -> root.insert(INSERT_ONE)).get(WAIT_SECONDS, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
                throw new IllegalArgumentException("boom");
            }));
        } finally {
            executor.shutdownNow();
        }

        assertEquals(1, count());
    }

    @Test
    void aParallelStreamInsideTheTransactionIsNotJoinedSoItsWritesSurviveTheRollback() throws Exception {
        ForkJoinPool pool = new ForkJoinPool(2);
        Object writeLock = new Object();

        try {
            assertThrows(IllegalArgumentException.class, () -> root.transaction(tx -> {
                try {
                    pool.submit(() -> IntStream.rangeClosed(1, 4).parallel().forEach(id -> {
                        synchronized (writeLock) {
                            root.insert("insert into t (id, v) values (" + id + ", 'p')");
                        }
                    })).get(WAIT_SECONDS, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
                throw new IllegalArgumentException("boom");
            }));
        } finally {
            pool.shutdownNow();
        }

        assertEquals(4, count());
    }

    @Test
    void aCallOnASecondRootRunsOnItsOwnSessionWhileThisThreadIsBoundOnTheFirst() {
        Connection second = openLenient();

        root.transaction(tx -> {
            root.insert(INSERT_ONE);

            assertEquals(0L, countIn(second));
            assertEquals(0, second.transactionLevel());
            assertEquals(1, root.transactionLevel());
            return null;
        });
    }

    @Test
    void rootCallWhileAnInnerScopeIsOpenRunsAtTheInnerLevel() {
        root.transaction(tx -> {
            root.insert(INSERT_ONE);
            try (TransactionScope inner = tx.beginTransaction()) {
                assertNotNull(inner);
                root.insert("insert into t (id, v) values (2, 'inner')");

                assertEquals(2, count());
            }

            assertEquals(1, count());
            return null;
        });

        assertEquals(1, count());
    }

    @Test
    void rootBeginWhileInnerScopeOpenThrows() {
        root.transaction(tx -> {
            try (TransactionScope inner = tx.beginTransaction()) {
                assertNotNull(inner);

                assertThrows(IllegalStateException.class, root::beginTransaction);
            }
            return null;
        });
    }

    @Test
    void anUnclosedScopeOnAThreadThatEndsDoesNotKeepThatThreadAlive() throws InterruptedException {
        WeakReference<Thread> reference = openScopeOnAThreadThatEnds();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (reference.get() != null && System.nanoTime() < deadline) {
            System.gc();
            Thread.onSpinWait();
        }

        assertNull(reference.get());
        assertEquals(0, count());
    }

    private WeakReference<Thread> openScopeOnAThreadThatEnds() throws InterruptedException {
        Thread leaker = new Thread(() -> {
            TransactionScope leaked = root.beginJoinedTransaction();
            assertNotNull(leaked);
        });
        leaker.start();
        leaker.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));

        assertFalse(leaker.isAlive());
        return new WeakReference<>(leaker);
    }

    @Test
    void aJoinedScopeLeftOpenOnAnEndedThreadDoesNotAffectRootCallsOnOtherThreads() throws Exception {
        Thread leaker = new Thread(() -> assertNotNull(root.beginJoinedTransaction()));
        leaker.start();
        leaker.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
        assertFalse(leaker.isAlive());

        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            long seen = other.submit(() -> {
                root.insert(INSERT_ONE);
                return ((Number) root.select(COUNT).get(0).get("n")).longValue();
            }).get(WAIT_SECONDS, TimeUnit.SECONDS);

            assertEquals(1L, seen);
        } finally {
            other.shutdownNow();
        }
        assertEquals(1, count());
    }

    @Test
    void aDiscardedConnectionWithABoundThreadLeavesNoReachableScope() {
        WeakReference<TransactionScope> reference = openScopeOnADiscardedConnection();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (reference.get() != null && System.nanoTime() < deadline) {
            System.gc();
            Thread.onSpinWait();
        }

        assertNull(reference.get());
    }

    private WeakReference<TransactionScope> openScopeOnADiscardedConnection() {
        Connection discarded = Connection.builder().name("sqlite").dataSource(dataSource).build();
        TransactionScope scope = discarded.beginJoinedTransaction();
        scope.close();
        TransactionScope open = discarded.beginJoinedTransaction();
        return new WeakReference<>(open);
    }
}
