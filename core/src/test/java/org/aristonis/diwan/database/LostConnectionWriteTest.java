package org.aristonis.diwan.database;

import static org.aristonis.diwan.database.FakeDriver.failure;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.function.Consumer;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.junit.jupiter.api.Test;

/** A lost connection never re-runs a write or a read that is not a plain SELECT. */
class LostConnectionWriteTest {

    private static final String WRITE_SQL = "insert into t (a) values (1)";

    private final FakeDriver driver = new FakeDriver();

    private Connection connection() {
        return Connection.builder().name("main").driver(driver).build();
    }

    private static boolean carriesConnectionLost(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof DriverException de && de.kinds().contains(DriverFailureKind.CONNECTION_LOST)) {
                return true;
            }
        }
        return false;
    }

    private long runsOf(String sql) {
        return driver.calls().stream().filter(c -> c.contains(sql)).count();
    }

    private void assertWriteNotRetried(Consumer<Connection> write) {
        driver.failsOnce(WRITE_SQL, failure("08006", DriverFailureKind.CONNECTION_LOST));
        Connection db = connection();

        QueryException error = assertThrows(QueryException.class, () -> write.accept(db));

        assertTrue(carriesConnectionLost(error), String.valueOf(error.getCause()));
        assertEquals(1, runsOf(WRITE_SQL), driver.calls().toString());
        assertEquals(1, driver.sessionsOpened());
        assertTrue(driver.calls().contains("discard"), driver.calls().toString());
        assertFalse(driver.calls().contains("close"), driver.calls().toString());
    }

    private void assertReadNotRetried(String sql, Consumer<Connection> read) {
        driver.failsOnce(sql, failure("08006", DriverFailureKind.CONNECTION_LOST));
        Connection db = connection();

        assertThrows(QueryException.class, () -> read.accept(db));

        assertEquals(1, runsOf(sql), driver.calls().toString());
        assertEquals(1, driver.sessionsOpened());
    }

    @Test
    void anInsertThatLosesTheConnectionIsRunOnceAndTheSessionDiscarded() {
        assertWriteNotRetried(db -> db.insert(WRITE_SQL));
    }

    @Test
    void anUpdateThatLosesTheConnectionIsRunOnceAndTheSessionDiscarded() {
        assertWriteNotRetried(db -> db.update(WRITE_SQL));
    }

    @Test
    void aDeleteThatLosesTheConnectionIsRunOnceAndTheSessionDiscarded() {
        assertWriteNotRetried(db -> db.delete(WRITE_SQL));
    }

    @Test
    void aStatementThatLosesTheConnectionIsRunOnceAndTheSessionDiscarded() {
        assertWriteNotRetried(db -> db.statement(WRITE_SQL));
    }

    @Test
    void anAffectingStatementThatLosesTheConnectionIsRunOnceAndTheSessionDiscarded() {
        assertWriteNotRetried(db -> db.affectingStatement(WRITE_SQL));
    }

    @Test
    void anUnpreparedStatementThatLosesTheConnectionIsRunOnceAndTheSessionDiscarded() {
        assertWriteNotRetried(db -> db.unprepared(WRITE_SQL));
    }

    @Test
    void aSelectOfAnInsertWithReturningIsNotRetried() {
        assertReadNotRetried("insert into t (a) values (1) returning id", db ->
                db.select("insert into t (a) values (1) returning id"));
    }

    @Test
    void aSelectOneOfAnInsertWithReturningIsNotRetried() {
        assertReadNotRetried("insert into t (a) values (1) returning id", db ->
                db.selectOne("insert into t (a) values (1) returning id"));
    }

    @Test
    void aSelectOfACommonTableExpressionIsNotRetried() {
        assertReadNotRetried("with x as (select 1) select * from x", db ->
                db.select("with x as (select 1) select * from x"));
    }

    @Test
    void aSelectBehindAnUnclosedCommentIsNotRetried() {
        assertReadNotRetried("/* never closed select 1", db -> db.select("/* never closed select 1"));
    }

    @Test
    void aSelectFollowedByAnotherStatementIsNotRetried() {
        assertReadNotRetried("select 1; insert into t (a) values (1)", db ->
                db.select("select 1; insert into t (a) values (1)"));
    }
}
