package org.aristonis.diwan.database.pgsql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.LoggedQuery;
import org.aristonis.diwan.database.Row;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.aristonis.diwan.database.query.Builder;
import org.aristonis.diwan.database.query.Cursor;
import org.aristonis.diwan.database.query.CursorPage;
import org.aristonis.diwan.database.query.QueryFactory;
import org.junit.jupiter.api.Test;

/** Cursor pages over two order columns against a real PostgreSQL: the bound on the first column drops no row. */
class PostgresCursorBoundTest {

    private static final int PAGE = 2;

    private static QueryFactory scores() {
        Connection connection = PostgresServer.newDatabase();
        PostgresSchema.of(connection).create("scores", t -> {
            t.id();
            t.string("team");
            t.integer("score");
        });
        QueryFactory db = PostgresQuery.of(connection);
        String[] teams = {"a", "a", "a", "b", "b", "c", "c", "c", "d"};
        int[] points = {5, 9, 5, 1, 7, 3, 8, 8, 2};
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < teams.length; i++) {
            rows.add(Map.of("team", teams[i], "score", points[i]));
        }
        db.table("scores").insert(rows);
        return db;
    }

    private static List<Object> ids(List<Row> rows) {
        return rows.stream().map(row -> ((Number) row.get("id")).longValue()).map(Object.class::cast).toList();
    }

    private static List<List<Object>> walkForward(Supplier<Builder> query, List<CursorPage> pagesOut) {
        List<List<Object>> pages = new ArrayList<>();
        CursorPage page = query.get().cursorPaginate(PAGE);
        pagesOut.add(page);
        pages.add(ids(page.items()));
        while (page.nextCursor().isPresent()) {
            page = query.get().cursorPaginate(PAGE, Cursor.decode(page.nextCursor().get().encode()));
            pagesOut.add(page);
            pages.add(ids(page.items()));
        }
        return pages;
    }

    private static List<Object> flatten(List<List<Object>> pages) {
        return pages.stream().flatMap(List::stream).toList();
    }

    @Test
    void mixedDirectionsWalkForwardAndBackMatchTheUnpaginatedQuery() {
        QueryFactory db = scores();
        Supplier<Builder> query = () -> db.table("scores").orderBy("team").orderByDesc("score").orderBy("id");
        List<Object> expected = ids(query.get().get());
        List<CursorPage> pages = new ArrayList<>();

        List<List<Object>> forward = walkForward(query, pages);
        List<List<Object>> backward = new ArrayList<>();
        CursorPage page = pages.get(pages.size() - 1);
        backward.add(ids(page.items()));
        while (page.previousCursor().isPresent()) {
            page = query.get().cursorPaginate(PAGE, Cursor.decode(page.previousCursor().get().encode()));
            backward.add(ids(page.items()));
        }

        assertEquals(expected, flatten(forward));
        List<List<Object>> reversed = new ArrayList<>(forward);
        Collections.reverse(reversed);
        assertEquals(reversed, backward);
    }

    @Test
    void bothColumnsDescendingWalkForwardMatchesTheUnpaginatedQuery() {
        QueryFactory db = scores();
        Supplier<Builder> query = () -> db.table("scores").orderByDesc("team").orderByDesc("score").orderByDesc("id");

        List<List<Object>> forward = walkForward(query, new ArrayList<>());

        assertEquals(ids(query.get().get()), flatten(forward));
    }

    @Test
    void unionOfTwoSelectsWalkForwardMatchesTheUnpaginatedUnion() {
        QueryFactory db = scores();
        Supplier<Builder> query = () -> {
            Builder union = db.table("scores").select("id", "team", "score").where("score", "<", 6);
            union.union(db.table("scores").select("id", "team", "score").where("score", ">=", 6));
            return union.orderBy("team").orderByDesc("score").orderBy("id");
        };

        List<List<Object>> forward = walkForward(query, new ArrayList<>());

        assertEquals(9, flatten(forward).size());
        assertEquals(ids(query.get().get()), flatten(forward));
    }

    @Test
    void nextPageQueryCarriesThePlainBoundBeforeTheChain() {
        QueryFactory db = scores();
        Supplier<Builder> query = () -> db.table("scores").orderBy("team").orderByDesc("score");
        CursorPage first = query.get().cursorPaginate(PAGE);
        db.connection().events().enableQueryLog();

        query.get().cursorPaginate(PAGE, Cursor.decode(first.nextCursor().orElseThrow().encode()));

        LoggedQuery entry = db.connection().events().getQueryLog().get(0);
        assertTrue(entry.sql().contains("\"team\" >= ?"), entry.sql());
        assertTrue(entry.sql().indexOf("\"team\" >= ?") < entry.sql().indexOf("\"team\" > ?"), entry.sql());
    }
}
