package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.junit.jupiter.api.Test;

/** The {@code sanitizeDriverCause} option: whether the raw driver exception stays in the cause chain. */
class SanitizedDriverCauseTest {

    private static final String SECRET = "x@y.test";
    private static final String DATABASE_TEXT = "duplicate key value violates unique constraint \"u_email\" "
            + "Detail: Key (email)=(" + SECRET + ") already exists";
    private static final String SQL = "insert into users (email) values (?)";
    private static final String STATE = "23505";
    private static final int VENDOR_CODE = 7;

    private final SQLException raw = rawFailure();
    private final List<Throwable> cleanupFailures = new ArrayList<>();

    private static SQLException rawFailure() {
        SQLException first = new SQLException(DATABASE_TEXT, STATE, VENDOR_CODE);
        first.setNextException(new SQLException("second: " + DATABASE_TEXT, STATE, VENDOR_CODE));
        return first;
    }

    private static DriverException driverFailure(Throwable cause) {
        return new DriverException("driver failure " + STATE, STATE, VENDOR_CODE, DATABASE_TEXT, cause,
                EnumSet.of(DriverFailureKind.UNIQUE_VIOLATION));
    }

    private Connection connection(FakeDriver driver, boolean isSanitized) {
        return Connection.builder().name("main").driver(driver).sanitizeDriverCause(isSanitized)
                .onCleanupFailure(cleanupFailures::add).build();
    }

    private QueryException failInsert(boolean isSanitized) {
        FakeDriver driver = new FakeDriver().failsOn(SQL, driverFailure(raw));
        return assertThrows(QueryException.class, () -> connection(driver, isSanitized).insert(SQL, SECRET));
    }

    private static String printed(Throwable error) {
        StringWriter text = new StringWriter();
        error.printStackTrace(new PrintWriter(text));
        return text.toString();
    }

    private static void assertNoRawDriverException(Throwable error) {
        for (Throwable link = error; link != null; link = link.getCause()) {
            assertFalse(link instanceof SQLException && ((SQLException) link).getMessage().contains(SECRET));
            assertFalse(String.valueOf(link.getMessage()).contains(SECRET));
            if (link instanceof SQLException) {
                for (SQLException next = ((SQLException) link).getNextException(); next != null;
                        next = next.getNextException()) {
                    assertFalse(String.valueOf(next.getMessage()).contains(SECRET));
                }
            }
            for (Throwable suppressed : link.getSuppressed()) {
                assertNoRawDriverException(suppressed);
            }
        }
    }

    @Test
    void keepsTheRawDriverExceptionAsTheCauseByDefault() {
        FakeDriver driver = new FakeDriver().failsOn(SQL, driverFailure(raw));

        QueryException error = assertThrows(QueryException.class,
                () -> Connection.builder().name("main").driver(driver).build().insert(SQL, SECRET));

        assertSame(raw, error.getCause().getCause());
        assertTrue(printed(error).contains(SECRET));
    }

    @Test
    void keepsTheRawDriverExceptionWhenTheOptionIsOff() {
        QueryException error = failInsert(false);

        assertSame(raw, error.getCause().getCause());
    }

    @Test
    void leavesTheDatabaseTextOutOfTheStackTraceWhenSanitized() {
        QueryException error = failInsert(true);

        String trace = printed(error);

        assertFalse(trace.contains(SECRET));
        assertTrue(trace.contains(STATE));
    }

    @Test
    void replacesTheDriverCauseWithASafeCopyOfTheSameShape() {
        QueryException error = failInsert(true);

        Throwable copy = error.getCause().getCause();

        assertNotNull(copy);
        assertInstanceOf(SQLException.class, copy);
        assertEquals(raw.getClass().getName(), copy.getMessage());
        assertEquals(STATE, ((SQLException) copy).getSQLState());
        assertEquals(VENDOR_CODE, ((SQLException) copy).getErrorCode());
        assertEquals(raw.getStackTrace().length, copy.getStackTrace().length);
        assertEquals(raw.getStackTrace()[0], copy.getStackTrace()[0]);
    }

