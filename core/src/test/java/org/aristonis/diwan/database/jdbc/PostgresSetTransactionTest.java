package org.aristonis.diwan.database.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.TransactionIsolation;
import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.driver.DatabaseFamily;
import org.aristonis.diwan.database.driver.LockWaitGuard;
import org.junit.jupiter.api.Test;

/** What the PostgreSQL transaction settings send on a connection, checked without a server. */
class PostgresSetTransactionTest {

    private static final String SET = "SET TRANSACTION ";

    private static final Map<TransactionIsolation, String> LEVEL_SQL = new EnumMap<>(TransactionIsolation.class);

    static {
        LEVEL_SQL.put(TransactionIsolation.READ_COMMITTED, "ISOLATION LEVEL READ COMMITTED");
        LEVEL_SQL.put(TransactionIsolation.REPEATABLE_READ, "ISOLATION LEVEL REPEATABLE READ");
        LEVEL_SQL.put(TransactionIsolation.SERIALIZABLE, "ISOLATION LEVEL SERIALIZABLE");
    }

    private final List<String> events = Collections.synchronizedList(new ArrayList<String>());

    /** Builds a connection that records each statement as {@code sql:<text>} and every other call by name. */
    private java.sql.Connection fakeConnection() {
        return (java.sql.Connection) Proxy.newProxyInstance(java.sql.Connection.class.getClassLoader(),
                new Class<?>[] {java.sql.Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("createStatement")) {
                        return fakeStatement();
                    }
                    events.add(method.getName());
                    return defaultFor(method.getReturnType());
                });
    }

    private java.sql.Statement fakeStatement() {
        return (java.sql.Statement) Proxy.newProxyInstance(java.sql.Statement.class.getClassLoader(),
                new Class<?>[] {java.sql.Statement.class}, (proxy, method, args) -> {
                    String name = method.getName();
                    if (name.equals("execute") || name.equals("executeUpdate")) {
                        events.add("sql:" + args[0]);
                    } else if (!name.equals("close")) {
                        events.add("statement." + name);
                    }
                    return defaultFor(method.getReturnType());
                });
    }

    private static Object defaultFor(Class<?> type) {
        if (type == boolean.class) {
            return Boolean.FALSE;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        return null;
    }

    private List<String> statements() {
        List<String> sql = new ArrayList<>();
        for (String event : events) {
            if (event.startsWith("sql:")) {
                sql.add(event.substring("sql:".length()));
            }
        }
        return sql;
    }

    private static JdbcTransactionSettings postgres() {
        return JdbcTransactionSettings.forFamily(DatabaseFamily.POSTGRESQL);
    }

    @Test
    void postgresFamilyGetsPostgresStrategy() {
        assertInstanceOf(PostgresSetTransaction.class, postgres());
    }

    @Test
    void sqliteFamilyGetsQueryOnlyStrategy() {
        assertInstanceOf(SqliteQueryOnly.class, JdbcTransactionSettings.forFamily(DatabaseFamily.SQLITE));
    }

    @Test
    void otherFamiliesGetNoStrategy() {
        for (DatabaseFamily family : DatabaseFamily.values()) {
            if (family == DatabaseFamily.POSTGRESQL || family == DatabaseFamily.SQLITE) {
                continue;
            }
            assertNull(JdbcTransactionSettings.forFamily(family), family.name());
        }
    }

    @Test
    void everyIsolationLevelSendsItsLiteralStatementInAfterBegin() {
        for (TransactionIsolation level : TransactionIsolation.values()) {
            events.clear();
            LockWaitGuard guard = postgres().guard(fakeConnection(), TransactionOptions.isolation(level));

            guard.afterBegin();

            assertEquals(List.of(SET + LEVEL_SQL.get(level)), statements(), level.name());
        }
    }

    @Test
    void literalTableCoversEveryIsolationLevel() {
        assertEquals(TransactionIsolation.values().length, LEVEL_SQL.size());
    }

    @Test
    void readOnlyAloneSendsSetTransactionReadOnly() {
        LockWaitGuard guard = postgres().guard(fakeConnection(), TransactionOptions.readOnly());

        guard.afterBegin();

        assertEquals(List.of("SET TRANSACTION READ ONLY"), statements());
    }

    @Test
    void isolationAndReadOnlyTogetherSendOneStatement() {
        for (TransactionIsolation level : TransactionIsolation.values()) {
            events.clear();
            TransactionOptions options = TransactionOptions.isolation(level).withReadOnly();
            LockWaitGuard guard = postgres().guard(fakeConnection(), options);

            guard.afterBegin();

            assertEquals(List.of(SET + LEVEL_SQL.get(level) + ", READ ONLY"), statements(), level.name());
        }
    }

    @Test
    void nothingIsSentBeforeBeginOrOnRestore() {
        LockWaitGuard guard = postgres().guard(fakeConnection(),
                TransactionOptions.isolation(TransactionIsolation.SERIALIZABLE).withReadOnly());

        guard.beforeBegin();
        guard.restore();

        assertEquals(List.of(), events);
    }

    @Test
    void restoreAfterAfterBeginSendsNothingMore() {
        LockWaitGuard guard = postgres().guard(fakeConnection(),
                TransactionOptions.isolation(TransactionIsolation.REPEATABLE_READ));
        guard.afterBegin();
        int sentBefore = events.size();

        guard.restore();

        assertEquals(sentBefore, events.size());
    }

    @Test
    void settingsStatementComesBeforeLockTimeout() {
        java.sql.Connection connection = fakeConnection();
        LockWaitGuard settings = postgres().guard(connection,
                TransactionOptions.isolation(TransactionIsolation.SERIALIZABLE).withReadOnly());
        LockWaitGuard lockWait = JdbcLockWait.forFamily(DatabaseFamily.POSTGRESQL).guard(connection, 250L);

        settings.afterBegin();
        lockWait.afterBegin();

        List<String> sql = statements();
        assertEquals(2, sql.size());
        assertEquals("SET TRANSACTION ISOLATION LEVEL SERIALIZABLE, READ ONLY", sql.get(0));
        assertTrue(sql.get(1).startsWith("SET LOCAL lock_timeout"), sql.get(1));
    }

    @Test
    void jdbcIsolationAndReadOnlyAreNeverSetOnTheConnection() {
        java.sql.Connection connection = fakeConnection();
        TransactionOptions options = TransactionOptions.isolation(TransactionIsolation.SERIALIZABLE).withReadOnly();
        LockWaitGuard guard = postgres().guard(connection, options);

        guard.beforeBegin();
        guard.afterBegin();
        guard.restore();

        assertFalse(events.contains("setReadOnly"));
        assertFalse(events.contains("setTransactionIsolation"));
    }
}
