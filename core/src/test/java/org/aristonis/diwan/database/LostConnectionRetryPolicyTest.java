package org.aristonis.diwan.database;

import static org.aristonis.diwan.database.FakeDriver.failure;
import static org.aristonis.diwan.database.FakeDriver.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.stream.Stream;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.query.QueryCursor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/** The lost-connection retry of a select, a cursor open and a transaction BEGIN asks the retry policy last. */
class LostConnectionRetryPolicyTest {

    private static final String SELECT_SQL = "select * from t";
    private static final String WRITE_SQL = "insert into t (a) values (1)";
    private static final String SECRET = "x@y.test";
    private static final String DATABASE_TEXT = "server said Key (email)=(" + SECRET + ") is gone";
    private static final String LOST_STATE = "08006";
    private static final int VENDOR_CODE = 7;
    private static final int EXPECTED_MAX_ATTEMPTS = 2;

    /** The three places where a lost connection is retried. */
    private enum Site {
        SELECT {
            @Override
            void arm(FakeDriver driver, DriverException failure, int times) {
                driver.failsTimes(SELECT_SQL, failure, times);
            }

            @Override
            void call(Connection connection) {
                connection.select(SELECT_SQL);
            }
        },
        CURSOR {
            @Override
            void arm(FakeDriver driver, DriverException failure, int times) {
                driver.failsTimes(SELECT_SQL, failure, times);
            }

            @Override
            void call(Connection connection) {
                try (QueryCursor<Row> cursor = connection.cursor(SELECT_SQL)) {
                    for (Row ignored : cursor) {
                        assertNotNull(ignored);
                    }
                }
            }
        },
        BEGIN {
            @Override
            void arm(FakeDriver driver, DriverException failure, int times) {
                driver.failsToBeginTimes(failure, times);
            }

            @Override
            void call(Connection connection) {
                connection.transaction(tx -> tx.insert(WRITE_SQL));
            }
        };

        abstract void arm(FakeDriver driver, DriverException failure, int times);

        abstract void call(Connection connection);
    }

    /** Records every question it is asked and answers with a fixed value. */
    private static final class Recorder implements RetryPolicy {

        private final List<RetryAttempt> asked = Collections.synchronizedList(new ArrayList<RetryAttempt>());
        private final boolean answer;

        Recorder(boolean answer) {
            this.answer = answer;
        }

        @Override
        public boolean shouldRetry(RetryAttempt attempt) {
            asked.add(attempt);
            return answer;
        }
    }

    private final FakeDriver driver = new FakeDriver()
            .returns(SELECT_SQL, Arrays.asList(row("id", 1L), row("id", 2L)));

    private Connection connection(RetryPolicy policy) {
        return Connection.builder().name("main").driver(driver).retryPolicy(policy).build();
    }

    private Connection sanitizedConnection(RetryPolicy policy) {
        return Connection.builder().name("main").driver(driver).sanitizeDriverCause(true)
                .retryPolicy(policy).build();
    }

    private static DriverException lost(String state) {
        return failure(state, DriverFailureKind.CONNECTION_LOST);
    }

    private static DriverException lostWithRawCause(SQLException raw) {
        return new DriverException("driver failure " + LOST_STATE, LOST_STATE, VENDOR_CODE, DATABASE_TEXT, raw,
                EnumSet.of(DriverFailureKind.CONNECTION_LOST));
    }

    private static SQLException rawFailure() {
        return new SQLException(DATABASE_TEXT, LOST_STATE, VENDOR_CODE);
    }

    private static String printed(Throwable error) {
        StringWriter text = new StringWriter();
        error.printStackTrace(new PrintWriter(text));
        return text.toString();
    }

    private static Stream<Arguments> sitesWithStates(String... states) {
        List<Arguments> all = new ArrayList<>();
        for (Site site : Site.values()) {
            for (String state : states) {
                all.add(Arguments.of(site, state));
            }
        }
        return all.stream();
    }

    static Stream<Arguments> sitesWithStatesTheDefaultSkips() {
        return sitesWithStates("08P01", "08004");
    }

    static Stream<Arguments> sitesWithOtherLostStates() {
        return sitesWithStates("08006", "57P01");
    }

    static Stream<Arguments> sitesWithOutcomeUnknownFailures() {
        List<Arguments> all = new ArrayList<>();
        for (Site site : Site.values()) {
            all.add(Arguments.of(site, failure("08007", DriverFailureKind.CONNECTION_LOST)));
            all.add(Arguments.of(site, failure(LOST_STATE, DriverFailureKind.CONNECTION_LOST,
                    DriverFailureKind.COMMIT_OUTCOME_UNKNOWN)));
        }
        return all.stream();
    }