    @Test
    void leavesNoRawDriverExceptionInTheCauseChain() {
        QueryException error = failInsert(true);

        assertNoRawDriverException(error);
        for (Throwable link = error; link != null; link = link.getCause()) {
            assertTrue(link != raw);
        }
    }

    @Test
    void sanitizesTheNextExceptionChainOfTheCopy() {
        QueryException error = failInsert(true);

        SQLException copy = (SQLException) error.getCause().getCause();

        for (SQLException next = copy.getNextException(); next != null; next = next.getNextException()) {
            assertFalse(String.valueOf(next.getMessage()).contains(SECRET));
            assertTrue(next != raw.getNextException());
        }
    }

    @Test
    void sanitizesACauseThatIsNotAnSqlException() {
        IllegalStateException other = new IllegalStateException(DATABASE_TEXT, raw);
        FakeDriver driver = new FakeDriver().failsOn(SQL, driverFailure(other));

        QueryException error = assertThrows(QueryException.class,
                () -> connection(driver, true).insert(SQL, SECRET));

        assertFalse(printed(error).contains(SECRET));
        assertNoRawDriverException(error);
    }

    @Test
    void replacesRawDriverExceptionsAttachedAsSuppressed() {
        DriverException failure = driverFailure(raw);
        failure.addSuppressed(new SQLException("suppressed: " + DATABASE_TEXT, STATE, VENDOR_CODE));
        FakeDriver driver = new FakeDriver().failsOn(SQL, failure);

        QueryException error = assertThrows(QueryException.class,
                () -> connection(driver, true).insert(SQL, SECRET));

        assertFalse(printed(error).contains(SECRET));
        assertNoRawDriverException(error);
    }

    @Test
    void sanitizesARollbackFailureAttachedToTheOriginalFailure() {
        IllegalArgumentException original = new IllegalArgumentException("rule");
        FakeDriver driver = new FakeDriver().failsToRollback(driverFailure(raw));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> connection(driver, true).transaction(tx -> {
                    throw original;
                }));

