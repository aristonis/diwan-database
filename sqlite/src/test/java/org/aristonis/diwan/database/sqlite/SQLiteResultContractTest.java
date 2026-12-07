package org.aristonis.diwan.database.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.aristonis.diwan.collection.Enumerable;
import org.aristonis.diwan.collection.EnumerableList;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.Row;
import org.aristonis.diwan.database.Rows;
import org.aristonis.diwan.database.query.QueryCursor;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

class SQLiteResultContractTest {

    private static final String TABLE = "result_contract_samples";
    private static final int ROWS = 5;
    private static final int PAGE_SIZE = 2;
    private static final int NULL_NAME_ID = 3;
    private static final List<Long> ALL_IDS = List.of(1L, 2L, 3L, 4L, 5L);

    @TempDir
    Path folder;

    private QueryFactory db;

    @BeforeEach
    void seedFiveRows() {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + folder.resolve("result_contract.db"));
        Connection connection = Connection.builder().name("sqlite").dataSource(dataSource).build();
        db = SQLiteQuery.of(connection);
        Schema schema = SQLiteSchema.of(connection);
        schema.create(TABLE, t -> {
            t.id();
            t.string("name").nullable();
        });
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int id = 1; id <= ROWS; id++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", id == NULL_NAME_ID ? null : "item" + id);
            rows.add(row);
        }
        db.table(TABLE).insert(rows);
    }

    private static List<Long> ids(List<Row> rows) {
        return rows.stream().map(row -> row.getLong("id")).toList();
    }

    @Test
    void lazyYieldsEveryRowInOrderAndCounts() {
        Enumerable<Row> rows = db.table(TABLE).orderBy("id").lazy(PAGE_SIZE);

        assertEquals(ALL_IDS, ids(rows.toList()));
        assertEquals(ROWS, rows.count());
    }

    @Test
    void lazyCanBeReadTwiceBecauseEachReadRunsAgain() {
        Enumerable<Row> rows = db.table(TABLE).orderBy("id").lazy(PAGE_SIZE);

        assertEquals(ALL_IDS, ids(rows.toList()));
        assertEquals(ALL_IDS, ids(rows.toList()));
    }

    @Test
    void lazyByIdToMapKeepsKeysInIdOrder() {
        Enumerable<Row> rows = db.table(TABLE).lazyById(PAGE_SIZE);

        Map<Long, Row> byId = rows.toMap(row -> row.getLong("id"));

        assertEquals(ALL_IDS, new ArrayList<>(byId.keySet()));
    }

    @Test
    void cursorToListReadsEveryRowAndClosesCursor() {
        QueryCursor<Row> cursor = db.table(TABLE).orderBy("id").cursor();

        assertEquals(ALL_IDS, ids(cursor.toList()));
        assertTrue(cursor.isClosed());
    }

    @Test
    void secondReadOfCursorThrowsIllegalState() {
        QueryCursor<Row> cursor = db.table(TABLE).orderBy("id").cursor();
        cursor.toList();

        assertThrows(IllegalStateException.class, cursor::toList);
    }

    @Test
    void cursorIsEmptyReturnsFalseAndClosesOnNonEmptyTable() {
        QueryCursor<Row> cursor = db.table(TABLE).orderBy("id").cursor();

        assertFalse(cursor.isEmpty());
        assertTrue(cursor.isClosed());
    }

    @Test
    void cursorIsEmptyReturnsTrueAndClosesOnEmptyQuery() {
        QueryCursor<Row> cursor = db.table(TABLE).where("id", "<", 0).orderBy("id").cursor();

        assertTrue(cursor.isEmpty());
        assertTrue(cursor.isClosed());
    }

    @Test
    void cursorFirstReturnsFirstRowAndClosesCursor() {
        QueryCursor<Row> cursor = db.table(TABLE).orderBy("id").cursor();

        Optional<Row> first = cursor.findFirst();

        assertEquals(1L, first.orElseThrow().getLong("id"));
        assertTrue(cursor.isClosed());
    }

    @Test
    void pluckReturnsEnumerableListThatKeepsNullValues() {
        EnumerableList<Object> names = db.table(TABLE).orderBy("id").pluck("name");

        Set<Object> distinct = names.toSet();

        assertEquals(ROWS, distinct.size());
        assertTrue(distinct.contains(null));
        assertTrue(distinct.contains("item1"));
        assertNull(names.get(NULL_NAME_ID - 1));
    }

    @Test
    void getValuesReturnsEnumerableListThatKeepsNullValues() {
        Rows rows = db.table(TABLE).orderBy("id").get();

        EnumerableList<Object> names = rows.values("name");

        assertEquals(ROWS, names.size());
        assertNull(names.get(NULL_NAME_ID - 1));
    }

    @Test
    void getFirstReturnsOptionalOfFirstRow() {
        Optional<Row> first = db.table(TABLE).orderBy("id").get().findFirst();

        assertEquals(1L, first.orElseThrow().getLong("id"));
    }

    @Test
    void getFirstOnEmptyResultReturnsEmptyOptional() {
        Optional<Row> first = db.table(TABLE).where("id", "<", 0).orderBy("id").get().findFirst();

        assertTrue(first.isEmpty());
    }

    @Test
    void mappedCursorFindFirstReturnsValueAndClosesSource() {
        QueryCursor<Row> cursor = db.table(TABLE).orderBy("id").cursor();

        Optional<Object> first = cursor.map(row -> row.get("id")).findFirst();

        assertTrue(first.isPresent());
        assertTrue(cursor.isClosed());
    }

    @Test
    void isEmptyAfterIteratorTakenThrowsAndIteratorStillReads() {
        QueryCursor<Row> cursor = db.table(TABLE).orderBy("id").cursor();
        java.util.Iterator<Row> it = cursor.iterator();
        assertEquals(1L, it.next().getLong("id"));

        assertThrows(IllegalStateException.class, cursor::isEmpty);

        assertFalse(cursor.isClosed());
        assertEquals(2L, it.next().getLong("id"));
        cursor.close();
    }

    @Test
    void toMapOnConsumedCursorThrows() {
        QueryCursor<Row> cursor = db.table(TABLE).orderBy("id").cursor();
        cursor.toList();

        assertThrows(IllegalStateException.class, () -> cursor.toMap(row -> row.get("id")));
    }

    @Test
    void countOnConsumedCursorThrows() {
        QueryCursor<Row> cursor = db.table(TABLE).orderBy("id").cursor();
        cursor.toList();

        assertThrows(IllegalStateException.class, cursor::count);
    }

    @Test
    void groupByOnConsumedCursorThrows() {
        QueryCursor<Row> cursor = db.table(TABLE).orderBy("id").cursor();
        cursor.toList();

        assertThrows(IllegalStateException.class, () -> cursor.groupBy(row -> row.get("id")));
    }

    @Test
    void pluckFindFirstIsEmptyWhenFirstValueIsNullButGetKeepsNull() {
        EnumerableList<Object> names = db.table(TABLE).where("id", "=", NULL_NAME_ID).pluck("name");

        assertTrue(names.findFirst().isEmpty());
        assertNull(names.get(0));
    }
}
