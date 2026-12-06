package org.aristonis.diwan.collection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class EnumerableListTest {

    private static final class ArrayBacked extends AbstractEnumerableList<String> {
        private final String[] items;

        ArrayBacked(String... items) {
            this.items = items;
        }

        @Override
        public String get(int index) {
            return items[index];
        }

        @Override
        public int size() {
            return items.length;
        }
    }

    private static EnumerableList<String> abc() {
        return EnumerableList.of(Arrays.asList("a", "b", "c"));
    }

    private static void assertReadOnly(EnumerableList<String> list) {
        List<Runnable> mutators = Arrays.asList(
                () -> list.add("x"),
                () -> list.add(0, "x"),
                () -> list.addAll(Arrays.asList("x")),
                () -> list.addAll(0, Arrays.asList("x")),
                () -> list.remove(0),
                () -> list.remove("a"),
                () -> list.remove("absent"),
                () -> list.removeAll(Arrays.asList("a")),
                () -> list.retainAll(Arrays.asList("a")),
                () -> list.removeIf(e -> true),
                () -> list.removeIf(e -> false),
                () -> list.replaceAll(e -> e),
                () -> list.sort(null),
                () -> list.set(0, "x"));
        for (Runnable mutator : mutators) {
            assertThrows(UnsupportedOperationException.class, mutator::run);
        }
    }

    @Test
    void ofCopiesTheSource() {
        List<String> source = new ArrayList<>(Arrays.asList("a", "b"));

        EnumerableList<String> list = EnumerableList.of(source);
        source.add("c");

        assertEquals(Arrays.asList("a", "b"), list);
    }

    @Test
    void ofKeepsOrderAndNulls() {
        EnumerableList<String> list = EnumerableList.of(Arrays.asList("b", null, "a"));

        assertEquals(Arrays.asList("b", null, "a"), list);
    }

    @Test
    void ofNullListThrows() {
        assertThrows(NullPointerException.class, () -> EnumerableList.of(null));
    }

    @Test
    void isAListAndAnEnumerable() {
        EnumerableList<String> list = abc();

        assertEquals("b", list.get(1));
        assertEquals(3, list.size());
        assertEquals(2, list.indexOf("c"));
        assertEquals(Map.of("a", "a", "b", "b", "c", "c"), list.toMap(e -> e));
        assertEquals(Map.of(1, Arrays.asList("a", "b", "c")), list.groupBy(e -> 1));
        assertEquals(Set.of("a", "b", "c"), list.toSet());
    }

    @Test
    void streamFollowsListOrder() {
        assertEquals(Arrays.asList("a", "b", "c"), abc().stream().collect(Collectors.toList()));
    }

    @Test
    void countEqualsSize() {
        assertEquals(3L, abc().count());
    }

    @Test
    void isEmptyReportsEmptyAndNonEmpty() {
        assertTrue(EnumerableList.of(Collections.<String>emptyList()).isEmpty());
        assertFalse(abc().isEmpty());
    }

    @Test
    void everyMutatorThrows() {
        assertReadOnly(abc());
    }

    @Test
    void clearOnAnEmptyListThrows() {
        EnumerableList<String> empty = EnumerableList.of(Collections.<String>emptyList());

        assertThrows(UnsupportedOperationException.class, empty::clear);
    }

    @Test
    void clearThrows() {
        assertThrows(UnsupportedOperationException.class, abc()::clear);
    }

    @Test
    void subListIsReadOnly() {
        List<String> sub = abc().subList(0, 2);

        assertEquals(Arrays.asList("a", "b"), sub);
        assertThrows(UnsupportedOperationException.class, () -> sub.add("x"));
        assertThrows(UnsupportedOperationException.class, () -> sub.set(0, "x"));
        assertThrows(UnsupportedOperationException.class, sub::clear);
    }

    @Test
    void abstractBaseRefusesEveryMutator() {
        assertReadOnly(new ArrayBacked("a", "b", "c"));
        assertThrows(UnsupportedOperationException.class, new ArrayBacked()::clear);
    }

    @Test
    void abstractBaseSubListIsReadOnly() {
        List<String> sub = new ArrayBacked("a", "b", "c").subList(1, 3);

        assertEquals(Arrays.asList("b", "c"), sub);
        assertThrows(UnsupportedOperationException.class, () -> sub.add("x"));
    }

    @Test
    void abstractBaseConverts() {
        ArrayBacked list = new ArrayBacked("a", "b", "c");

        assertEquals(Arrays.asList("a", "b", "c"), list.toList());
        assertEquals(Set.of("a", "b", "c"), list.toSet());
        assertEquals(3L, list.count());
        assertEquals("a", list.findFirst().get());
        assertFalse(list.isEmpty());
        assertTrue(new ArrayBacked().isEmpty());
        assertEquals(Arrays.asList("a", "b", "c"), list.stream().collect(Collectors.toList()));
    }

    @Test
    void equalsAndHashCodeFollowListRules() {
        EnumerableList<String> list = abc();
        List<String> plain = Arrays.asList("a", "b", "c");

        assertEquals(plain, list);
        assertEquals(list, plain);
        assertEquals(plain.hashCode(), list.hashCode());
        assertEquals(plain, new ArrayBacked("a", "b", "c"));
        assertEquals(plain.hashCode(), new ArrayBacked("a", "b", "c").hashCode());
        assertFalse(list.equals(Arrays.asList("a", "b")));
    }

    @Test
    void iteratorRemoveThrows() {
        java.util.Iterator<String> it = abc().iterator();
        it.next();

        assertThrows(UnsupportedOperationException.class, it::remove);
    }

    @Test
    void listIteratorSetThrows() {
        java.util.ListIterator<String> it = abc().listIterator();
        it.next();

        assertThrows(UnsupportedOperationException.class, () -> it.set("z"));
    }

    @Test
    void listIteratorAddThrows() {
        java.util.ListIterator<String> it = abc().listIterator();
        it.next();

        assertThrows(UnsupportedOperationException.class, () -> it.add("z"));
    }

    @Test
    void nestedSubListClearThrows() {
        List<String> nested = abc().subList(0, 2).subList(0, 1);

        assertThrows(UnsupportedOperationException.class, nested::clear);
    }

    @Test
    void replaceAllOnEmptyListThrows() {
        EnumerableList<String> empty = EnumerableList.of(new ArrayList<String>());

        assertThrows(UnsupportedOperationException.class, () -> empty.replaceAll(s -> s));
    }

    @Test
    void sortNullOnEmptyListThrows() {
        EnumerableList<String> empty = EnumerableList.of(new ArrayList<String>());

        assertThrows(UnsupportedOperationException.class, () -> empty.sort(null));
    }

    @Test
    void collectionsSortThrows() {
        EnumerableList<String> list = EnumerableList.of(Arrays.asList("b", "a"));

        assertThrows(UnsupportedOperationException.class, () -> Collections.sort(list));
    }

    @Test
    void removeFirstThrowsOnEmptyAndNonEmpty() {
        AbstractEnumerableList<String> empty = new ArrayBacked();
        AbstractEnumerableList<String> full = new ArrayBacked("a", "b");

        assertThrows(UnsupportedOperationException.class, empty::removeFirst);
        assertThrows(UnsupportedOperationException.class, full::removeFirst);
    }

    @Test
    void removeLastThrowsOnEmptyAndNonEmpty() {
        AbstractEnumerableList<String> empty = new ArrayBacked();
        AbstractEnumerableList<String> full = new ArrayBacked("a", "b");

        assertThrows(UnsupportedOperationException.class, empty::removeLast);
        assertThrows(UnsupportedOperationException.class, full::removeLast);
    }

    @Test
    void ofReturnsSameInstanceForAnEnumerableList() {
        EnumerableList<String> list = abc();

        org.junit.jupiter.api.Assertions.assertSame(list, EnumerableList.of(list));
    }
}
