package org.aristonis.diwan.collection;

import java.util.List;
import java.util.stream.Stream;

/**
 * A read-only {@link List} that is also an {@link Enumerable}.
 *
 * <p>Every method that would change the list throws {@link UnsupportedOperationException}. The
 * {@link #stream()}, {@link #count()} and {@link #isEmpty()} methods are resolved here so that the
 * {@code List} and {@code Enumerable} contracts agree. An implementation normally extends
 * {@link AbstractEnumerableList}, which supplies the read-only behaviour, and provides
 * {@code get(int)} and {@code size()}.
 *
 * @param <T> the element type
 */
public interface EnumerableList<T> extends List<T>, Enumerable<T> {

    /**
     * Tells whether the list has no elements.
     *
     * @return {@code true} when the list has no elements
     */
    @Override
    boolean isEmpty();

    /**
     * Returns the elements as a sequential stream.
     *
     * @return a sequential stream over the elements, in list order
     */
    @Override
    default Stream<T> stream() {
        return List.super.stream();
    }

    /**
     * Counts the elements.
     *
     * @return the number of elements, equal to {@link #size()}
     */
    @Override
    default long count() {
        return size();
    }

    /**
     * Returns a read-only list holding a copy of the given elements; it copies unless the list is
     * already one this method returned.
     *
     * <p>The copy keeps {@code null} elements and the order of the source; later changes to the
     * source do not show in the result.
     *
     * @param elements the elements to copy; it may hold {@code null} elements
     * @param <T> the element type
     * @return a new read-only list with the same elements
     * @throws NullPointerException if {@code elements} is {@code null}
     */
    static <T> EnumerableList<T> of(List<? extends T> elements) {
        if (elements instanceof CopiedEnumerableList) {
            @SuppressWarnings("unchecked")
            EnumerableList<T> same = (EnumerableList<T>) elements;
            return same;
        }
        return new CopiedEnumerableList<>(elements);
    }
}
