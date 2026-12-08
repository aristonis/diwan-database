package org.aristonis.diwan.database;

import org.aristonis.diwan.collection.EnumerableList;
import org.aristonis.diwan.collection.ItemNotFoundException;
import org.aristonis.diwan.collection.MultipleItemsFoundException;
import org.aristonis.diwan.database.internal.ResultRows;
import java.util.ListIterator;
import java.util.Iterator;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** A read-only list of result rows: List behaviour, column helpers and the Enumerable conversions. */
class RowsTest {

    private static Map<String, Object> map(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private static Rows sample() {
        return Rows.of(List.of(
                map("id", 1, "name", "ann"),
                map("id", 2, "name", "bob"),
                map("id", 3, "name", "cy")));
    }

    @Test
    void ofKeepsRowOrderAndExposesListAccess() {
        Rows rows = sample();

        assertEquals(3, rows.size());
        assertEquals(1, rows.get(0).get("id"));
        assertEquals(3, rows.get(2).get("id"));
        assertEquals(1, rows.indexOf(rows.get(1)));
    }

    @Test
    void ofCopiesTheSourceMapsAndList() {
        Map<String, Object> source = map("id", 1);
        List<Map<String, Object>> list = new ArrayList<>(List.of(source));
        Rows rows = Rows.of(list);

        source.put("id", 99);
        list.add(map("id", 2));

        assertEquals(1, rows.size());
        assertEquals(1, rows.get(0).get("id"));
    }

    @Test
    void valuesKeepsRowOrderAndNulls() {
        Rows rows = Rows.of(Arrays.asList(map("a", 1), map("a", null), map("a", 3)));

        assertEquals(Arrays.asList(1, null, 3), rows.values("a"));
    }

    @Test
    void valuesResultIsReadOnly() {
        List<Object> values = sample().values("id");

        assertThrows(UnsupportedOperationException.class, () -> values.add(4));
    }

    @Test
    void ofRejectsANullList() {
        assertThrows(NullPointerException.class, () -> Rows.of(null));
    }

    @Test
    void anEmptyRowsRefusesChangesThatTouchNoElement() {
        Rows rows = Rows.of(List.of());

        assertThrows(UnsupportedOperationException.class, rows::clear);
        assertThrows(UnsupportedOperationException.class, () -> rows.addAll(List.of()));
        assertThrows(UnsupportedOperationException.class, () -> rows.removeIf(row -> true));
        assertThrows(UnsupportedOperationException.class, () -> rows.sort(null));
    }

    @Test
    void everyMutatorThrowsUnsupportedOperation() {
        Rows rows = sample();
        Row extra = Row.of(map("id", 9));

        assertThrows(UnsupportedOperationException.class, () -> rows.add(extra));
        assertThrows(UnsupportedOperationException.class, () -> rows.remove(0));
        assertThrows(UnsupportedOperationException.class, () -> rows.remove(extra));
        assertThrows(UnsupportedOperationException.class, () -> rows.set(0, extra));
        assertThrows(UnsupportedOperationException.class, rows::clear);
        assertThrows(UnsupportedOperationException.class, () -> rows.addAll(List.of(extra)));
    }

    @Test
    void valuesListsEachRowsValueKeepingOrderAndNulls() {
        Rows rows = Rows.of(List.of(map("n", "a"), map("n", null), map("n", "c")));

        assertEquals(Arrays.asList("a", null, "c"), rows.values("n"));
    }

    @Test
    void valuesListIsUnmodifiable() {
        List<Object> values = sample().values("id");

        assertThrows(UnsupportedOperationException.class, () -> values.add(4));
    }

    @Test
    void valuesOnAMissingColumnThrowsIllegalArgument() {
        Rows rows = sample();

        assertThrows(IllegalArgumentException.class, () -> rows.values("nope"));
    }

    @Test
    void keyedMapsKeyColumnToValueColumnInOrder() {
        Map<Object, Object> keyed = sample().keyed("id", "name");

        assertEquals(Arrays.asList(1, 2, 3), List.copyOf(keyed.keySet()));
        assertEquals("bob", keyed.get(2));
    }

    @Test
    void keyedLetsALaterRowReplaceTheValueAtTheFirstPosition() {
        Rows rows = Rows.of(List.of(
                map("k", "a", "v", 1), map("k", "b", "v", 2), map("k", "a", "v", 3)));

        Map<Object, Object> keyed = rows.keyed("k", "v");

        assertEquals(Arrays.asList("a", "b"), List.copyOf(keyed.keySet()));
        assertEquals(3, keyed.get("a"));
    }

    @Test
    void keyedMapIsUnmodifiable() {
        Map<Object, Object> keyed = sample().keyed("id", "name");

        assertThrows(UnsupportedOperationException.class, () -> keyed.put(9, "x"));
    }

    @Test
    void keyedOnAMissingColumnThrowsIllegalArgument() {
        Rows rows = sample();

        assertThrows(IllegalArgumentException.class, () -> rows.keyed("nope", "name"));
        assertThrows(IllegalArgumentException.class, () -> rows.keyed("id", "nope"));
    }

    @Test
    void toMapsReturnsEachRowsMapInOrder() {
        Rows rows = Rows.of(List.of(map("id", 1), map("id", 2)));

        List<Map<String, Object>> maps = rows.toMaps();

        assertEquals(List.of(Map.of("id", 1), Map.of("id", 2)), maps);
        assertThrows(UnsupportedOperationException.class, () -> maps.add(Map.of()));
    }

    @Test
    void streamTraversesRowsInOrder() {
        List<Object> ids = sample().stream().map(r -> r.get("id")).collect(Collectors.toList());

        assertEquals(Arrays.asList(1, 2, 3), ids);
    }

    @Test
    void toListReturnsAnUnmodifiableCopyInOrder() {
        Rows rows = sample();

        List<Row> list = rows.toList();

        assertEquals(3, list.size());
        assertEquals(rows.get(0), list.get(0));
        assertThrows(UnsupportedOperationException.class, () -> list.add(rows.get(0)));
    }

    @Test
    void toMapIndexesRowsByAKeyFunction() {
        Rows rows = sample();

        Map<Object, Row> byId = rows.toMap(row -> row.get("id"));

        assertEquals(Arrays.asList(1, 2, 3), List.copyOf(byId.keySet()));
        assertEquals("bob", byId.get(2).get("name"));
    }

    @Test
    void groupByCollectsRowsPerKeyInFirstSeenOrder() {
        Rows rows = Rows.of(List.of(
                map("g", "x", "id", 1), map("g", "y", "id", 2), map("g", "x", "id", 3)));

        Map<Object, List<Row>> groups = rows.groupBy(row -> row.get("g"));

        assertEquals(Arrays.asList("x", "y"), List.copyOf(groups.keySet()));
        assertEquals(2, groups.get("x").size());
        assertEquals(3, groups.get("x").get(1).get("id"));
    }

    @Test
    void countEqualsSize() {
        Rows rows = sample();

        assertEquals(rows.size(), rows.count());
    }

    @Test
    void emptyRowsReportEmpty() {
        Rows rows = Rows.of(List.of());

        assertTrue(rows.isEmpty());
        assertEquals(0, rows.count());
        assertFalse(sample().isEmpty());
    }

    @Test
    void rowsAreEqualToAnotherRowsWithEqualRowsPerTheListContract() {
        Rows first = Rows.of(List.of(map("id", 1), map("id", 2)));
        Rows second = Rows.of(List.of(map("id", 1), map("id", 2)));

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    void everyMutationPathThrows() {
        Rows rows = sample();

        assertThrows(UnsupportedOperationException.class, () -> rows.subList(0, 1).clear());
        assertThrows(UnsupportedOperationException.class, () -> rows.subList(0, 1).add(Row.of(map("id", 9))));
        assertThrows(UnsupportedOperationException.class, () -> {
            Iterator<Row> iterator = rows.iterator();
            iterator.next();
            iterator.remove();
        });
        assertThrows(UnsupportedOperationException.class, () -> {
            ListIterator<Row> iterator = rows.listIterator();
            iterator.next();
            iterator.set(Row.of(map("id", 9)));
        });
        assertThrows(UnsupportedOperationException.class, () -> rows.sort(null));
        assertThrows(UnsupportedOperationException.class, () -> Collections.reverse(rows));
        assertEquals(3, rows.size());
    }

    @Test
    void aUserImplementedRowIsReadByValuesAndToMaps() {
        Rows rows = ResultRows.wrapRows(List.of(
                new MapBackedRow(map("id", 1, "name", "ann")),
                new MapBackedRow(map("id", 2, "name", "bob"))));

        assertEquals(List.of("ann", "bob"), rows.values("name"));
        assertEquals(List.of(map("id", 1, "name", "ann"), map("id", 2, "name", "bob")), rows.toMaps());
    }

    @Test
    void rowsSoleReturnsTheOnlyRow() {
        Rows rows = Rows.of(List.of(map("id", 1)));

        assertEquals(1, rows.sole().get("id"));
    }

    @Test
    void rowsSoleOnEmptyThrowsItemNotFound() {
        Rows rows = Rows.of(List.of());

        assertThrows(ItemNotFoundException.class, rows::sole);
    }

    @Test
    void rowsSoleOnManyThrowsMultipleItemsFound() {
        Rows rows = sample();

        assertThrows(MultipleItemsFoundException.class, rows::sole);
    }

    @Test
    void rowsFindFirstWithAPredicateReturnsTheFirstMatch() {
        Rows rows = sample();

        Optional<Row> found = rows.findFirst(row -> (Integer) row.get("id") > 1);

        assertEquals(2, found.orElseThrow().get("id"));
    }

    @Test
    void rowsContainsWhereReportsAMatch() {
        Rows rows = sample();

        assertTrue(rows.containsWhere(row -> "bob".equals(row.get("name"))));
        assertFalse(rows.containsWhere(row -> "zed".equals(row.get("name"))));
    }

    @Test
    void rowsFirstOrFailOnEmptyThrowsItemNotFound() {
        Rows rows = Rows.of(List.of());

        assertThrows(ItemNotFoundException.class, rows::firstOrFail);
    }

    @Test
    void valuesOnEmptyRowsIsEmpty() {
        Rows rows = Rows.of(List.of());

        EnumerableList<Object> values = rows.values("x");

        assertTrue(values.isEmpty());
        assertFalse(values.findFirst().isPresent());
        assertThrows(ItemNotFoundException.class, values::sole);
    }

    private static final class MapBackedRow implements Row {

        private final Map<String, Object> values;

        MapBackedRow(Map<String, Object> values) {
            this.values = new LinkedHashMap<>(values);
        }

        @Override
        public Object get(String column) {
            return values.get(column);
        }

        @Override
        public <T> T get(String column, Class<T> type) {
            return type.cast(values.get(column));
        }

        @Override
        public String getString(String column) {
            return (String) values.get(column);
        }

        @Override
        public Integer getInt(String column) {
            return (Integer) values.get(column);
        }

        @Override
        public Long getLong(String column) {
            return (Long) values.get(column);
        }

        @Override
        public Double getDouble(String column) {
            return (Double) values.get(column);
        }

        @Override
        public java.math.BigDecimal getBigDecimal(String column) {
            return (java.math.BigDecimal) values.get(column);
        }

        @Override
        public Boolean getBoolean(String column) {
            return (Boolean) values.get(column);
        }

        @Override
        public boolean has(String column) {
            return values.containsKey(column);
        }

        @Override
        public List<String> columns() {
            return new ArrayList<>(values.keySet());
        }

        @Override
        public Map<String, Object> toMap() {
            return new LinkedHashMap<>(values);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Row && toMap().equals(((Row) other).toMap());
        }

        @Override
        public int hashCode() {
            return toMap().hashCode();
        }

        @Override
        public String toString() {
            return toMap().toString();
        }
    }
}
