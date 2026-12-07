package org.aristonis.diwan.database.pgsql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Proxy;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.jdbc.JdbcConnectionProvider;
import org.aristonis.diwan.database.query.QueryFactory;
import org.junit.jupiter.api.Test;

/** An {@code insert ... returning} that runs as a read is never retried after a lost connection. */
class PostgresInsertGetIdLostConnectionTest {

    private static final String CONNECTION_LOST = "08006";

    /** Hands out proxy connections whose every statement fails as a lost connection, and counts the calls. */
    private static final class LostConnectionProvider implements JdbcConnectionProvider {
        final AtomicInteger acquired = new AtomicInteger();
        final AtomicInteger prepared = new AtomicInteger();

        @Override
        public java.sql.Connection acquire() {
            acquired.incrementAndGet();
            return (java.sql.Connection) Proxy.newProxyInstance(java.sql.Connection.class.getClassLoader(),
                    new Class<?>[] {java.sql.Connection.class}, (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "prepareStatement":
                                prepared.incrementAndGet();
                                throw new SQLException("lost", CONNECTION_LOST);
                            case "getAutoCommit":
                            case "isValid":
                                return Boolean.TRUE;
                            case "isClosed":
                                return Boolean.FALSE;
                            case "getMetaData":
                                return postgresMetaData();
                            default:
                                return defaultFor(method.getReturnType());
                        }
                    });
        }

        @Override
        public void release(java.sql.Connection connection) {
            // the proxy holds no resource
        }

        // The session reads the product name and version when it opens.
        private static java.sql.DatabaseMetaData postgresMetaData() {
            return (java.sql.DatabaseMetaData) Proxy.newProxyInstance(
                    java.sql.DatabaseMetaData.class.getClassLoader(), new Class<?>[] {java.sql.DatabaseMetaData.class},
                    (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "getDatabaseProductName":
                                return "PostgreSQL";
                            case "getDatabaseProductVersion":
                                return "16.0";
                            default:
                                return defaultFor(method.getReturnType());
                        }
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
    }

    @Test
    void insertGetIdIsNotRunAgainAfterTheConnectionIsLost() {
        LostConnectionProvider provider = new LostConnectionProvider();
        Connection connection = Connection.builder().name("pgsql").connectionProvider(provider).build();
        QueryFactory db = PostgresQuery.of(connection);

        assertThrows(QueryException.class, () -> db.table("t").insertGetId(Map.of("a", 1)));

        assertEquals(1, provider.prepared.get());
        assertEquals(1, provider.acquired.get());
    }
}
