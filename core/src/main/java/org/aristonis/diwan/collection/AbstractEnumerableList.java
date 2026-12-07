package org.aristonis.diwan.collection;

import java.util.AbstractList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * Base class for read-only {@link EnumerableList} implementations.
 *
 * <p>A subclass supplies {@link #get(int)} and {@link #size()}. Every method that would change
 * the list throws {@link UnsupportedOperationException}, and {@link #subList(int, int)} returns an
 * unmodifiable view. Every change method is {@code final}, so a subclass cannot make the list
 * writable.
 *
 * <p>The class is not marked {@link java.util.RandomAccess}; a subclass declares it when its
 * {@code get} runs in constant time.
 *
 * <p>{@code removeFirst} and {@code removeLast} refuse like the other change methods. On Java 21
 * and later they override the {@link List} methods of the same name, so an empty list refuses them
 * the same way. {@code reversed()} on Java 21 and later returns a plain read-only {@link List}
 * view, not an {@link EnumerableList}.
 *
 * @param <T> the element type
 */
public abstract class AbstractEnumerableList<T> extends AbstractList<T>
        implements EnumerableList<T> {

    private static final String READ_ONLY = "read-only";

    /**
     * Creates the base state for a subclass.
     */
    protected AbstractEnumerableList() {
        super();
    }

    /**
     * Tells whether the list has no elements.
     *
     * @return {@code true} when {@link #size()} is zero
     */
    @Override
    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Returns an unmodifiable view of a range of this list.
     *
     * @param fromIndex the start of the range, inclusive
     * @param toIndex the end of the range, exclusive
     * @return an unmodifiable view of the range
     * @throws IndexOutOfBoundsException if an index is out of range
     * @throws IllegalArgumentException if {@code fromIndex} is greater than {@code toIndex}
     */
    @Override
    public List<T> subList(int fromIndex, int toIndex) {
        return java.util.Collections.unmodifiableList(super.subList(fromIndex, toIndex));
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @param element ignored
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public final boolean add(T element) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @param index ignored
     * @param element ignored
     * @throws UnsupportedOperationException always
     */
    @Override
    public final void add(int index, T element) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @param elements ignored
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public final boolean addAll(Collection<? extends T> elements) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @param index ignored
     * @param elements ignored
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public final boolean addAll(int index, Collection<? extends T> elements) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @param index ignored
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public final T remove(int index) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @param element ignored
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public final boolean remove(Object element) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @param elements ignored
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public final boolean removeAll(Collection<?> elements) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @param elements ignored
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public final boolean retainAll(Collection<?> elements) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @param filter ignored
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public final boolean removeIf(Predicate<? super T> filter) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @param operator ignored
     * @throws UnsupportedOperationException always
     */
    @Override
    public final void replaceAll(UnaryOperator<T> operator) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @param comparator ignored
     * @throws UnsupportedOperationException always
     */
    @Override
    public final void sort(Comparator<? super T> comparator) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @throws UnsupportedOperationException always
     */
    @Override
    public final void clear() {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @param index ignored
     * @param element ignored
     * @return never returns normally
     * @throws UnsupportedOperationException always
     */
    @Override
    public final T set(int index, T element) {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @return the removed element, which is never returned
     * @throws UnsupportedOperationException always
     */
    public final T removeFirst() {
        throw new UnsupportedOperationException(READ_ONLY);
    }

    /**
     * Always throws, because the list is read-only.
     *
     * @return the removed element, which is never returned
     * @throws UnsupportedOperationException always
     */
    public final T removeLast() {
        throw new UnsupportedOperationException(READ_ONLY);
    }
}
