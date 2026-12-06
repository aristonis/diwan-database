package org.aristonis.diwan.collection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * A read-only sequence of results that turns into JDK collections.
 *
 * <p>Only {@link #iterator()} is abstract. Every other method is a {@code default} method built
 * on it, so an implementation supplies the iteration and gets the conversions. Methods added to
 * this interface later also arrive as {@code default} methods, so an existing implementation keeps
 * compiling. The package has no dependency on the database packages, so the interface can be
 * implemented anywhere.
 *
 * <p>A default method is never named after a {@code java.util.List}, {@code Collection} or
 * {@code SequencedCollection} method (for example {@code getFirst}, {@code getLast},
 * {@code reversed}, {@code removeIf}, {@code sort}, {@code contains} or {@code size}), so one class
 * can be both a {@code List} and an {@code Enumerable}. Such a class overrides {@link #stream()} and
 * {@link #isEmpty()} to choose the {@code List} versions.
 *
 * <p>Every collection returned by a conversion is a new, unmodifiable collection that keeps
 * {@code null} elements; the sequence itself is not changed.
 *
 * @param <T> the element type
 */
public interface Enumerable<T> extends Iterable<T> {

    /**
     * Returns the elements as a sequential stream.
     *
     * @return a sequential stream over the elements, in iteration order
     */
    default Stream<T> stream() {
        return StreamSupport.stream(spliterator(), false);
    }

    /**
     * Returns the elements as an unmodifiable list.
     *
     * @return a new unmodifiable list in iteration order; it keeps {@code null} elements
     */
    default List<T> toList() {
        List<T> copy = new ArrayList<>();
        for (T element : this) {
            copy.add(element);
        }
        return Collections.unmodifiableList(copy);
    }

    /**
     * Returns the elements as an unmodifiable set.
     *
     * @return a new unmodifiable set in first-seen order; it keeps one {@code null} if present
     */
    default Set<T> toSet() {
        Set<T> copy = new LinkedHashSet<>();
        for (T element : this) {
            copy.add(element);
        }
        return Collections.unmodifiableSet(copy);
    }

    /**
     * Returns the elements keyed by a function of each element.
     *
     * <p>A later element with the same key replaces the earlier value; the key keeps the position
     * of its first appearance.
     *
     * @param key the function that yields the key of an element; it may return {@code null}
     * @param <K> the key type
     * @return a new unmodifiable map in first-seen key order; it allows {@code null} keys and values
     * @throws NullPointerException if {@code key} is {@code null}
     */
    default <K> Map<K, T> toMap(Function<? super T, ? extends K> key) {
        Objects.requireNonNull(key, "key");
        return toMap(key, element -> element);
    }

    /**
     * Returns a map built from a key function and a value function.
     *
     * <p>A later element with the same key replaces the earlier value; the key keeps the position
     * of its first appearance.
     *
     * @param key the function that yields the key of an element; it may return {@code null}
     * @param value the function that yields the value of an element; it may return {@code null}
     * @param <K> the key type
     * @param <V> the value type
     * @return a new unmodifiable map in first-seen key order; it allows {@code null} keys and values
     * @throws NullPointerException if {@code key} or {@code value} is {@code null}
     */
    default <K, V> Map<K, V> toMap(Function<? super T, ? extends K> key,
                                   Function<? super T, ? extends V> value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        Map<K, V> copy = new LinkedHashMap<>();
        for (T element : this) {
            copy.put(key.apply(element), value.apply(element));
        }
        return Collections.unmodifiableMap(copy);
    }

    /**
     * Groups the elements by a function of each element.
     *
     * @param key the function that yields the group key of an element; it may return {@code null}
     * @param <K> the key type
     * @return a new unmodifiable map in first-seen key order, each key holding an unmodifiable list
     *     of its elements in iteration order; a {@code null} key is allowed
     * @throws NullPointerException if {@code key} is {@code null}
     */
    default <K> Map<K, List<T>> groupBy(Function<? super T, ? extends K> key) {
        Objects.requireNonNull(key, "key");
        Map<K, List<T>> groups = new LinkedHashMap<>();
        for (T element : this) {
            groups.computeIfAbsent(key.apply(element), k -> new ArrayList<>()).add(element);
        }
        Map<K, List<T>> result = new LinkedHashMap<>();
        groups.forEach((k, list) -> result.put(k, Collections.unmodifiableList(list)));
        return Collections.unmodifiableMap(result);
    }

    /**
     * Counts the elements.
     *
     * @apiNote The default implementation iterates the whole sequence; an implementation that
     *     knows its size should override it.
     * @return the number of elements
     */
    default long count() {
        long total = 0;
        for (T ignored : this) {
            total++;
        }
        return total;
    }

    /**
     * Tells whether the sequence has no elements.
     *
     * @return {@code true} when the sequence has no elements
     */
    default boolean isEmpty() {
        return !iterator().hasNext();
    }

    /**
     * Returns the first element, if there is one.
     *
     * <p>A Kotlin caller keeps the standard {@code first()} and {@code firstOrNull()} of a list.
     *
     * <p>A {@code null} first element also gives an empty result, because an {@link Optional}
     * cannot hold {@code null}. On a {@link List}, read the element by index to tell an empty
     * sequence from a leading {@code null}.
     *
     * @return the first element, or an empty optional when there is none or the first element is
     *     {@code null}
     */
    default Optional<T> findFirst() {
        java.util.Iterator<T> iterator = iterator();
        return iterator.hasNext() ? Optional.ofNullable(iterator.next()) : Optional.empty();
    }
}
