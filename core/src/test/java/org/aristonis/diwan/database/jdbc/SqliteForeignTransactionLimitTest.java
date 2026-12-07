package org.aristonis.diwan.database.jdbc;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.Connection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

/**
 * SQLite JDBC offers no public way to ask whether the database is inside a transaction, so a raw
 * {@code BEGIN} inside a session is not detected and the session is closed like any other.
 */
class SqliteForeignTransactionLimitTest {

    @TempDir
    Path folder;

    @Test
    void aRawBeginOnSqliteJdbcIsNotDetectedSoTheSessionConnectionIsClosedNormally() {
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + folder.resolve("limit.db"));
        AtomicInteger closes = new AtomicInteger();
        Connection db = Connection.builder().name("lite").dataSource(closingCounter(source, closes)).build();
        db.statement("create table t (a int)");
        int closesBefore = closes.get();

        assertDoesNotThrow(() -> db.session(s -> {
            s.statement("begin");
            s.insert("insert into t (a) values (1)");
            return null;
        }));

        assertTrue(closes.get() > closesBefore);
    }

    private static javax.sql.DataSource closingCounter(SQLiteDataSource target, AtomicInteger closes) {
        return (javax.sql.DataSource) Proxy.newProxyInstance(javax.sql.DataSource.class.getClassLoader(),
                new Class<?>[] {javax.sql.DataSource.class}, (proxy, method, args) -> {
                    Object result = invoke(target, method, args);
                    if (!method.getName().equals("getConnection")) {
                        return result;
                    }
                    java.sql.Connection real = (java.sql.Connection) result;
                    return Proxy.newProxyInstance(java.sql.Connection.class.getClassLoader(),
                            new Class<?>[] {java.sql.Connection.class}, (p, m, a) -> {
                                if (m.getName().equals("close")) {
                                    closes.incrementAndGet();
                                }
                                return invoke(real, m, a);
                            });
                });
    }

    private static Object invoke(Object target, java.lang.reflect.Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof SQLException ? e.getCause() : e;
        }
    }
}
