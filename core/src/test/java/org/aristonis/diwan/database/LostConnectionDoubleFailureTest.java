package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.junit.jupiter.api.Test;

/** Repeated losses, failing discards, unsafe loss kinds and drivers that hand closed sessions out again. */
class LostConnectionDoubleFailureTest {

    private static final String SQL = "select * from t where id = ?";
    private static final String WRITE_SQL = "insert into t (id) values (?)";

    private final FakeDriver driver = new FakeDriver();

    private Connection connection() {
        return Connection.builder().name("main").driver(driver).build();
    }

    private static DriverException lost() {
        return FakeDriver.failure("08006", DriverFailureKind.CONNECTION_LOST);
    }

    private long count(String entry) {
        return driver.calls().stream().filter(entry::equals).count();
    }

    private long runs(String sql) {
        return driver.calls().stream().filter(c -> c.contains(sql)).collect(Collectors.toList()).size();
    }

    @Test
    void aSecondLossThrowsAfterTwoSessionsAndKeepsTheFirstFailureAsSuppressed() {
        driver.failsTimes(SQL, lost(), 2);

        QueryException error = assertThrows(QueryException.class, () -> connection().select(SQL, 7));

        assertEquals(2, driver.sessionsOpened());
        assertEquals(2, count("discard"));
        assertEquals(2, runs(SQL));
        assertEquals(1, error.getSuppressed().length);
        assertInstanceOf(QueryException.class, error.getSuppressed()[0]);
    }

    @Test
    void aFailingDiscardDoesNotStopTheRetry() {
        driver.returns(SQL, Arrays.asList(FakeDriver.row("id", 7)))
                .failsOnce(SQL, lost())
                .failsToDiscard(new IllegalStateException("discard failed"));

        List<Map<String, Object>> rows = connection().select(SQL, 7);

        assertEquals(Arrays.asList(FakeDriver.row("id", 7)), rows);
        assertEquals(2, driver.sessionsOpened());
        assertEquals(1, count("discard"));
    }

    @Test
    void aLossThatMayHaveCommittedIsNotRetried() {
        driver.failsOnce(SQL, FakeDriver.failure("08006",
                DriverFailureKind.CONNECTION_LOST, DriverFailureKind.COMMIT_OUTCOME_UNKNOWN));

        assertThrows(QueryException.class, () -> connection().select(SQL, 7));

        assertEquals(1, driver.sessionsOpened());
        assertEquals(1, runs(SQL));
    }

    @Test
    void aLossWithTheUnknownCompletionStateIsNotRetried() {
        driver.failsOnce(SQL, FakeDriver.failure("08007", DriverFailureKind.CONNECTION_LOST));

        assertThrows(QueryException.class, () -> connection().select(SQL, 7));

        assertEquals(1, driver.sessionsOpened());
        assertEquals(1, runs(SQL));
    }

    @Test
    void aRetryNeverGetsTheDeadSessionBackFromAPoolThatReusesClosedSessions() {
        driver.reusesClosedSessions()
                .returns(SQL, Arrays.asList(FakeDriver.row("id", 7)))
                .failsOnce(SQL, lost());

        List<Map<String, Object>> rows = connection().select(SQL, 7);

        assertEquals(Arrays.asList(FakeDriver.row("id", 7)), rows);
        assertEquals(1, count("discard"));
        assertEquals(2, runs(SQL));
    }

    @Test
    void aNonLossFailureClosesTheSessionAndALaterReadReusesIt() {
        driver.reusesClosedSessions()
                .returns(SQL, Arrays.asList(FakeDriver.row("id", 7)))
                .failsOnce(WRITE_SQL, FakeDriver.failure("23505", DriverFailureKind.UNIQUE_VIOLATION));
        Connection db = connection();

        assertThrows(QueryException.class, () -> db.insert(WRITE_SQL, 7));
        List<Map<String, Object>> rows = db.select(SQL, 7);

        assertEquals(Arrays.asList(FakeDriver.row("id", 7)), rows);
        assertEquals(2, count("close"));
        assertFalse(driver.calls().contains("discard"));
        assertTrue(driver.openSessions() == 0);
    }
}
