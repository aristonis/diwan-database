package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.MultipleColumnsSelectedException;
import org.junit.jupiter.api.Test;

class LostConnectionReadRetryTest {

    private static final String SQL = "select * from t where id = ?";

    private final FakeDriver driver = new FakeDriver();

    private Connection connection() {
        return Connection.builder().name("main").driver(driver).build();
    }

    private static DriverException lost() {
        return FakeDriver.failure("08006", DriverFailureKind.CONNECTION_LOST);
    }

    private List<String> statementCalls(String sql) {
        return driver.calls().stream().filter(c -> c.contains(sql)).collect(Collectors.toList());
    }

    private void assertRetriedOnNewSession(String sql) {
        assertEquals(2, driver.sessionsOpened());
        List<String> calls = driver.calls();
        assertEquals(1, calls.stream().filter("discard"::equals).count());
        assertTrue(calls.indexOf("discard") < calls.lastIndexOf("open"));
        List<String> runs = statementCalls(sql);
        assertEquals(2, runs.size());
        assertEquals(runs.get(0), runs.get(1));
    }

    private void assertNotRetried() {
        assertEquals(1, driver.sessionsOpened());
        assertFalse(driver.calls().contains("discard"));
    }

    @Test
    void selectRunsAgainOnANewSessionAfterALostConnection() {
        driver.returns(SQL, Arrays.asList(FakeDriver.row("id", 7))).failsOnce(SQL, lost());

        List<Map<String, Object>> rows = connection().select(SQL, 7);

        assertEquals(Arrays.asList(FakeDriver.row("id", 7)), rows);
        assertRetriedOnNewSession(SQL);
        assertTrue(statementCalls(SQL).get(0).contains("[7]"));
    }

    @Test
    void selectOneRunsAgainOnANewSessionAfterALostConnection() {
        driver.returns(SQL, Arrays.asList(FakeDriver.row("id", 7))).failsOnce(SQL, lost());

        Map<String, Object> row = connection().selectOne(SQL, 7).orElseThrow(AssertionError::new);

        assertEquals(FakeDriver.row("id", 7), row);
        assertRetriedOnNewSession(SQL);
        assertTrue(statementCalls(SQL).get(0).contains("[7]"));
    }

    @Test
    void scalarRunsAgainOnANewSessionAfterALostConnection() {
        driver.returns(SQL, Arrays.asList(FakeDriver.row("id", 7))).failsOnce(SQL, lost());

        Object value = connection().scalar(SQL, 7).orElseThrow(AssertionError::new);

        assertEquals(7, value);
        assertRetriedOnNewSession(SQL);
        assertTrue(statementCalls(SQL).get(0).contains("[7]"));
    }

    @Test
    void selectOpensOneSessionAndNeverDiscardsWhenItSucceedsFirst() {
        driver.returns(SQL, Arrays.asList(FakeDriver.row("id", 7)));

        connection().select(SQL, 7);

        assertNotRetried();
    }

    @Test
    void selectOneOpensOneSessionAndNeverDiscardsWhenItSucceedsFirst() {
        driver.returns(SQL, Arrays.asList(FakeDriver.row("id", 7)));

        connection().selectOne(SQL, 7);

        assertNotRetried();
    }

    @Test
    void scalarOpensOneSessionAndNeverDiscardsWhenItSucceedsFirst() {
        driver.returns(SQL, Arrays.asList(FakeDriver.row("id", 7)));

        connection().scalar(SQL, 7);

        assertNotRetried();
    }

    @Test
    void retriesEveryStatementThatStartsWithSelectAfterWhitespaceCommentsOrParenthesis() {
        List<String> statements = new ArrayList<>(Arrays.asList(
                "  select 1",
                "-- note\nselect 1",
                "/* note */ select 1",
                "SeLeCt 1",
                "(select 1)",
                "select setval('s', 5)"));
        for (String sql : statements) {
            FakeDriver local = new FakeDriver().returns(sql, Arrays.asList(FakeDriver.row("v", 1)))
                    .failsOnce(sql, lost());

            List<Map<String, Object>> rows = Connection.builder().name("main").driver(local).build().select(sql);

            assertEquals(1, rows.size(), sql);
            assertEquals(2, local.sessionsOpened(), sql);
            assertTrue(local.calls().contains("discard"), sql);
        }
    }

    @Test
    void retriesALostStateThatCarriesNoFailureKindAndDiscardsTheFirstSession() {
        driver.returns(SQL, Arrays.asList(FakeDriver.row("id", 7))).failsOnce(SQL, FakeDriver.failure("57P05"));

        List<Map<String, Object>> rows = connection().select(SQL, 7);

        assertEquals(1, rows.size());
        assertRetriedOnNewSession(SQL);
        assertFalse(driver.calls().subList(0, driver.calls().indexOf("discard")).contains("close"));
    }

    @Test
    void scalarOnARetriedResultWithTwoColumnsStillThrowsMultipleColumnsSelected() {
        driver.returns(SQL, Arrays.asList(FakeDriver.row("a", 1, "b", 2))).failsOnce(SQL, lost());

        assertThrows(MultipleColumnsSelectedException.class, () -> connection().scalar(SQL, 7));
        assertEquals(2, driver.sessionsOpened());
    }
}
