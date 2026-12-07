package org.aristonis.diwan.database.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.query.QueryFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

/**
 * On SQLite 3.35 and later {@code insertGetId} runs {@code insert ... returning} through a read
 * call. The library retries a read after a lost connection only when it starts with {@code select},
 * so the insert must run once. SQLite never reports a lost connection itself, so the failure is
 * faked on a wrapper around a real connection.
 */
class SQLiteInsertGetIdLostConnectionTest {

    private static final String LOST_CONNECTION_STATE = "08006";

    @TempDir
    Path folder;

    private final AtomicBoolean armed = new AtomicBoolean(false);
    private final AtomicInteger insertPrepares = new AtomicInteger();

    @Test
    void anInsertReturningIsNotRetriedAfterALostConnection() throws SQLException {
        SQLiteDataSource real = new SQLiteDataSource();
        real.setUrl("jdbc:sqlite:" + folder.resolve("lost.db"));
        assumeTrue(hasReturning(real), "this SQLite is older than 3.35 and has no returning");
        Connection connection = Connection.builder().name("sqlite").dataSource(faulty(real)).build();
        QueryFactory db = SQLiteQuery.of(connection);
        SQLiteSchema.of(connection).create("users", t -> {
            t.id();
            t.string("name");
        });

        armed.set(true);
        assertThrows(QueryException.class, () -> db.table("users").insertGetId(Map.of("name", "a")));

        assertEquals(1, insertPrepares.get());
    }

    private static boolean hasReturning(SQLiteDataSource real) throws SQLException {
        try (java.sql.Connection c = real.getConnection(); Statement st = c.createStatement();
                ResultSet rows = st.executeQuery("select sqlite_version()")) {
            rows.next();
            return SQLiteProcessor.supportsReturning(rows.getString(1));
        }
    }

    private DataSource faulty(DataSource real) {
        return (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {DataSource.class},
                (proxy, method, args) -> {
                    Object result = invoke(method, real, args);
                    if ("getConnection".equals(method.getName()) && result instanceof java.sql.Connection c) {
                        return wrap(c);
                    }
                    return result;
                });
    }

    private java.sql.Connection wrap(java.sql.Connection real) {
        return (java.sql.Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {java.sql.Connection.class}, (proxy, method, args) -> {
                    if (armed.get() && "prepareStatement".equals(method.getName()) && args != null
                            && args[0] instanceof String sql && sql.stripLeading().toLowerCase(Locale.ROOT).startsWith("insert")) {
                        insertPrepares.incrementAndGet();
                        throw new SQLException("lost", LOST_CONNECTION_STATE);
                    }
                    return invoke(method, real, args);
                });
    }

    private static Object invoke(java.lang.reflect.Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
