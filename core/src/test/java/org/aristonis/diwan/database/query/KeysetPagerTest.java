package org.aristonis.diwan.database.query;

import static org.aristonis.diwan.database.query.RecordingConnection.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

class KeysetPagerTest {

    private static final List<String> AB = Arrays.asList("a", "b");
    private static final List<String> ABC = Arrays.asList("a", "b", "c");

    private static final String FIRST_AB = "select * from \"levels\" where \"a\" is not null and \"b\" is not null"
            + " order by \"a\" asc, \"b\" asc limit 2";
    private static final String NEXT_AB = "select * from \"levels\" where \"a\" >= ? and (\"a\" > ? or (\"a\" = ? and (\"b\" > ?)))"
            + " order by \"a\" asc, \"b\" asc limit 2";
    private static final String FIRST_AB_DESC = "select * from \"levels\" where \"a\" is not null and \"b\" is not null"
            + " order by \"a\" desc, \"b\" desc limit 2";
    private static final String NEXT_AB_DESC = "select * from \"levels\" where \"a\" <= ? and (\"a\" < ? or (\"a\" = ? and (\"b\" < ?)))"
            + " order by \"a\" desc, \"b\" desc limit 2";
    private static final String NULL_PART_CHUNK = "The chunkById operation on [levels] was aborted because the [b]"
            + " column is not present in the query result.";
    private static final String QUALIFIED_FIRST_AB = "select * from \"t\" where \"t\".\"a\" is not null"
            + " and \"t\".\"b\" is not null order by \"t\".\"a\" asc, \"t\".\"b\" asc limit 2";
    private static final String QUALIFIED_NEXT_AB = "select * from \"t\" where \"t\".\"a\" >= ? and (\"t\".\"a\" > ?"
            + " or (\"t\".\"a\" = ? and (\"t\".\"b\" > ?))) order by \"t\".\"a\" asc, \"t\".\"b\" asc limit 2";
    private static final String QUALIFIED_FIRST_A = "select * from \"t\" where \"t\".\"a\" is not null"
            + " order by \"t\".\"a\" asc limit 2";

    private final RecordingConnection db = new RecordingConnection();

    private Builder levels() {
        return db.db().table("levels");
    }

    private static Map<String, Object> ab(Object a, Object b) {
        return row("a", a, "b", b);
    }

    private List<String> selects() {
        List<String> sql = new ArrayList<>();
        for (RecordingConnection.Call call : db.calls) {
            sql.add(call.sql());
        }
        return sql;
    }

    private static Predicate<List<Map<String, Object>>> keepGoing() {
        return rows -> true;
    }

    private static List<Object> pairs(List<Map<String, Object>> rows) {
        List<Object> seen = new ArrayList<>();
        for (Map<String, Object> each : rows) {
            seen.add(each.get("a") + ":" + each.get("b"));
        }
        return seen;
    }

    @Test
    void pageOneUsesNotNullPerColumnAndOrdersByEveryColumn() {
        db.returns(FIRST_AB, List.of(ab(1L, 1L)));

        boolean finished = levels().chunkById(2, keepGoing(), AB);

        assertTrue(finished);
        assertEquals(List.of(FIRST_AB), selects());
        assertTrue(db.calls.get(0).bindings().isEmpty());
    }

    @Test
    void pageTwoWritesNestedChainForTwoColumns() {
        db.returns(FIRST_AB, List.of(ab(1L, 1L), ab(7L, 8L)));
        db.returns(NEXT_AB, List.of(ab(9L, 1L)));
        List<Object> seen = new ArrayList<>();

        levels().chunkById(2, rows -> seen.addAll(pairs(rows)) || true, AB);

        assertEquals(List.of(FIRST_AB, NEXT_AB), selects());
        assertEquals(List.of(7L, 7L, 7L, 8L), db.calls.get(1).bindings());
        assertEquals(List.of("1:1", "7:8", "9:1"), seen);
    }

    @Test
    void pageTwoWritesNestedChainForThreeColumns() {
        String first = "select * from \"t\" where \"a\" is not null and \"b\" is not null and \"c\" is not null"
                + " order by \"a\" asc, \"b\" asc, \"c\" asc limit 2";
        String next = "select * from \"t\" where \"a\" >= ? and (\"a\" > ? or (\"a\" = ? and (\"b\" > ? or (\"b\" = ? and"
                + " (\"c\" > ?))))) order by \"a\" asc, \"b\" asc, \"c\" asc limit 2";
        db.returns(first, List.of(row("a", 1L, "b", 2L, "c", 3L), row("a", 4L, "b", 5L, "c", 6L)));
        db.returns(next, List.of(row("a", 4L, "b", 5L, "c", 7L)));

        db.db().table("t").chunkById(2, keepGoing(), ABC);

        assertEquals(List.of(first, next), selects());
        assertEquals(List.of(4L, 4L, 4L, 5L, 5L, 6L), db.calls.get(1).bindings());
    }

