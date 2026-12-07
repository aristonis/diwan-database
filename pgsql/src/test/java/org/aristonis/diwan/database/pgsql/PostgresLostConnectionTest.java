package org.aristonis.diwan.database.pgsql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.Rows;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.junit.jupiter.api.Test;

class PostgresLostConnectionTest {

    private static Connection over(javax.sql.DataSource source, String name) {
        return Connection.builder().name(name).dataSource(source).build();
    }

    private static void endSessionOf(Connection held, Connection other) {
        Object pid = held.scalar("select pg_backend_pid() as pid").get();
        other.select("select pg_terminate_backend(?::int)", pid);
    }

    @Test
    void aReadRunsAgainOnAFreshConnectionAfterTheServerEndsTheSession() throws SQLException {
        String database = PostgresServer.newDatabaseName();
        HeldConnectionDataSource held = new HeldConnectionDataSource(PostgresServer.dataSource(database));
        Connection db = over(held, "held");
        Connection other = over(PostgresServer.dataSource(database), "other");
        endSessionOf(db, other);

        Rows rows = db.select("select 1 as one");

        assertEquals(1, rows.size());
        assertEquals(2, held.handedOut());
        assertTrue(held.first().isClosed());
    }

    @Test
    void aWriteIsNotRunAgainAfterTheServerEndsTheSession() {
        String database = PostgresServer.newDatabaseName();
        HeldConnectionDataSource held = new HeldConnectionDataSource(PostgresServer.dataSource(database));
        Connection db = over(held, "held");
        Connection other = over(PostgresServer.dataSource(database), "other");
        db.statement("create table t (a int)");
        endSessionOf(db, other);

        assertThrows(QueryException.class, () -> db.insert("insert into t (a) values (1)"));

        assertEquals(0L, ((Number) other.scalar("select count(*) from t").get()).longValue());
    }
}
