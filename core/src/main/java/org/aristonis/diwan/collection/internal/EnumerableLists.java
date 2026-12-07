package org.aristonis.diwan.collection.internal;

import java.util.List;
import java.util.Objects;
import org.aristonis.diwan.collection.EnumerableList;

/**
 * Builds read-only enumerable lists over lists Diwan's own code has just built.
 *
 * <p>Not part of the API: public only for Diwan's own modules.
 */
public final class EnumerableLists {

    private EnumerableLists() {}

    /**
     * Returns a read-only enumerable list over the given list without copying it.
     *
     * <p>The caller hands the list over and must not change it afterwards; a later change to the
     * list shows through the returned view.
     *
     * @param <T> the element type
     * @param elements the list to wrap, never {@code null}; may contain {@code null}
     * @return a read-only view of {@code elements}, never {@code null}
     * @throws NullPointerException if {@code elements} is {@code null}
     */
    public static <T> EnumerableList<T> wrap(List<T> elements) {
        return new WrappedEnumerableList<>(Objects.requireNonNull(elements, "elements"));
    }
}