    @Test
    void descendingFormsUseLessThanAndDescOrders() {
        db.returns(FIRST_AB_DESC, List.of(ab(9L, 9L), ab(7L, 8L)));
        db.returns(NEXT_AB_DESC, List.of(ab(7L, 1L)));

        levels().chunkByIdDesc(2, keepGoing(), AB);

        assertEquals(List.of(FIRST_AB_DESC, NEXT_AB_DESC), selects());
        assertEquals(List.of(7L, 7L, 7L, 8L), db.calls.get(1).bindings());
        db.calls.clear();
        List<Object> lazy = new ArrayList<>();

        levels().lazyByIdDesc(2, AB).forEach(each -> lazy.add(each.get("a") + ":" + each.get("b")));

        assertEquals(List.of(FIRST_AB_DESC, NEXT_AB_DESC), selects());
        assertEquals(List.of(7L, 7L, 7L, 8L), db.calls.get(1).bindings());
        assertEquals(List.of("9:9", "7:8", "7:1"), lazy);
    }

    @Test
    void descendingPageTwoStartsWithAnUpperBoundOnTheFirstColumn() {
        db.returns(FIRST_AB_DESC, List.of(ab(9L, 9L), ab(7L, 8L)));
        db.returns(NEXT_AB_DESC, List.of());

        levels().chunkByIdDesc(2, keepGoing(), AB);

        assertTrue(selects().get(1).contains("where \"a\" <= ? and (\"a\" < ? or"));
        assertEquals(List.of(7L, 7L, 7L, 8L), db.calls.get(1).bindings());
    }

    @Test
    void existingOrderOnKeyColumnIsReplacedAndOtherOrdersStayFirst() {
        String first = "select * from \"levels\" where \"a\" is not null and \"b\" is not null"
                + " order by \"x\" asc, \"a\" asc, \"b\" asc limit 2";
        db.returns(first, List.of(ab(1L, 1L)));

        levels().orderBy("a", "desc").orderBy("x").chunkById(2, keepGoing(), AB);

        assertEquals(List.of(first), selects());
    }

    @Test
    void offsetAppliesToPageOneOnly() {
        String first = FIRST_AB + " offset 3";
        String next = NEXT_AB + " offset 0";
        db.returns(first, List.of(ab(1L, 1L), ab(1L, 2L)));
        db.returns(next, List.of(ab(2L, 1L)));
        List<Object> seen = new ArrayList<>();

        levels().offset(3).chunkById(2, rows -> seen.addAll(pairs(rows)) || true, AB);

        assertEquals(List.of(first, next), selects());
        assertEquals(List.of("1:1", "1:2", "2:1"), seen);
    }

    @Test
    void queryLimitCapsTheTotal() {
        String next = "select * from \"levels\" where \"a\" >= ? and (\"a\" > ? or (\"a\" = ? and (\"b\" > ?)))"
                + " order by \"a\" asc, \"b\" asc limit 1";
        db.returns(FIRST_AB, List.of(ab(1L, 1L), ab(1L, 2L)));
        db.returns(next, List.of(ab(2L, 1L)));
        List<Object> seen = new ArrayList<>();

        levels().limit(3).chunkById(2, rows -> seen.addAll(pairs(rows)) || true, AB);

        assertEquals(List.of(FIRST_AB, next), selects());
        assertEquals(3, seen.size());
    }

    @Test
    void callbackStopEndsPaging() {
        db.returns(FIRST_AB, List.of(ab(1L, 1L), ab(1L, 2L)));
        db.returns(NEXT_AB, List.of(ab(2L, 1L)));

        boolean finished = levels().chunkById(2, rows -> false, AB);

        assertFalse(finished);
        assertEquals(List.of(FIRST_AB), selects());
    }

