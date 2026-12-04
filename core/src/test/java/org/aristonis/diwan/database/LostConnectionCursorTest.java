package org.aristonis.diwan.database;

import static org.aristonis.diwan.database.FakeDriver.failure;
import static org.aristonis.diwan.database.FakeDriver.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.query.QueryCursor;
import org.junit.jupiter.api.Test;

class LostConnectionCursorTest {

    private static final String SELECT = "select * from t";
    private static final String WITH = "with x as (select 1) select * from x";

    private final FakeDriver driver = new FakeDriver()
            .returns(SELECT, Arrays.asList(row("id", 1L), row("id", 2L), row("id", 3L)))
            .returns(WITH, Arrays.asList(row("id", 1L)));

    private Connection connection() {
        return Connection.builder().name("main").driver(driver).build();
    }

    private static DriverException lost() {
        return failure("08006", DriverFailureKind.CONNECTION_LOST);
    }

    private static List<Object> ids(QueryCursor<Map<String, Object>> cursor) {
        List<Object> ids = new ArrayList<>();
        for (Map<String, Object> row : cursor) {
            ids.add(row.get("id"));
        }
        return ids;
    }

    @Test
    void aCursorWhoseOpenLosesTheConnectionOpensAgainOnANewSessionAndReadsAllRows() {
        driver.failsOnce(SELECT, lost());

        List<Object> ids;
        try (QueryCursor<Map<String, Object>> cursor = connection().cursor(SELECT)) {
            ids = ids(cursor);
        }

        assertEquals(Arrays.asList(1L, 2L, 3L), ids);
        assertEquals(2, driver.sessionsOpened());
        assertTrue(driver.calls().contains("discard"));
    }

    @Test
    void aCursorThatLosesTheConnectionWhileReadingIsNeverReopened() {
        driver.cursorFailsAtRow(1, lost());
        Iterator<Map<String, Object>> rows = connection().cursor(SELECT).iterator();
        rows.next();

        assertThrows(QueryException.class, rows::next);

        assertEquals(1, driver.sessionsOpened());
    }

    @Test
    void aCursorOverNonSelectSqlIsNotReopenedAfterALostConnection() {
        driver.failsOnce(WITH, lost());

        assertThrows(QueryException.class, () -> connection().cursor(WITH));

        assertEquals(1, driver.sessionsOpened());
    }

    @Test
    void aCursorThatOpensFirstTimeUsesOneSessionAndNeverDiscards() {
        try (QueryCursor<Map<String, Object>> cursor = connection().cursor(SELECT)) {
            assertEquals(Arrays.asList(1L, 2L, 3L), ids(cursor));
        }

        assertEquals(1, driver.sessionsOpened());
        assertFalse(driver.calls().contains("discard"));
    }
}
