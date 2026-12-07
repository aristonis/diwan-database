package org.aristonis.diwan.database.pgsql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.Row;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.aristonis.diwan.database.query.QueryFactory;
import org.junit.jupiter.api.Test;

class PostgresRowValuesTest {

    private static final String TABLE = "row_values_samples";

    private static Connection seededDatabase() {
        Connection connection = PostgresServer.newDatabase();
        PostgresSchema.of(connection).create(TABLE, t -> {
            t.id();
            t.integer("n");
            t.bigInteger("big");
            t.booleanColumn("flag");
            t.doubleColumn("r");
        });
        QueryFactory db = PostgresQuery.of(connection);
        db.table(TABLE).insert(List.of(
                Map.of("n", 3, "big", 9_000_000_000L, "flag", true, "r", 1.5),
                Map.of("n", 4, "big", 1_000_000_000L, "flag", false, "r", 2.25)));
        return connection;
    }

    private static Row one(Connection connection, String sql) {
        return connection.selectOne(sql).orElseThrow();
    }

    @Test
    void countAliasReadsAsLong() {
        Connection connection = seededDatabase();

        Row row = one(connection, "select count(*) as c from " + TABLE);

        assertEquals(2L, row.getLong("c"));
    }

    @Test
    void sumOfIntegerColumnReadsAsLongAndBigDecimal() {
        Connection connection = seededDatabase();

        Row row = one(connection, "select sum(n) as s from " + TABLE);

        assertEquals(7L, row.getLong("s"));
        assertEquals(0, new BigDecimal("7").compareTo(row.getBigDecimal("s")));
    }

    @Test
    void sumOfBigintColumnNumericReadsAsLong() {
        Connection connection = seededDatabase();

        Row row = one(connection, "select sum(big) as s from " + TABLE);

        assertEquals(10_000_000_000L, row.getLong("s"));
    }

    @Test
    void booleanColumnReadsAsBoolean() {
        Connection connection = seededDatabase();

        List<Row> rows = connection.select("select flag from " + TABLE + " order by n");

        assertTrue(rows.get(0).getBoolean("flag"));
        assertFalse(rows.get(1).getBoolean("flag"));
    }

    @Test
    void doublePrecisionColumnReadsAsDoubleAndRejectsLong() {
        Connection connection = seededDatabase();

        Row row = one(connection, "select r from " + TABLE + " where n = 3");

        assertEquals(1.5, row.getDouble("r"));
        assertThrows(IllegalArgumentException.class, () -> row.getLong("r"));
    }

    @Test
    void unquotedMixedCaseAliasIsFoldedToLowerCase() {
        Connection connection = PostgresServer.newDatabase();

        Row row = one(connection, "select 1 as Total");

        assertTrue(row.has("total"));
        assertFalse(row.has("Total"));
    }
}
