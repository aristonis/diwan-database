package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.query.QueryCursor;
import org.junit.jupiter.api.Test;

/** A root with only a write driver behaves as it always did: every entry kind runs on that one driver. */
class ReadWriteNoReadSideTest {

    private static final String SELECT = "select * from t";

    private final FakeDriver driver = new FakeDriver().returns(SELECT, Arrays.asList(FakeDriver.row("id", 7)));

    private Connection connection() {
        return Connection.builder().name("main").driver(driver).build();
    }

    @Test
    void selectRunsOnTheOnlyDriver() {
        List<Map<String, Object>> rows = connection().select(SELECT);

        assertEquals(Arrays.asList(FakeDriver.row("id", 7)), rows);
        assertEquals(Arrays.asList("open", "query " + SELECT + " []", "close"), driver.calls());
    }

    @Test
    void selectOneRunsOnTheOnlyDriver() {
        Map<String, Object> row = connection().selectOne(SELECT).orElseThrow(AssertionError::new);

        assertEquals(FakeDriver.row("id", 7), row);
        assertEquals(Arrays.asList("open", "query " + SELECT + " []", "close"), driver.calls());
    }

    @Test
    void scalarRunsOnTheOnlyDriver() {
        Object value = connection().scalar(SELECT).orElseThrow(AssertionError::new);

        assertEquals(7, value);
        assertEquals(Arrays.asList("open", "query " + SELECT + " []", "close"), driver.calls());
    }

    @Test
    void cursorRunsOnTheOnlyDriver() {
        try (QueryCursor<Map<String, Object>> cursor = connection().cursor(SELECT)) {
            for (Map<String, Object> row : cursor) {
                assertEquals(7, row.get("id"));
            }
        }

        assertEquals(Arrays.asList("open", "cursor " + SELECT + " []", "cursorClose", "close"), driver.calls());
    }

    @Test
    void insertRunsOnTheOnlyDriver() {
        connection().insert("insert into t values (1)");

        assertEquals(Arrays.asList("open", "execute insert into t values (1) []", "close"), driver.calls());
    }

    @Test
    void transactionWithASelectRunsOnOneSessionOfTheOnlyDriver() {
        connection().transaction(tx -> tx.select(SELECT));

        assertEquals(Arrays.asList("open", "begin", "query " + SELECT + " []", "commit", "close"), driver.calls());
    }

    @Test
    void sessionWithASelectRunsOnOneSessionOfTheOnlyDriver() {
        connection().session(session -> session.select(SELECT));

        assertEquals(Arrays.asList("open", "query " + SELECT + " []", "close"), driver.calls());
    }

    @Test
    void selectThatLosesItsConnectionOnceRunsAgainOnANewSessionOfTheOnlyDriver() {
        driver.failsOnce(SELECT, FakeDriver.failure("08006", DriverFailureKind.CONNECTION_LOST));

        List<Map<String, Object>> rows = connection().select(SELECT);

        assertEquals(Arrays.asList(FakeDriver.row("id", 7)), rows);
        assertEquals(Arrays.asList("open", "query " + SELECT + " []", "discard", "open", "query " + SELECT + " []",
                "close"), driver.calls());
    }
}