    @Test
    void eachByIdVisitsEveryRowInOrder() {
        db.returns(FIRST_AB, List.of(ab(1L, 1L), ab(1L, 2L)));
        db.returns(NEXT_AB, List.of(ab(2L, 1L)));
        List<Object> seen = new ArrayList<>();

        boolean finished = levels().eachById(each -> seen.add(each.get("a") + ":" + each.get("b")), 2, AB);

        assertTrue(finished);
        assertEquals(List.of("1:1", "1:2", "2:1"), seen);
        assertEquals(List.of(FIRST_AB, NEXT_AB), selects());
    }

    @Test
    void lazyByIdFetchesNextPageOnlyWhenNeeded() {
        db.returns(FIRST_AB, List.of(ab(1L, 1L), ab(1L, 2L)));
        db.returns(NEXT_AB, List.of(ab(2L, 1L)));

        Iterator<Map<String, Object>> rows = levels().lazyById(2, AB).iterator();

        assertTrue(db.calls.isEmpty());
        assertEquals(1L, rows.next().get("a"));
        assertEquals(1, db.calls.size());
        assertEquals(2L, rows.next().get("b"));
        assertEquals(1, db.calls.size());
        assertEquals(2L, rows.next().get("a"));
        assertEquals(List.of(FIRST_AB, NEXT_AB), selects());
        assertFalse(rows.hasNext());
    }

    @Test
    void oneColumnListSendsTheSingleColumnSql() {
        String first = "select * from \"users\" where \"id\" is not null order by \"id\" asc limit 2";
        db.returns(first, List.of(row("id", 1L)));
        db.db().table("users").chunkById(2, keepGoing(), Collections.singletonList("id"));
        List<String> listForm = selects();
        db.calls.clear();

        db.db().table("users").chunkById(2, keepGoing(), "id");

        assertEquals(listForm, selects());
        assertEquals(List.of(first), listForm);
    }

    @Test
    void oneColumnListKeepsTheSingleColumnNullMessage() {
        String first = "select * from \"users\" where \"id\" is not null order by \"id\" asc limit 2";
        db.returns(first, List.of(row("id", null)));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> db.db().table("users").chunkById(2, keepGoing(), Collections.singletonList("id")));

