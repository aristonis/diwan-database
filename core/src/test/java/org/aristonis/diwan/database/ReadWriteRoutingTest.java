package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.query.QueryCursor;
import org.junit.jupiter.api.Test;

class ReadWriteRoutingTest {

    private static final String SELECT = "select * from t";
    private static final String WITH = "with x as (select 1) select * from x";
    private static final List<Map<String, Object>> ROWS = Arrays.asList(FakeDriver.row("id", 1));

    private final FakeDriver write = new FakeDriver();
    private final FakeDriver read = new FakeDriver();

    private Connection connection() {
        return Connection.builder().name("main").driver(write).readDriver(read).build();
    }

    private static DriverException lost() {
        return FakeDriver.failure("08006", DriverFailureKind.CONNECTION_LOST);
    }

    private void assertRoutedTo(FakeDriver expected, FakeDriver other, Consumer<Connection> statement, String label) {
        statement.accept(connection());

        assertEquals(1, expected.sessionsOpened(), label);
        assertEquals(0, other.sessionsOpened(), label);
    }

    @Test
    void firstSelectOpensOneSessionOnTheReadDriverOnly() {
        read.returns(SELECT, ROWS);

        List<Map<String, Object>> rows = connection().select(SELECT);

        assertEquals(ROWS, rows);
        assertEquals(1, read.sessionsOpened());
        assertEquals(0, write.sessionsOpened());
        assertTrue(write.calls().isEmpty());
    }

    @Test
    void selectRoutesToTheReadDriver() {
        assertRoutedTo(read, write, c -> c.select(SELECT), "select");
    }

    @Test
    void selectOneRoutesToTheReadDriver() {
        assertRoutedTo(read, write, c -> c.selectOne(SELECT), "selectOne");
    }

    @Test
    void scalarRoutesToTheReadDriver() {
        assertRoutedTo(read, write, c -> c.scalar(SELECT), "scalar");
    }

    @Test
    void cursorRoutesToTheReadDriver() {
        assertRoutedTo(read, write, c -> c.cursor(SELECT).close(), "cursor");
    }

    @Test
    void insertRoutesToTheWriteDriver() {
        assertRoutedTo(write, read, c -> c.insert("insert into t values (1)"), "insert");
    }

    @Test
    void updateRoutesToTheWriteDriver() {
        assertRoutedTo(write, read, c -> c.update("update t set a = 1"), "update");
    }

    @Test
    void deleteRoutesToTheWriteDriver() {
        assertRoutedTo(write, read, c -> c.delete("delete from t"), "delete");
    }

    @Test
    void statementRoutesToTheWriteDriver() {
        assertRoutedTo(write, read, c -> c.statement("create table t (a int)"), "statement");
    }

    @Test
    void affectingStatementRoutesToTheWriteDriver() {
        assertRoutedTo(write, read, c -> c.affectingStatement("update t set a = 1"), "affectingStatement");
    }

    @Test
    void unpreparedRoutesToTheWriteDriver() {
        assertRoutedTo(write, read, c -> c.unprepared("create table t (a int)"), "unprepared");
    }

    @Test
    void selectStartingWithWithRoutesToTheWriteDriver() {
        assertRoutedTo(write, read, c -> c.select(WITH), "with");
    }

    @Test
    void pragmaStatementRoutesToTheWriteDriver() {
        assertRoutedTo(write, read, c -> c.select("pragma foo"), "pragma");
    }

    @Test
    void cursorOutsideAScopeReturnsItsReadSessionWhenClosedEarly() {
        read.returns(SELECT, ROWS);

        QueryCursor<Map<String, Object>> cursor = connection().cursor(SELECT);
        assertEquals(1, read.openSessions());
        cursor.close();

        assertEquals(0, read.openSessions());
        assertEquals(0, read.openCursors());
        assertEquals(0, write.sessionsOpened());
    }

    @Test
    void cursorOutsideAScopeReturnsItsReadSessionAtTheEndOfTheRows() {
        read.returns(SELECT, ROWS);

        try (QueryCursor<Map<String, Object>> cursor = connection().cursor(SELECT)) {
            Iterator<Map<String, Object>> rows = cursor.iterator();
            assertEquals(FakeDriver.row("id", 1), rows.next());
            assertFalse(rows.hasNext());
        }

        assertEquals(0, read.openSessions());
        assertEquals(0, read.openCursors());
        assertEquals(0, write.sessionsOpened());
    }

    @Test
    void selectThatLosesItsReadConnectionRunsAgainOnTheReadSideOnly() {
        read.returns(SELECT, ROWS).failsOnce(SELECT, FakeDriver.failure("08006", DriverFailureKind.CONNECTION_LOST));

        List<Map<String, Object>> rows = connection().select(SELECT);

        assertEquals(ROWS, rows);
        assertEquals(Arrays.asList("open", "query " + SELECT + " []", "discard",
                "open", "query " + SELECT + " []", "close"), read.calls());
        assertTrue(write.calls().isEmpty());
    }

    @Test
    void failureToOpenTheReadSessionThrowsAfterOneAttemptWithoutFallingBackToWrite() {
        read.failsToOpen(lost());
        Connection connection = connection();

        QueryException thrown = assertThrows(QueryException.class, () -> connection.select(SELECT));

        assertEquals(Arrays.asList("open"), read.calls());
        assertTrue(write.calls().isEmpty());
        assertEquals(0, thrown.getSuppressed().length);
    }

    @Test
    void withStatementThatLosesItsWriteConnectionIsNotRetried() {
        write.returns(WITH, ROWS).failsOnce(WITH, lost());
        Connection connection = connection();

        assertThrows(QueryException.class, () -> connection.select(WITH));

        assertEquals(1, write.sessionsOpened());
        assertEquals(1, write.calls().stream().filter(c -> c.startsWith("query ")).count());
        assertTrue(read.calls().isEmpty());
    }
}
