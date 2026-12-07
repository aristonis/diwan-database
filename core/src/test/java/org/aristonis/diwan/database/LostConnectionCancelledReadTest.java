package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.stream.Collectors;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.QueryException;
import org.junit.jupiter.api.Test;

/** A cancelled statement on a read: never retried, and its session is closed rather than discarded. */
class LostConnectionCancelledReadTest {

    private static final String SQL = "select * from t where id = ?";

    private final FakeDriver driver = new FakeDriver();

    private Connection connection() {
        return Connection.builder().name("main").driver(driver).build();
    }

    private long count(String entry) {
        return driver.calls().stream().filter(entry::equals).count();
    }

    private long runs(String sql) {
        return driver.calls().stream().filter(c -> c.contains(sql)).collect(Collectors.toList()).size();
    }

    @Test
    void aCancelledSelectIsNotRetried() {
        driver.failsOnce(SQL, FakeDriver.failure("57014", DriverFailureKind.CANCELLED));

        assertThrows(QueryException.class, () -> connection().select(SQL, 7));

        assertEquals(1, driver.sessionsOpened());
        assertEquals(1, runs(SQL));
    }

    @Test
    void aCancelledSelectClosesItsSessionAndDoesNotDiscardIt() {
        driver.failsOnce(SQL, FakeDriver.failure("57014", DriverFailureKind.CANCELLED));

        assertThrows(QueryException.class, () -> connection().select(SQL, 7));

        assertEquals(1, count("close"));
        assertEquals(0, count("discard"));
        assertEquals(0, driver.openSessions());
    }

    @Test
    void aLaterReadAfterACancelledSelectReusesTheClosedSession() {
        driver.reusesClosedSessions()
                .returns(SQL, Arrays.asList(FakeDriver.row("id", 7)))
                .failsOnce(SQL, FakeDriver.failure("57014", DriverFailureKind.CANCELLED));
        Connection db = connection();

        assertThrows(QueryException.class, () -> db.select(SQL, 7));
        Rows rows = db.select(SQL, 7);

        assertEquals(Arrays.asList(FakeDriver.row("id", 7)), rows.toMaps());
        assertEquals(2, count("close"));
        assertFalse(driver.calls().contains("discard"));
        assertEquals(0, driver.openSessions());
    }
}
