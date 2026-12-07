package org.aristonis.diwan.database.pgsql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.jdbc.JdbcConnectionProvider;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.postgresql.core.BaseConnection;
import org.postgresql.core.TransactionState;

/** A session whose callback leaves a transaction open on PostgreSQL does not hand that connection back to the pool. */
class PostgresSessionForeignTransactionTest {

    private HikariDataSource pool;

    @AfterEach
    void closePool() {
        if (pool != null) {
            pool.close();
        }
    }

    private Connection pooled(String database) {
        HikariConfig config = new HikariConfig();
        config.setDataSource(PostgresServer.dataSource(database));
        config.setMaximumPoolSize(1);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(20_000);
        pool = new HikariDataSource(config);
        return Connection.builder().name("pooled").dataSource(pool).build();
    }

    private static Connection direct(String database) {
        return Connection.builder().name("other").dataSource(PostgresServer.dataSource(database)).build();
    }

    private static long count(Connection db, String sql) {
        return ((Number) db.scalar(sql).orElseThrow()).longValue();
    }

    @Test
    void aRawBeginInsideASessionIsRolledBackAndTheNextPooledConnectionIsIdle() throws SQLException {
        String database = PostgresServer.newDatabaseName();
        Connection db = pooled(database);
        Connection other = direct(database);
        db.statement("create table t (a int)");

        Object result = db.session(s -> {
            s.statement("begin");
            s.insert("insert into t (a) values (1)");
            return null;
        });

        assertNull(result);
        assertEquals(0L, count(other, "select count(*) from t"));
        assertEquals(0L, count(other,
                "select count(*) from pg_stat_activity where state like 'idle in transaction%' and datname = current_database() and pid <> pg_backend_pid()"));
        try (java.sql.Connection next = pool.getConnection()) {
            assertEquals(TransactionState.IDLE, next.unwrap(BaseConnection.class).getTransactionState());
        }
        assertEquals(0L, count(db, "select count(*) from t"));
    }

    @Test
    void aSessionThatLeavesNoTransactionOpenKeepsItsWrites() {
        String database = PostgresServer.newDatabaseName();
        Connection db = pooled(database);
        Connection other = direct(database);
        db.statement("create table t (a int)");

        db.session(s -> s.insert("insert into t (a) values (1)"));

        assertEquals(1L, count(other, "select count(*) from t"));
    }

    @Test
    void aSessionInsideACallerOwnedTransactionLeavesTheCallersConnectionUsableAndOpen() throws SQLException {
        String database = PostgresServer.newDatabaseName();
        direct(database).statement("create table t (a int)");
        java.sql.Connection outer = PostgresServer.dataSource(database).getConnection();
        outer.setAutoCommit(false);
        try (Statement begin = outer.createStatement()) {
            begin.execute("select 1");
        }
        JdbcConnectionProvider external = new JdbcConnectionProvider() {
            @Override
            public java.sql.Connection acquire() {
                return outer;
            }

            @Override
            public void release(java.sql.Connection connection) {
                // the caller keeps it
            }

            @Override
            public boolean inExternalTransaction(java.sql.Connection connection) {
                return true;
            }
        };
        Connection joined = Connection.builder().name("joined").connectionProvider(external).build();

        joined.session(s -> s.insert("insert into t (a) values (1)"));

        assertFalse(outer.isClosed());
        assertTrue(outer.unwrap(BaseConnection.class).getTransactionState() != TransactionState.IDLE);
        try (Statement check = outer.createStatement(); ResultSet rows = check.executeQuery("select count(*) from t")) {
            assertTrue(rows.next());
            assertEquals(1L, rows.getLong(1));
        }
        outer.rollback();
        outer.close();
    }

    @Test
    void aFailureReadingTheTransactionStateDiscardsTheSessionAndReachesTheCleanupHandler() {
        String database = PostgresServer.newDatabaseName();
        HikariConfig config = new HikariConfig();
        config.setDataSource(PostgresServer.dataSource(database));
        config.setMaximumPoolSize(1);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(20_000);
        pool = new HikariDataSource(config);
        AtomicBoolean isBroken = new AtomicBoolean();
        List<Throwable> reported = new ArrayList<>();
        Connection db = Connection.builder().name("failing")
                .connectionProvider(failingStateProvider(isBroken))
                .onCleanupFailure(reported::add).build();

        Object result = db.session(s -> {
            isBroken.set(true);
            return "done";
        });

        assertEquals("done", result);
        assertEquals(1, reported.size(), () -> String.valueOf(reported));
        assertInstanceOf(IllegalStateException.class, reported.get(0));
        assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
        isBroken.set(false);
        assertEquals(1L, count(db, "select 1"));
    }

    // Hands out pooled connections whose wrapper check fails once the flag is set, as a driver does
    // when its connection broke under the session.
    private JdbcConnectionProvider failingStateProvider(AtomicBoolean isBroken) {
        return new JdbcConnectionProvider() {
            @Override
            public java.sql.Connection acquire() throws SQLException {
                java.sql.Connection real = pool.getConnection();
                return (java.sql.Connection) Proxy.newProxyInstance(
                        java.sql.Connection.class.getClassLoader(), new Class<?>[] {java.sql.Connection.class},
                        (proxy, method, args) -> {
                            if (isBroken.get() && method.getName().equals("isWrapperFor")) {
                                throw new SQLException("connection is broken");
                            }
                            try {
                                return method.invoke(real, args);
                            } catch (InvocationTargetException e) {
                                throw e.getCause();
                            }
                        });
            }

            @Override
            public void release(java.sql.Connection connection) throws SQLException {
                connection.close();
            }
        };
    }
}
