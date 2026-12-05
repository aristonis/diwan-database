package org.aristonis.diwan.database.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.exception.DatabaseException;
import org.aristonis.diwan.database.manager.ConnectionConfig;
import org.aristonis.diwan.database.migrations.DatabaseMigrationRepository;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A SQLite connection with a read side over a second file keeps writes, schema lookups and sticky scopes on the write file. */
class SQLiteReadWriteTest {

    private static final String COUNT = "select count(*) from t";

    @TempDir
    Path folder;

    private final SQLiteConnector connector = new SQLiteConnector();
    private Path writeFile;
    private Path readFile;
    private Connection connection;
    private QueryFactory db;

    @BeforeEach
    void createFiles() {
        writeFile = folder.resolve("write.sqlite");
        readFile = folder.resolve("read.sqlite");
        plain(writeFile).statement("create table t (id integer primary key, name text)");
        plain(readFile).statement("create table t (id integer primary key, name text)");
        connection = connector.connect(config(readFile.toString()), null);
        db = connector.query(connection);
    }

    private ConnectionConfig config(String readDatabase) {
        return ConnectionConfig.builder("main").driver("sqlite").database(writeFile.toString())
                .read(r -> r.database(readDatabase)).build();
    }

    private Connection plain(Path file) {
        ConnectionConfig config = ConnectionConfig.builder("plain").driver("sqlite").database(file.toString())
                .build();
        return connector.connect(config, null);
    }

    private long rowsIn(Path file) {
        return ((Number) plain(file).scalar(COUNT).orElseThrow()).longValue();
    }

    private long countOf(String table) {
        return ((Number) plain(writeFile).scalar("select count(*) from " + table).orElseThrow()).longValue();
    }

    @Test
    void anInsertLandsInTheWriteFileOnly() {
        db.table("t").insert(Map.of("id", 1, "name", "a"));

        assertEquals(1L, rowsIn(writeFile));
        assertEquals(0L, rowsIn(readFile));
    }

    @Test
    void aPlainSelectReadsTheReadFileAndMissesTheRow() {
        plain(writeFile).statement("insert into t (id, name) values (1, 'a')");

        assertEquals(0, connection.select("select * from t").size());
    }

    @Test
    void theSameSelectInsideAStickyScopeAfterAnInsertFindsTheRow() {
        int found = connection.stickyWrites(scope -> {
            db.table("t").insert(Map.of("id", 1, "name", "a"));
            return connection.select("select * from t").size();
        });

        assertEquals(1, found);
    }

    @Test
    void schemaChecksReadTheWriteFile() {
        plain(writeFile).statement("create table only_write (id integer primary key, label text)");
        Schema schema = connector.schema(connection);

        assertTrue(schema.hasTable("only_write"));
        assertTrue(schema.hasColumn("only_write", "label"));
        assertFalse(schema.hasTable("missing"));
    }

    @Test
    void theMigrationRepositoryListsTheRanMigrationsFromTheWriteFile() {
        DatabaseMigrationRepository writer = new DatabaseMigrationRepository(connector.schema(plain(writeFile)));
        writer.createRepository();
        writer.log("2026_01_first", 1, null);
        DatabaseMigrationRepository repository = new DatabaseMigrationRepository(connector.schema(connection));

        assertEquals(List.of("2026_01_first"), repository.getRan());
    }

    @Test
    void truncateOfAReferencedTableRunsItsLookupsOnTheWriteFile() {
        Connection writer = plain(writeFile);
        writer.statement("create table parents (id integer primary key)");
        writer.statement("create table children (id integer primary key,"
                + " parent_id integer references parents (id) on delete restrict)");
        writer.statement("insert into parents (id) values (1)");
        writer.statement("insert into children (id, parent_id) values (1, 1)");

        db.truncate(List.of("parents", "children"));

        assertEquals(0L, countOf("parents"));
        assertEquals(0L, countOf("children"));
    }

    @Test
    void aReadOnlyUrlRefusesADirectInsert() {
        String url = "jdbc:sqlite:file:" + readFile + "?mode=ro";
        ConnectionConfig readOnly = ConnectionConfig.builder("ro").driver("sqlite").url(url).build();
        Connection second = connector.connect(readOnly, null);

        assertThrows(DatabaseException.class, () -> second.statement("insert into t (id, name) values (1, 'x')"));
        assertEquals(0L, rowsIn(readFile));
    }
}
