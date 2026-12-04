package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.query.QueryCursor;
import org.junit.jupiter.api.Test;

/** What a retried read after a lost connection reports to listeners and the query log. */
class LostConnectionEventsTest {

    private static final String SELECT = "select * from t";
    private static final String CONNECTION_LOST_STATE = "08006";

    private final FakeDriver driver = new FakeDriver();
    private final RecordingListener listener = new RecordingListener();

    private static DriverException connectionLost() {
        return FakeDriver.failure(CONNECTION_LOST_STATE, DriverFailureKind.CONNECTION_LOST);
    }

    private Connection connectionWithListener() {
        return Connection.builder().name("main").driver(driver).listener(listener).build();
    }

    @Test
    void reportsOnlyTheSuccessfulRetryOfAFailedSelectAndLogsItOnce() {
        driver.failsOnce(SELECT, connectionLost());
        driver.returns(SELECT, List.of(FakeDriver.row("a", 1)));
        Connection db = connectionWithListener();
        db.events().enableQueryLog();

        db.select(SELECT);

        assertEquals(1, listener.executed().size(), listener.executed().toString());
        assertTrue(listener.failed().isEmpty(), listener.failed().toString());
        assertEquals(1, db.events().getQueryLog().size());
    }

    @Test
    void reportsOnlyTheFinalFailureWhenTheRetryAlsoLosesTheConnection() {
        driver.failsTimes(SELECT, connectionLost(), 2);
        Connection db = connectionWithListener();

        assertThrows(QueryException.class, () -> db.select(SELECT));

        assertEquals(1, listener.failed().size(), listener.failed().toString());
        assertTrue(listener.executed().isEmpty(), listener.executed().toString());
    }

    @Test
    void reportsOneExecutedEventForACursorWhoseOpenWasRetried() {
        driver.failsOnce(SELECT, connectionLost());
        driver.returns(SELECT, List.of(FakeDriver.row("a", 1)));
        Connection db = connectionWithListener();

        QueryCursor<Map<String, Object>> cursor = db.cursor(SELECT);
        cursor.close();

        assertEquals(1, listener.executed().size(), listener.executed().toString());
        assertEquals(QueryKind.CURSOR, listener.executed().get(0).kind());
    }

    @Test
    void returnsTheRowsOfARetriedSelectWhenNoListenerOrLogIsRegistered() {
        driver.failsOnce(SELECT, connectionLost());
        driver.returns(SELECT, List.of(FakeDriver.row("a", 1)));
        Connection db = Connection.builder().name("main").driver(driver).build();

        List<Map<String, Object>> rows = db.select(SELECT);

        assertEquals(List.of(FakeDriver.row("a", 1)), rows);
    }
}