    private void assertRetried() {
        assertEquals(2, driver.sessionsOpened());
        assertEquals(1, Collections.frequency(driver.calls(), "discard"));
    }

    private void assertNotRetried() {
        assertEquals(1, driver.sessionsOpened());
    }

    @ParameterizedTest
    @MethodSource("sitesWithStatesTheDefaultSkips")
    void theDefaultPolicyDoesNotRetryAConnectionLostWithAStateThatMeansTheServerRefused(Site site, String state) {
        site.arm(driver, lost(state), 1);
        Connection db = Connection.builder().name("main").driver(driver).build();

        assertThrows(QueryException.class, () -> site.call(db));

        assertNotRetried();
    }

    @ParameterizedTest
    @EnumSource(Site.class)
    void theDefaultPolicyRetriesAConnectionLostWithState08006(Site site) {
        site.arm(driver, lost(LOST_STATE), 1);
        Connection db = Connection.builder().name("main").driver(driver).build();

        site.call(db);

        assertRetried();
    }

    @ParameterizedTest
    @EnumSource(Site.class)
    void aCustomPolicyRefusingState57P03StopsThatRetry(Site site) {
        RetryPolicy refuse57P03 = attempt -> !"57P03".equals(attempt.failure().sqlState().orElse(""));
        site.arm(driver, lost("57P03"), 1);

        assertThrows(QueryException.class, () -> site.call(connection(refuse57P03)));

        assertNotRetried();
    }

    @ParameterizedTest
    @MethodSource("sitesWithOtherLostStates")
    void aCustomPolicyRefusingState57P03StillRetriesOtherLostStates(Site site, String state) {
        RetryPolicy refuse57P03 = attempt -> !"57P03".equals(attempt.failure().sqlState().orElse(""));
        site.arm(driver, lost(state), 1);

        site.call(connection(refuse57P03));

        assertRetried();
    }

    @ParameterizedTest
    @EnumSource(Site.class)
    void theNeverPolicyStopsTheRetryOfALostConnection(Site site) {
        site.arm(driver, lost(LOST_STATE), 1);

        assertThrows(QueryException.class, () -> site.call(connection(RetryPolicy.NEVER)));

        assertNotRetried();
    }

    @ParameterizedTest
    @EnumSource(Site.class)
    void thePolicyReceivesTheLostConnectionAsAttemptOneOfTwoWithTheDriversState(Site site) {
        Recorder policy = new Recorder(true);
        site.arm(driver, lost("57P03"), 1);

        site.call(connection(policy));

        assertEquals(1, policy.asked.size());
        RetryAttempt attempt = policy.asked.get(0);
        assertEquals(RetryKind.LOST_CONNECTION, attempt.kind());
        assertEquals(1, attempt.attempt());
        assertEquals(EXPECTED_MAX_ATTEMPTS, attempt.maxAttempts());
        assertEquals("57P03", attempt.failure().sqlState().orElse(""));
    }

    @ParameterizedTest
    @EnumSource(Site.class)
    void thePolicyIsAskedAfterTheFailedSessionWasDiscardedAndGivenBack(Site site) {
        List<Integer> discardsSeen = new ArrayList<>();
        List<Integer> openSessionsSeen = new ArrayList<>();
        RetryPolicy inspecting = attempt -> {
            discardsSeen.add(Collections.frequency(driver.calls(), "discard"));
            openSessionsSeen.add(driver.openSessions());
            return true;
        };
        site.arm(driver, lost(LOST_STATE), 1);

        site.call(connection(inspecting));

        assertEquals(Arrays.asList(1), discardsSeen);
        assertEquals(Arrays.asList(0), openSessionsSeen);
    }

    @Test
    void aPolicyThatAlwaysSaysYesStillDoesNotRetryAWrite() {
        Recorder policy = new Recorder(true);
        driver.failsOnce(WRITE_SQL, lost(LOST_STATE));
        Connection db = connection(policy);

        assertThrows(QueryException.class, () -> db.insert(WRITE_SQL));

        assertNotRetried();
        assertTrue(policy.asked.isEmpty());
    }

    @Test
    void aPolicyThatAlwaysSaysYesStillDoesNotRetryAReadInsideATransaction() {
        Recorder policy = new Recorder(true);
        driver.failsOnce(SELECT_SQL, lost(LOST_STATE));
        Connection db = connection(policy);

        assertThrows(QueryException.class, () -> db.transaction(tx -> tx.select(SELECT_SQL)));

        assertNotRetried();
        assertTrue(policy.asked.isEmpty());
    }

