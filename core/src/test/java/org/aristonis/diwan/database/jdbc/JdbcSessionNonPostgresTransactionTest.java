package org.aristonis.diwan.database.jdbc;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import org.aristonis.diwan.database.Connection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

/** On a database that is not PostgreSQL a session never runs the PostgreSQL transaction check. */
class JdbcSessionNonPostgresTransactionTest {

    @TempDir
    Path folder;

    private Connection sqlite() {
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + folder.resolve("foreign.db"));
        return Connection.builder().name("lite").dataSource(source).build();
    }

    @Test
    void aRawBeginInsideASessionOnSqliteEndsTheSessionNormallyWithoutDetectionErrors() {
        Connection db = sqlite();
        db.statement("create table t (a int)");

        String result = assertDoesNotThrow(() -> db.session(s -> {
            s.statement("begin");
            s.insert("insert into t (a) values (1)");
            return "done";
        }));

        assertEquals("done", result);
    }

    @Test
    void theConnectionStillWorksAfterASessionLeftARawTransactionOpen() {
        Connection db = sqlite();
        db.statement("create table t (a int)");
        db.session(s -> {
            s.statement("begin");
            return null;
        });

        assertDoesNotThrow(() -> db.scalar("select count(*) from t"));
    }
}
