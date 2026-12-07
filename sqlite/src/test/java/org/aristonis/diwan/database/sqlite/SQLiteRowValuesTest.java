package org.aristonis.diwan.database.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.Row;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

class SQLiteRowValuesTest {

    private static final String TABLE = "row_values_samples";

    @TempDir
    Path folder;

    private Connection connection;

    @BeforeEach
    void createTableWithTwoRows() {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + folder.resolve("row_values.db"));
        connection = Connection.builder().name("sqlite").dataSource(dataSource).build();
        QueryFactory db = SQLiteQuery.of(connection);
        Schema schema = SQLiteSchema.of(connection);
        schema.create(TABLE, t -> {
            t.id();
            t.integer("n");
            t.doubleColumn("r");
            t.integer("flag");
            t.integer("maybe").nullable();
        });
        db.table(TABLE).insert(List.of(
                Map.of("n", 3, "r", 1.5, "flag", 1),
                Map.of("n", 4, "r", 2.25, "flag", 0)));
    }

    private Row one(String sql) {
        return connection.selectOne(sql).orElseThrow();
    }

    @Test
    void countAliasReadsAsLongAndInt() {
        Row row = one("select count(*) as c from " + TABLE);

        assertEquals(2L, row.getLong("c"));
        assertEquals(2, row.getInt("c"));
    }

    @Test
    void sumAliasReadsAsLong() {
        Row row = one("select sum(n) as s from " + TABLE);

        assertEquals(7L, row.getLong("s"));
    }

    @Test
    void realColumnReadsAsDoubleAndRejectsLong() {
        Row row = one("select r from " + TABLE + " where n = 3");

        assertEquals(1.5, row.getDouble("r"));
        assertThrows(IllegalArgumentException.class, () -> row.getLong("r"));
    }

    @Test
    void flagColumnReadsAsBoolean() {
        List<Row> rows = connection.select("select flag from " + TABLE + " order by n");

        assertTrue(rows.get(0).getBoolean("flag"));
        assertFalse(rows.get(1).getBoolean("flag"));
    }

    @Test
    void nullColumnReadsAsNullAndIsPresent() {
        Row row = one("select maybe from " + TABLE + " where n = 3");

        assertTrue(row.has("maybe"));
        assertNull(row.getLong("maybe"));
    }
}