    @Test
    void aPolicyThatAlwaysSaysYesStillDoesNotRetryTheBeginOfACallerOwnedTransaction() {
        Recorder policy = new Recorder(true);
        driver.insideExternalTransaction().failsToSavepoint("diwan_1", lost(LOST_STATE));
        Connection db = connection(policy);

        assertThrows(QueryException.class, () -> db.transaction(tx -> tx.insert(WRITE_SQL)));

        assertNotRetried();
        assertEquals(0, Collections.frequency(driver.calls(), "begin"));
        assertTrue(policy.asked.isEmpty());
    }

    @ParameterizedTest
    @MethodSource("sitesWithOutcomeUnknownFailures")
    void aPolicyThatAlwaysSaysYesStillDoesNotRetryAFailureThatMayHaveCommitted(Site site, DriverException unknown) {
        Recorder policy = new Recorder(true);
        site.arm(driver, unknown, 1);

        assertThrows(QueryException.class, () -> site.call(connection(policy)));

        assertNotRetried();
        assertTrue(policy.asked.isEmpty());
    }

    @ParameterizedTest
    @EnumSource(Site.class)
    void aPolicyThatAlwaysSaysYesStillDoesNotRetryASecondTimeAndIsAskedOnce(Site site) {
        Recorder policy = new Recorder(true);
        site.arm(driver, lost(LOST_STATE), 2);

        assertThrows(QueryException.class, () -> site.call(connection(policy)));

        assertEquals(2, driver.sessionsOpened());
        assertEquals(1, policy.asked.size());
    }

    @ParameterizedTest
    @EnumSource(Site.class)
    void aPolicyThatThrowsStopsTheRetryAndKeepsTheLostFailureWithThePolicyFailureSuppressed(Site site) {
        IllegalStateException broken = new IllegalStateException("policy broke");
        RetryPolicy throwing = attempt -> {
            throw broken;
        };
        site.arm(driver, lost(LOST_STATE), 1);

        QueryException error = assertThrows(QueryException.class, () -> site.call(connection(throwing)));

        assertNotRetried();
        assertTrue(error.getCause() instanceof DriverException);
        assertEquals(LOST_STATE, ((DriverException) error.getCause()).sqlState().orElse(""));
        assertTrue(Arrays.asList(error.getSuppressed()).contains(broken), Arrays.toString(error.getSuppressed()));
    }

    @ParameterizedTest
    @EnumSource(Site.class)
    void aPolicyThatThrowsUnderSanitizedCauseSuppressesASafeCopyOfItsFailure(Site site) {
        SQLException raw = rawFailure();
        IllegalStateException broken = new IllegalStateException("policy broke", raw);
        RetryPolicy throwing = attempt -> {
            throw broken;
        };
        site.arm(driver, lostWithRawCause(raw), 1);

        QueryException error = assertThrows(QueryException.class, () -> site.call(sanitizedConnection(throwing)));

        assertNotRetried();
        assertEquals(LOST_STATE, ((DriverException) error.getCause()).sqlState().orElse(""));
        List<Throwable> suppressed = Arrays.asList(error.getSuppressed());
        assertTrue(suppressed.stream().anyMatch(s -> broken.getClass().getName().equals(s.getMessage())),
                suppressed.toString());
        assertFalse(suppressed.contains(broken));
        assertFalse(printed(error).contains(SECRET));
    }

    @ParameterizedTest
    @EnumSource(Site.class)
    void thePolicyIsNeverAskedAboutAFailureThatIsNotALostConnection(Site site) {
        Recorder policy = new Recorder(true);
        site.arm(driver, failure("23505", DriverFailureKind.UNIQUE_VIOLATION), 1);

        assertThrows(QueryException.class, () -> site.call(connection(policy)));

        assertNotRetried();
        assertTrue(policy.asked.isEmpty());
    }

    @ParameterizedTest
    @EnumSource(Site.class)
    void thePolicySeesTheSanitizedCauseWhenSanitizingIsOn(Site site) {
        SQLException raw = rawFailure();
        Recorder policy = new Recorder(true);
        site.arm(driver, lostWithRawCause(raw), 1);

        site.call(sanitizedConnection(policy));

        DriverException seen = policy.asked.get(0).failure();
        assertEquals(LOST_STATE, seen.sqlState().orElse(""));
        assertNotNull(seen.getCause());
        for (Throwable link = seen.getCause(); link != null; link = link.getCause()) {
            assertNotSame(raw, link);
            assertFalse(String.valueOf(link.getMessage()).contains(SECRET));
        }
    }

    @ParameterizedTest
    @EnumSource(Site.class)
    void thePolicySeesTheDriversOwnCauseWhenSanitizingIsOff(Site site) {
        SQLException raw = rawFailure();
        Recorder policy = new Recorder(true);
        site.arm(driver, lostWithRawCause(raw), 1);

        site.call(connection(policy));

        assertSame(raw, policy.asked.get(0).failure().getCause());
    }
}