        assertEquals("The chunkById operation was aborted because the [id] column is not present in the query result.",
                error.getMessage());
    }

    @Test
    void lastPageShorterThanCountEndsWithoutExtraQuery() {
        db.returns(FIRST_AB, List.of(ab(1L, 1L)));
        List<Object> seen = new ArrayList<>();

        levels().chunkById(2, rows -> seen.addAll(pairs(rows)) || true, AB);

        assertEquals(List.of("1:1"), seen);
        assertEquals(1, db.calls.size());
    }

    @Test
    void columnListIsValidated() {
        List<List<String>> bad = List.of(Collections.emptyList(), Arrays.asList("a", null), Arrays.asList("a", " "),
                Arrays.asList("a", "b", "a"));
        List<String> messages = List.of("columns must not be empty", "columns must not hold a null or blank name",
                "columns must not hold a null or blank name", "columns must not hold a duplicate name [a]");

        assertThrows(NullPointerException.class, () -> levels().chunkById(2, keepGoing(), (List<String>) null));
        assertThrows(NullPointerException.class, () -> levels().chunkByIdDesc(2, keepGoing(), (List<String>) null));
        assertThrows(NullPointerException.class, () -> levels().eachById(each -> true, 2, (List<String>) null));
        assertThrows(NullPointerException.class, () -> levels().lazyById(2, (List<String>) null));
        assertThrows(NullPointerException.class, () -> levels().lazyByIdDesc(2, (List<String>) null));
        for (int i = 0; i < bad.size(); i++) {
            List<String> columns = bad.get(i);
            String message = messages.get(i);
            assertEquals(message, assertThrows(IllegalArgumentException.class,
                    () -> levels().chunkById(2, keepGoing(), columns)).getMessage());
            assertEquals(message, assertThrows(IllegalArgumentException.class,
                    () -> levels().chunkByIdDesc(2, keepGoing(), columns)).getMessage());
            assertEquals(message, assertThrows(IllegalArgumentException.class,
                    () -> levels().eachById(each -> true, 2, columns)).getMessage());
            assertEquals(message, assertThrows(IllegalArgumentException.class,
                    () -> levels().lazyById(2, columns)).getMessage());
            assertEquals(message, assertThrows(IllegalArgumentException.class,
                    () -> levels().lazyByIdDesc(2, columns)).getMessage());
        }
        assertTrue(db.calls.isEmpty());
    }

    @Test
    void countBelowOneIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> levels().chunkById(0, keepGoing(), AB));
        assertThrows(IllegalArgumentException.class, () -> levels().chunkByIdDesc(0, keepGoing(), AB));
        assertThrows(IllegalArgumentException.class, () -> levels().eachById(each -> true, 0, AB));
        assertThrows(IllegalArgumentException.class, () -> levels().lazyById(0, AB));
        assertThrows(IllegalArgumentException.class, () -> levels().lazyByIdDesc(0, AB));
        assertTrue(db.calls.isEmpty());
    }

    @Test
    void nullKeyPartInLastRowThrowsNamingTableAndColumn() {
        db.returns(FIRST_AB, List.of(ab(1L, 1L), ab(9876L, null)));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> levels().chunkById(2, keepGoing(), AB));

        assertEquals(NULL_PART_CHUNK, error.getMessage());
        assertFalse(error.getMessage().contains("9876"));
        assertEquals(1, db.calls.size());
    }

    @Test
    void absentKeyColumnInLastRowThrows() {
        db.returns(FIRST_AB, List.of(ab(1L, 1L), row("a", 2L)));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> levels().chunkById(2, keepGoing(), AB));

        assertEquals(NULL_PART_CHUNK, error.getMessage());
        assertEquals(1, db.calls.size());
    }

    @Test
    void nullKeyPartWithSubqueryFromNamesNoTable() {
        Builder query = db.db().query().fromSub(db.db().table("t"), "s");
        String first = query.clone().whereNotNull("a").whereNotNull("b").orderBy("a").orderBy("b").limit(2).toSql();
        db.returns(first, List.of(ab(1L, 1L), ab(2L, null)));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> query.chunkById(2, keepGoing(), AB));

        assertEquals("The chunkById operation was aborted because the [b] column is not present in the query result.",
                error.getMessage());
        assertEquals(List.of(first), selects());
    }

    @Test
    void nullPartInLastPageStillThrowsAfterCallback() {
        db.returns(FIRST_AB, List.of(ab(1L, null)));
        List<Integer> calls = new ArrayList<>();

        assertThrows(IllegalStateException.class, () -> levels().chunkById(2, rows -> calls.add(rows.size()), AB));

        assertEquals(List.of(1), calls);
    }

    @Test
    void lazyByIdNullPartThrowsFromIterator() {
        db.returns(FIRST_AB, List.of(ab(1L, 1L), ab(2L, null)));
        Iterator<Map<String, Object>> rows = levels().lazyById(2, AB).iterator();

        assertEquals(1L, rows.next().get("a"));
        assertEquals(2L, rows.next().get("a"));
        IllegalStateException error = assertThrows(IllegalStateException.class, rows::hasNext);

        assertEquals("The lazyById operation on [levels] was aborted because the [b] column is not present in the"
                + " query result.", error.getMessage());
        assertEquals(1, db.calls.size());
    }

    @Test
    void firstColumnNullIsNamedBeforeSecond() {
        db.returns(FIRST_AB, List.of(ab(1L, 1L), ab(null, null)));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> levels().chunkById(2, keepGoing(), AB));

        assertEquals("The chunkById operation on [levels] was aborted because the [a] column is not present in the"
                + " query result.", error.getMessage());
    }

    @Test
    void qualifiedKeyColumnsReadTheLastRowUnderTheBareNames() {
        db.returns(QUALIFIED_FIRST_AB, List.of(ab(1L, 1L), ab(7L, 8L)));
        db.returns(QUALIFIED_NEXT_AB, List.of(ab(9L, 1L)));
        List<Object> seen = new ArrayList<>();

        db.db().table("t").chunkById(2, rows -> seen.addAll(pairs(rows)) || true, List.of("t.a", "t.b"));

        assertEquals(List.of(QUALIFIED_FIRST_AB, QUALIFIED_NEXT_AB), selects());
        assertEquals(List.of(7L, 7L, 7L, 8L), db.calls.get(1).bindings());
        assertEquals(List.of("1:1", "7:8", "9:1"), seen);
    }

    @Test
    void qualifiedKeyColumnMissingUnderBothNamesThrowsNamingTheGivenColumn() {
        db.returns(QUALIFIED_FIRST_A, List.of(row("b", 1L), row("b", 2L)));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> db.db().table("t").chunkById(2, keepGoing(), List.of("t.a")));

        assertEquals("The chunkById operation was aborted because the [t.a] column is not present in the"
                + " query result.", error.getMessage());
        assertEquals(1, db.calls.size());
    }
}
