package org.aristonis.diwan.collection.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.collection.EnumerableList;
import org.junit.jupiter.api.Test;

class EnumerableListsTest {

    private static EnumerableList<String> abc() {
        return EnumerableLists.wrap(new ArrayList<>(Arrays.asList("a", "b", "c")));
    }

    @Test
    void wrapKeepsOrderAndNulls() {
        EnumerableList<String> list = EnumerableLists.wrap(Arrays.asList("b", null, "a"));

        assertEquals(Arrays.asList("b", null, "a"), list);
        assertEquals(3, list.size());
    }

    @Test
    void everyChangeMethodThrows() {
        EnumerableList<String> list = abc();

        assertThrows(UnsupportedOperationException.class, () -> list.add("d"));
        assertThrows(UnsupportedOperationException.class, () -> list.remove(0));
        assertThrows(UnsupportedOperationException.class, list::clear);
        assertThrows(UnsupportedOperationException.class, () -> list.set(0, "z"));
        assertThrows(UnsupportedOperationException.class, () -> list.sort(null));
    }

    @Test
    void wrappedListIsEnumerable() {
        EnumerableList<String> list = abc();

        assertEquals(Map.of("a", 1, "b", 1, "c", 1), list.toMap(s -> s, s -> 1));
        assertEquals("a", list.findFirst().orElseThrow());
    }

    @Test
    void wrapRejectsNull() {
        assertThrows(NullPointerException.class, () -> EnumerableLists.wrap(null));
    }

    @Test
    void wrapDoesNotCopy() {
        List<String> source = new ArrayList<>(List.of("a"));
        EnumerableList<String> list = EnumerableLists.wrap(source);

        source.add("b");

        assertEquals(List.of("a", "b"), list);
    }
}
