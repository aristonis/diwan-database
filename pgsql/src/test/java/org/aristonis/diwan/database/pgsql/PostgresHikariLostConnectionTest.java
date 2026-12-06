package org.aristonis.diwan.database.pgsql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.event.ConnectionListener;
import org.aristonis.diwan.database.event.QueryFailed;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Diwan over a real HikariCP pool on PostgreSQL when the server ends the pooled session. */
class PostgresHikariLostConnectionTest {

    private static final int WAIT_MILLIS = 20_000;
    private static final int POLL_MILLIS = 20;

    private HikariDataSource pool;
    private final AtomicInteger lostFailures = new AtomicInteger();
    private final AtomicInteger borrows = new AtomicInteger();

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
        pool = new HikariDataSource(config);
        return Connection.builder().name("pooled").dataSource(counting(pool))
                .listener(new ConnectionListener() {
                    @Override
                    public void queryFailed(QueryFailed event) {
                        if (isLost(event)) {
                            lostFailures.incrementAndGet();
                        }
                    }
                })
                .build();
    }

    // Counts the connections the library borrows: a read the library retries borrows twice, a read
    // the pool silently served on a replaced connection borrows once.
    private DataSource counting(DataSource target) {
        return (DataSource) Proxy.newProxyInstance(DataSource.class.getClassLoader(),
                new Class<?>[] {DataSource.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getConnection")) {
                        borrows.incrementAndGet();
                    }
                    try {
                        return method.invoke(target, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    private static boolean isLost(QueryFailed event) {
        return event.exception().getCause() instanceof DriverException driver
                && driver.kinds().contains(DriverFailureKind.CONNECTION_LOST);
    }

    private static Connection direct(String database) {
        return Connection.builder().name("other").dataSource(PostgresServer.dataSource(database)).build();
    }

    // pg_terminate_backend returns before the backend exits, so wait until it is gone; otherwise the
    // next statement can still reach it and no connection is lost.
    private static void endSessionOf(Connection held, Connection other) throws InterruptedException {
        Object pid = held.scalar("select pg_backend_pid() as pid").get();
        other.select("select pg_terminate_backend(?::int)", pid);
        long deadline = System.nanoTime() + WAIT_MILLIS * 1_000_000L;
        while (isRunning(other, pid) && System.nanoTime() < deadline) {
            Thread.sleep(POLL_MILLIS);
        }
    }

    private static boolean isRunning(Connection other, Object pid) {
        Number running = (Number) other.scalar("select count(*) from pg_stat_activity where pid = ?::int", pid).get();
        return running.longValue() > 0;
    }

    private int awaitIdlePool() throws InterruptedException {
        long deadline = System.nanoTime() + WAIT_MILLIS * 1_000_000L;
        int active = pool.getHikariPoolMXBean().getActiveConnections();
        while (active != 0 && System.nanoTime() < deadline) {
            Thread.sleep(POLL_MILLIS);
            active = pool.getHikariPoolMXBean().getActiveConnections();
        }
        return active;
    }

    @Test
    void aReadSucceedsOnAFreshPooledConnectionAndLeavesNothingBorrowed() throws InterruptedException {
        String database = PostgresServer.newDatabaseName();
        Connection db = pooled(database);
        endSessionOf(db, direct(database));

        borrows.set(0);
        long one = ((Number) db.scalar("select 1 as one").get()).longValue();

        assertEquals(1L, one);
        assertEquals(2, borrows.get(),
                "two borrows expected: the library retry must have run, not the pool replacing the dead "
                        + "connection itself");
        assertEquals(0, awaitIdlePool());
        assertEquals(2L, ((Number) db.scalar("select 2 as two").get()).longValue());
    }

    @Test
    void aWriteThatLosesItsConnectionIsNotRunAgainAndTheConnectionIsReturned() throws InterruptedException {
        String database = PostgresServer.newDatabaseName();
        Connection db = pooled(database);
        Connection other = direct(database);
        db.statement("create table t (a int)");
        endSessionOf(db, other);

        assertThrows(QueryException.class, () -> db.insert("insert into t (a) values (1)"));

        assertEquals(1, lostFailures.get(),
                "exactly one lost-connection failure expected, and the write must not run a second time");
        assertEquals(0, awaitIdlePool());
        assertEquals(0L, ((Number) other.scalar("select count(*) from t").get()).longValue());
        assertTrue(db.insert("insert into t (a) values (2)"));
    }
}