        assertSame(original, error);
        assertFalse(printed(error).contains(SECRET));
        assertNoRawDriverException(error);
    }

    @Test
    void sanitizesWhatTheCleanupHandlerReceives() {
        FakeDriver driver = new FakeDriver().failsToClose(new IllegalStateException(DATABASE_TEXT, raw));

        assertTrue(connection(driver, true).statement("select 1"));

        assertFalse(cleanupFailures.isEmpty());
        for (Throwable problem : cleanupFailures) {
            assertFalse(printed(problem).contains(SECRET));
            assertNoRawDriverException(problem);
        }
    }

    @Test
    void keepsTheDatabaseMessageOnTheDriverException() {
        QueryException error = failInsert(true);

        DriverException failure = (DriverException) error.getCause();

        assertEquals(DATABASE_TEXT, failure.databaseMessage().orElse(null));
    }

    @Test
    void keepsTheErrorCodeAndTheKindsWhenSanitized() {
        QueryException plain = failInsert(false);
        QueryException sanitized = failInsert(true);

        DriverException plainFailure = (DriverException) plain.getCause();
        DriverException sanitizedFailure = (DriverException) sanitized.getCause();

        assertEquals(plainFailure.error().code(), sanitizedFailure.error().code());
        assertEquals(plainFailure.kinds(), sanitizedFailure.kinds());
        assertEquals(STATE, sanitizedFailure.sqlState().orElse(null));
        assertEquals(VENDOR_CODE, sanitizedFailure.vendorCode());
    }

    @Test
    void survivesSerializationWithoutTheDatabaseText() throws Exception {
        QueryException error = failInsert(true);

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(error);
        }
        QueryException copy;
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            copy = (QueryException) in.readObject();
        }

        assertFalse(new String(bytes.toByteArray(), StandardCharsets.ISO_8859_1).contains(SECRET));
        assertFalse(printed(copy).contains(SECRET));
        assertEquals(STATE, ((DriverException) copy.getCause()).sqlState().orElse(null));
    }

    private static final String LOST_STATE = "08006";
    private static final String LOST_SQL = "select * from users where id = ?";
    private static final int WALK_LIMIT = 200;

    private static List<Throwable> reachable(Throwable start) {
        List<Throwable> seen = new ArrayList<>();
        List<Throwable> pending = new ArrayList<>();
        pending.add(start);
        while (!pending.isEmpty() && seen.size() < WALK_LIMIT) {
            Throwable current = pending.remove(pending.size() - 1);
            if (current == null || seen.stream().anyMatch(known -> known == current)) {
                continue;
            }
            seen.add(current);
            pending.add(current.getCause());
            pending.addAll(List.of(current.getSuppressed()));
            if (current instanceof SQLException) {
                pending.add(((SQLException) current).getNextException());
            }
        }
        return seen;
    }

    private QueryException loseConnectionWithFailingDiscard(boolean isSanitized) {
        SQLException discardRaw = new SQLException("discard: Key (email)=(" + SECRET + ") already exists",
                STATE, VENDOR_CODE);
        FakeDriver driver = new FakeDriver()
                .failsTimes(LOST_SQL, FakeDriver.failure(LOST_STATE, DriverFailureKind.CONNECTION_LOST), 2)
                .failsToDiscard(new IllegalStateException("discard failed", discardRaw));
        return assertThrows(QueryException.class, () -> connection(driver, isSanitized).select(LOST_SQL, 7));
    }

    @Test
    void leavesNoRawDriverExceptionReachableWhenTheSessionDiscardFailsAfterALostConnection() {
        QueryException error = loseConnectionWithFailingDiscard(true);

        for (Throwable link : reachable(error)) {
            assertFalse(String.valueOf(link.getMessage()).contains(SECRET));
            assertTrue(!(link instanceof SQLException)
                    || link.getClass().getSimpleName().equals("SafeDriverCause"));
        }
        assertFalse(printed(error).contains(SECRET));
    }

    @Test
    void keepsTheRawDiscardFailureAsSuppressedWhenTheOptionIsOff() {
        QueryException error = loseConnectionWithFailingDiscard(false);

        assertTrue(reachable(error).stream().anyMatch(link -> link instanceof SQLException
                && String.valueOf(link.getMessage()).contains(SECRET)));
    }

    /** A next-exception chain that may loop back on itself. */
    private static final class LoopingFailure extends SQLException {

        private static final long serialVersionUID = 1L;
        private transient SQLException following;

        LoopingFailure(String message) {
            super(message, STATE, VENDOR_CODE);
        }

        void follow(SQLException next) {
            following = next;
        }

        @Override
        public SQLException getNextException() {
            return following;
        }
    }

    @Test
    void keepsTheTypeAndMessageOfASuppressedExceptionThatIsNotADriverFailure() {
        DriverException failure = driverFailure(raw);
        failure.addSuppressed(new IllegalStateException("user note"));
        FakeDriver driver = new FakeDriver().failsOn(SQL, failure);

        QueryException error = assertThrows(QueryException.class,
                () -> connection(driver, true).insert(SQL, SECRET));

        Throwable kept = error.getCause().getSuppressed()[0];
        assertInstanceOf(IllegalStateException.class, kept);
        assertEquals("user note", kept.getMessage());
    }

    @Test
    void keepsTheFirstQueryExceptionAsSuppressedWhenAReadIsRetriedTwice() {
        QueryException error = loseConnectionWithFailingDiscard(true);

        assertTrue(reachable(error).stream().anyMatch(link -> link instanceof QueryException && link != error));
    }

    @Test
    void finishesOnACyclicNextExceptionChain() {
        LoopingFailure first = new LoopingFailure("first " + SECRET);
        LoopingFailure second = new LoopingFailure("second " + SECRET);
        first.follow(second);
        second.follow(first);
        FakeDriver driver = new FakeDriver().failsOn(SQL, driverFailure(first));

        QueryException error = assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> assertThrows(QueryException.class, () -> connection(driver, true).insert(SQL, SECRET)));

        assertFalse(printed(error).contains(SECRET));
    }
}
