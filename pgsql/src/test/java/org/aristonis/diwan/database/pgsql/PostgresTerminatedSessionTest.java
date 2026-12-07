package org.aristonis.diwan.database.pgsql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.Rows;
import org.aristonis.diwan.database.driver.DriverFailureKind;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.junit.jupiter.api.Test;

/** Sessions ended by the server from another connection, against a real PostgreSQL server. */
class PostgresTerminatedSessionTest {

    private static final int READERS = 4;
    private static final int TIMEOUT_SECONDS = 30;
    private static final Set<String> ADMIN_SHUTDOWN_OR_CONNECTION_FAILURE = Set.of("57P01", "08006");

    private static Connection over(javax.sql.DataSource source, String name) {
        return Connection.builder().name(name).dataSource(source).build();
    }

    private static Object pidOf(Connection held) {
        return held.scalar("select pg_backend_pid() as pid").get();
    }

    private static void terminate(Connection other, List<Object> pids) {
        for (Object pid : pids) {
            other.select("select pg_terminate_backend(?::int)", pid);
        }
    }

    @Test
    void aTerminatedSessionFailsWithTheServerShutdownOrConnectionFailureStateAsConnectionLost() {
        String database = PostgresServer.newDatabaseName();
        Connection db = over(new HeldConnectionDataSource(PostgresServer.dataSource(database)), "held");
        Connection other = over(PostgresServer.dataSource(database), "other");
        db.statement("create table t (a int)");
        terminate(other, List.of(pidOf(db)));

        QueryException error = assertThrows(QueryException.class, () -> db.insert("insert into t (a) values (1)"));

        DriverException failure = (DriverException) error.getCause();
        String state = failure.sqlState().orElse("none");
        // pgjdbc may report either state for a terminated backend.
        assertTrue(ADMIN_SHUTDOWN_OR_CONNECTION_FAILURE.contains(state),
                "terminated backend reported sql state " + state);
        assertTrue(failure.kinds().contains(DriverFailureKind.CONNECTION_LOST),
                "kinds for sql state " + state + " were " + failure.kinds());
    }

    @Test
    void severalReadsThatLoseTheirSessionsTogetherEachRetryOnce() throws Exception {
        String database = PostgresServer.newDatabaseName();
        Connection other = over(PostgresServer.dataSource(database), "other");
        List<HeldConnectionDataSource> sources = new ArrayList<>();
        List<Connection> readers = new ArrayList<>();
        List<Object> pids = new ArrayList<>();
        for (int i = 0; i < READERS; i++) {
            HeldConnectionDataSource held = new HeldConnectionDataSource(PostgresServer.dataSource(database));
            Connection reader = over(held, "reader" + i);
            sources.add(held);
            readers.add(reader);
            pids.add(pidOf(reader));
        }
        CountDownLatch ready = new CountDownLatch(READERS);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(READERS);
        try {
            List<Future<Rows>> reads = new ArrayList<>();
            for (Connection reader : readers) {
                reads.add(pool.submit(() -> {
                    ready.countDown();
                    go.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                    return reader.select("select 1 as one");
                }));
            }
            assertTrue(ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            terminate(other, pids);
            go.countDown();

            for (Future<Rows> read : reads) {
                assertEquals(1, read.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).size());
            }
        } finally {
            go.countDown();
            pool.shutdownNow();
        }
        for (HeldConnectionDataSource held : sources) {
            assertEquals(2, held.handedOut());
        }
    }
}
