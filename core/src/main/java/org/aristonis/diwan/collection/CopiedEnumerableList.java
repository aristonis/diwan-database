package org.aristonis.diwan.collection;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;

/**
 * The list returned by {@link EnumerableList#of(List)}: a private copy of the source elements.
 *
 * @param <T> the element type
 */
final class CopiedEnumerableList<T> extends AbstractEnumerableList<T> implements RandomAccess {

    private final List<T> elements;

    /**
     * Copies the given elements.
     *
     * @param source the elements to copy
     * @throws NullPointerException if {@code source} is {@code null}
     */
    CopiedEnumerableList(List<? extends T> source) {
        Objects.requireNonNull(source, "elements");
        this.elements = new ArrayList<>(source);
    }

    @Override
    public T get(int index) {
        return elements.get(index);
    }

    @Override
    public int size() {
        return elements.size();
    }
}
