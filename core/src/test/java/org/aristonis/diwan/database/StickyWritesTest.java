package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.junit.jupiter.api.Test;

class StickyWritesTest {

    private static final String SELECT = "select * from t";
    private static final String UPDATE = "update t set a = 1";
    private static final String INSERT = "insert into t(a) values (?)";
    private static final String INSERT_RETURNING = "insert into t(a) values (?) returning id";

    private final FakeDriver write = new FakeDriver();
    private final FakeDriver read = new FakeDriver();

    private Connection splitRoot() {
        return Connection.builder().name("main").driver(write).readDriver(read).build();
    }

    private static long count(FakeDriver driver, String sql) {
        return driver.calls().stream().filter(call -> call.contains(sql)).count();
    }

    @Test
    void sendsReadsToTheWriteSideOnceAWriteHappenedInTheScope() {
        Connection root = splitRoot();

        root.stickyWrites(c -> {
            c.select(SELECT);
            assertEquals(1, count(read, SELECT));
            assertEquals(0, count(write, SELECT));
            c.affectingStatement(UPDATE);
            c.select(SELECT);
            c.select(SELECT);
            return null;
        });

        assertEquals(1, count(read, SELECT));
        assertEquals(2, count(write, SELECT));
        assertEquals(1, count(write, UPDATE));
    }

    @Test
    void returnsReadsToTheReadSideAfterTheScopeEnds() {
        Connection root = splitRoot();
        root.stickyWrites(c -> c.affectingStatement(UPDATE));

        root.select(SELECT);

        assertEquals(1, count(read, SELECT));
        assertEquals(0, count(write, SELECT));
    }

    @Test
    void passesTheRootItWasCalledOnToTheCallback() {
        Connection root = splitRoot();
        AtomicReference<Connection> seen = new AtomicReference<>();

        root.stickyWrites(c -> {
            seen.set(c);
            return null;
        });

        assertSame(root, seen.get());
    }

    @Test
    void keepsReadsOnTheReadSideWhenTheWriteFailed() {
        Connection root = splitRoot();
        write.failsOnce(INSERT, FakeDriver.failure("23505", DriverFailureKind.UNIQUE_VIOLATION));

        root.stickyWrites(c -> {
            assertThrows(RuntimeException.class, () -> c.insert(INSERT, 1));
            c.select(SELECT);
            return null;
        });

        assertEquals(1, count(read, SELECT));
        assertEquals(0, count(write, SELECT));
    }

    @Test
    void marksOnALaterSuccessfulWriteAfterAFailedOne() {
        Connection root = splitRoot();
        write.failsOnce(INSERT, FakeDriver.failure("23505", DriverFailureKind.UNIQUE_VIOLATION));

        root.stickyWrites(c -> {
            assertThrows(RuntimeException.class, () -> c.insert(INSERT, 1));
            c.insert(INSERT, 2);
            c.select(SELECT);
            return null;
        });

        assertEquals(0, count(read, SELECT));
        assertEquals(1, count(write, SELECT));
    }

    @Test
    void marksWhenAnInsertReturningRowsRunsThroughSelectOne() {
        Connection root = splitRoot();
        write.returns(INSERT_RETURNING, List.of(FakeDriver.row("id", 7)));

        root.stickyWrites(c -> {
            c.selectOne(INSERT_RETURNING, 1);
            c.select(SELECT);
            return null;
        });

        assertEquals(1, count(write, INSERT_RETURNING));
        assertEquals(1, count(write, SELECT));
        assertEquals(0, count(read, SELECT));
    }

    @Test
    void marksWhenATransactionWithAWriteCommits() {
        Connection root = splitRoot();

        root.stickyWrites(c -> {
            c.transaction(tx -> tx.affectingStatement(UPDATE));
            c.select(SELECT);
            return null;
        });

        assertTrue(write.calls().contains("commit"));
        assertEquals(1, count(write, SELECT));
        assertEquals(0, count(read, SELECT));
    }

    @Test
    void staysMarkedWhenATransactionWithAWriteRollsBack() {
        Connection root = splitRoot();

        root.stickyWrites(c -> {
            assertThrows(IllegalStateException.class, () -> c.transaction(tx -> {
                tx.affectingStatement(UPDATE);
                throw new IllegalStateException("boom");
            }));
            c.select(SELECT);
            return null;
        });

        assertTrue(write.calls().contains("rollback"));
        assertEquals(1, count(write, SELECT));
        assertEquals(0, count(read, SELECT));
    }

    @Test
    void recordsTheSameStatementsInPretendAsWithoutAReadSide() {
        Connection plain = Connection.builder().name("main").driver(new FakeDriver()).build();
        Connection root = splitRoot();

        List<LoggedQuery> expected = plain.pretend(p -> p.update(UPDATE));
        List<LoggedQuery> actual = root.pretend(p -> p.stickyWrites(c -> {
            c.update(UPDATE);
            return null;
        }));

        assertEquals(expected, actual);
        assertTrue(write.calls().isEmpty());
        assertTrue(read.calls().isEmpty());
    }

    @Test
    void doesNotMarkTheScopeWhenAWriteOnlyHappenedInPretend() {
        Connection root = splitRoot();

        root.stickyWrites(c -> {
            c.pretend(p -> p.update(UPDATE));
            c.select(SELECT);
            return null;
        });

        assertEquals(1, count(read, SELECT));
        assertEquals(0, count(write, SELECT));
    }

    @Test
    void propagatesTheCallbackExceptionAsTheSameInstance() {
        Connection root = splitRoot();
        IllegalStateException failure = new IllegalStateException("boom");

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> root.stickyWrites(c -> {
            c.affectingStatement(UPDATE);
            throw failure;
        }));

        assertSame(failure, thrown);
    }

    @Test
    void readsFromTheReadSideAfterTheCallbackThrew() {
        Connection root = splitRoot();
        assertThrows(IllegalStateException.class, () -> root.stickyWrites(c -> {
            c.affectingStatement(UPDATE);
            throw new IllegalStateException("boom");
        }));

        root.select(SELECT);

        assertEquals(1, count(read, SELECT));
        assertEquals(0, count(write, SELECT));
    }

    @Test
    void keepsTheOuterScopeStickyAfterAnInnerScopeEnds() {
        Connection root = splitRoot();

        root.stickyWrites(outer -> {
            outer.stickyWrites(inner -> inner.select(SELECT));
            assertEquals(1, count(read, SELECT));
            outer.affectingStatement(UPDATE);
            outer.select(SELECT);
            return null;
        });

        assertEquals(1, count(read, SELECT));
        assertEquals(1, count(write, SELECT));
    }

    @Test
    void returnsTheCallbackValueAndOpensOnlyTheWriteSideWithoutAReadSide() {
        Connection plain = Connection.builder().name("main").driver(write).build();

        String result = plain.stickyWrites(c -> {
            c.select(SELECT);
            return "done";
        });

        assertEquals("done", result);
        assertEquals(1, write.sessionsOpened());
        assertEquals(0, read.sessionsOpened());
    }

    @Test
    void justRunsTheCallbackOnTheTransactionConnection() {
        Connection root = splitRoot();
        AtomicReference<Connection> inside = new AtomicReference<>();

        String result = root.transaction(tx -> {
            return tx.stickyWrites(c -> {
                inside.set(c);
                return "ran";
            });
        });

        assertEquals("ran", result);
        assertFalse(inside.get() == null);
        assertEquals(0, read.sessionsOpened());
    }
}
