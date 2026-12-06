package org.aristonis.diwan.collection;

import java.util.stream.Stream;
import java.util.AbstractList;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class EnumerableTest {

    private static Enumerable<String> over(List<String> source) {
        return source::iterator;
    }

    @Test
    void streamKeepsIterationOrder() {
        Enumerable<String> items = over(Arrays.asList("c", "a", "b"));

        List<String> result = items.stream().collect(Collectors.toList());

        assertEquals(Arrays.asList("c", "a", "b"), result);
    }

    @Test
    void toListKeepsOrderAndNulls() {
        Enumerable<String> items = over(Arrays.asList("b", null, "a"));

        List<String> result = items.toList();

        assertEquals(Arrays.asList("b", null, "a"), result);
    }

    @Test
    void toListIsUnmodifiable() {
        List<String> result = over(Arrays.asList("a")).toList();

        assertThrows(UnsupportedOperationException.class, () -> result.add("b"));
    }

    @Test
    void toListIsACopyOfTheSource() {
        List<String> source = new ArrayList<>(Arrays.asList("a", "b"));
        Enumerable<String> items = over(source);

        List<String> result = items.toList();
        source.add("c");

        assertEquals(Arrays.asList("a", "b"), result);
        assertNotSame(source, result);
    }

    @Test
    void toSetKeepsInsertionOrderAndDropsDuplicates() {
        Enumerable<String> items = over(Arrays.asList("b", "a", "b", "c", "a"));

        Set<String> result = items.toSet();

        assertEquals(Arrays.asList("b", "a", "c"), new ArrayList<>(result));
    }

    @Test
    void toSetKeepsANull() {
        Set<String> result = over(Arrays.asList("a", null)).toSet();

        assertTrue(result.contains(null));
        assertEquals(2, result.size());
    }

    @Test
    void toSetIsUnmodifiable() {
        Set<String> result = over(Arrays.asList("a")).toSet();

        assertThrows(UnsupportedOperationException.class, () -> result.add("b"));
    }

    @Test
    void toMapWithKeyMapsEachElementToItself() {
        Enumerable<String> items = over(Arrays.asList("bb", "a", "ccc"));

        Map<Integer, String> result = items.toMap(String::length);

        assertEquals(Arrays.asList(2, 1, 3), new ArrayList<>(result.keySet()));
        assertEquals("a", result.get(1));
    }

    @Test
    void toMapWithKeyLetsALaterElementReplaceTheValueButKeepsTheFirstKeyPosition() {
        Enumerable<String> items = over(Arrays.asList("bb", "a", "cc", "d"));

        Map<Integer, String> result = items.toMap(String::length);

        assertEquals(Arrays.asList(2, 1), new ArrayList<>(result.keySet()));
        assertEquals("cc", result.get(2));
        assertEquals("d", result.get(1));
    }

    @Test
    void toMapWithKeyAndValueAppliesBothFunctions() {
        Enumerable<String> items = over(Arrays.asList("bb", "a"));

        Map<Integer, String> result = items.toMap(String::length, String::toUpperCase);

        assertEquals("BB", result.get(2));
        assertEquals("A", result.get(1));
        assertEquals(Arrays.asList(2, 1), new ArrayList<>(result.keySet()));
    }

    @Test
    void toMapWithKeyAndValueReplacesValueOnDuplicateKeyKeepingPosition() {
        Enumerable<String> items = over(Arrays.asList("a", "bb", "c"));

        Map<Integer, String> result = items.toMap(String::length, String::toUpperCase);

        assertEquals(Arrays.asList(1, 2), new ArrayList<>(result.keySet()));
        assertEquals("C", result.get(1));
    }

    @Test
    void toMapAllowsNullKeyAndNullValue() {
        Enumerable<String> items = over(Arrays.asList("a", "b"));

        Map<String, String> result = items.toMap(s -> s.equals("a") ? null : s, s -> null);

        assertTrue(result.containsKey(null));
        assertTrue(result.containsKey("b"));
        assertNull(result.get(null));
        assertNull(result.get("b"));
    }

    @Test
    void toMapIsUnmodifiable() {
        Enumerable<String> items = over(Arrays.asList("a"));

        Map<Integer, String> single = items.toMap(String::length);
        Map<Integer, String> pair = items.toMap(String::length, s -> s);

        assertThrows(UnsupportedOperationException.class, () -> single.put(5, "x"));
        assertThrows(UnsupportedOperationException.class, () -> pair.put(5, "x"));
    }

    @Test
    void groupByKeepsFirstSeenKeyOrderAndElementOrder() {
        Enumerable<String> items = over(Arrays.asList("bb", "a", "cc", "d", "eee"));

        Map<Integer, List<String>> result = items.groupBy(String::length);

        assertEquals(Arrays.asList(2, 1, 3), new ArrayList<>(result.keySet()));
        assertEquals(Arrays.asList("bb", "cc"), result.get(2));
        assertEquals(Arrays.asList("a", "d"), result.get(1));
    }

    @Test
    void groupByReturnsUnmodifiableMapAndLists() {
        Map<Integer, List<String>> result = over(Arrays.asList("a")).groupBy(String::length);

        assertThrows(UnsupportedOperationException.class, () -> result.put(9, new ArrayList<>()));
        assertThrows(UnsupportedOperationException.class, () -> result.get(1).add("b"));
    }

    @Test
    void groupByAllowsANullKey() {
        Enumerable<String> items = over(Arrays.asList("a", "b", "c"));

        Map<String, List<String>> result = items.groupBy(s -> s.equals("b") ? null : "k");

        assertEquals(Arrays.asList("b"), result.get(null));
        assertEquals(Arrays.asList("a", "c"), result.get("k"));
    }

    @Test
    void countAndIsEmptyDescribeANonEmptySequence() {
        Enumerable<String> items = over(Arrays.asList("a", "b", "c"));

        assertEquals(3L, items.count());
        assertFalse(items.isEmpty());
    }

    @Test
    void countAndIsEmptyDescribeAnEmptySequence() {
        Enumerable<String> items = over(new ArrayList<>());

        assertEquals(0L, items.count());
        assertTrue(items.isEmpty());
    }

    @Test
    void nullFunctionsAreRefused() {
        Enumerable<String> items = over(Arrays.asList("a"));

        assertThrows(NullPointerException.class, () -> items.toMap(null));
        assertThrows(NullPointerException.class, () -> items.toMap(null, s -> s));
        assertThrows(NullPointerException.class, () -> items.toMap(s -> s, null));
        assertThrows(NullPointerException.class, () -> items.groupBy(null));
    }

    private static final class NamesList extends AbstractList<String> implements Enumerable<String> {

        private final List<String> names;

        NamesList(String... names) {
            this.names = Arrays.asList(names);
        }

        @Override
        public String get(int index) {
            return names.get(index);
        }

        @Override
        public int size() {
            return names.size();
        }

        @Override
        public Stream<String> stream() {
            return super.stream();
        }
    }

    @Test
    void aListCanAlsoBeAnEnumerable() {
        NamesList names = new NamesList("ann", "bob", "cy");

        assertEquals(Arrays.asList("ann", "bob", "cy"), names.toList());
        assertEquals(Map.of("a", "ann", "b", "bob", "c", "cy"), names.toMap(name -> name.substring(0, 1)));
        assertEquals(3L, names.count());
    }

    @Test
    void firstOfEmptyIsEmpty() {
        assertTrue(over(new ArrayList<>()).findFirst().isEmpty());
    }

    @Test
    void firstReturnsTheFirstElement() {
        assertEquals("a", over(Arrays.asList("a", "b")).findFirst().get());
    }

    @Test
    void firstOfANullFirstElementIsEmpty() {
        assertTrue(over(Arrays.asList(null, "b")).findFirst().isEmpty());
    }

    @Test
    void firstWorksOnAnEnumerableList() {
        assertEquals("x", EnumerableList.of(Arrays.asList("x", "y")).findFirst().get());
    }
}
