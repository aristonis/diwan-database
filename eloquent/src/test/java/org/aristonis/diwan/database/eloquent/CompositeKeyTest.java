package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The composite key value: equality across integer widths, defensive copy and refusals. */
class CompositeKeyTest {

    @Test
    void equalAcrossIntegerWidthsWithSameHash() {
        CompositeKey narrow = CompositeKey.of(1, "x");
        CompositeKey wide = CompositeKey.of(1L, "x");

        assertEquals(narrow, wide);
        assertEquals(narrow.hashCode(), wide.hashCode());
    }

    @Test
    void unequalForDifferentValueOrderOrSize() {
        CompositeKey base = CompositeKey.of(1, 2);

        assertNotEquals(base, CompositeKey.of(1, 3));
        assertNotEquals(base, CompositeKey.of(2, 1));
        assertNotEquals(base, CompositeKey.of(1, 2, 3));
        assertNotEquals(base, CompositeKey.of(1));
    }

    @Test
    void emptyOfThrowsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, CompositeKey::of);
    }

    @Test
    void nullElementThrowsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> CompositeKey.of(1, null));
    }

    @Test
    void nullArrayThrowsNullPointer() {
        assertThrows(NullPointerException.class, () -> CompositeKey.of((Object[]) null));
    }

    @Test
    void changingPassedArrayDoesNotChangeKey() {
        Object[] parts = {7, 3};
        CompositeKey key = CompositeKey.of(parts);

        parts[0] = 99;

        assertEquals(7, key.get(0));
        assertEquals(CompositeKey.of(7, 3), key);
    }

    @Test
    void valuesListIsUnmodifiable() {
        CompositeKey key = CompositeKey.of(7, 3);

        assertEquals(Arrays.<Object>asList(7, 3), key.values());
        assertThrows(UnsupportedOperationException.class, () -> key.values().add(1));
        assertThrows(UnsupportedOperationException.class, () -> key.values().set(0, 1));
    }

    @Test
    void getOutOfRangeThrows() {
        CompositeKey key = CompositeKey.of(7, 3);

        assertEquals(2, key.size());
        assertThrows(IndexOutOfBoundsException.class, () -> key.get(2));
        assertThrows(IndexOutOfBoundsException.class, () -> key.get(-1));
    }

    @Test
    void toStringPrintsValuesInOrder() {
        assertEquals("[7, 3]", CompositeKey.of(7, 3).toString());
    }

    @Test
    void worksAsHashSetMember() {
        Set<CompositeKey> keys = new HashSet<>();
        keys.add(CompositeKey.of(1, 2));
        keys.add(CompositeKey.of(1L, 2L));
        keys.add(CompositeKey.of(2, 1));

        assertEquals(2, keys.size());
        assertTrue(keys.contains(CompositeKey.of(2L, 1L)));
    }
}
