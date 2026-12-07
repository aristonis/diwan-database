package org.aristonis.diwan.database.eloquent;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * An immutable, ordered list of values that identifies one row of a composite-key model.
 *
 * <p>Instances are safe to share across threads. A composite-key model path accepts a
 * {@code CompositeKey}; never pass one to a single-key model, which refuses it.
 */
public final class CompositeKey {

    private final Object[] values;

    private CompositeKey(Object[] values) {
        this.values = values;
    }

    /**
     * Creates a key from its values, in key-column order.
     *
     * @param values the values, copied; never {@code null}, never empty, no {@code null} element
     * @return the key, never {@code null}
     * @throws NullPointerException if {@code values} is {@code null}
     * @throws IllegalArgumentException if {@code values} is empty or holds a {@code null}
     */
    public static CompositeKey of(Object... values) {
        Objects.requireNonNull(values, "values");
        if (values.length == 0) {
            throw new IllegalArgumentException("CompositeKey needs at least one value and no null value");
        }
        for (Object value : values) {
            if (value == null) {
                throw new IllegalArgumentException("CompositeKey needs at least one value and no null value");
            }
        }
        return new CompositeKey(values.clone());
    }

    /**
     * Returns how many values the key holds.
     *
     * @return the number of values, at least 1
     */
    public int size() {
        return values.length;
    }

    /**
     * Returns the value at a position.
     *
     * @param index the position, from 0
     * @return the value, never {@code null}
     * @throws IndexOutOfBoundsException if {@code index} is outside the key
     */
    public Object get(int index) {
        if (index < 0 || index >= values.length) {
            throw new IndexOutOfBoundsException("Index " + index + " out of bounds for length " + values.length);
        }
        return values[index];
    }

    /**
     * Returns the values in key-column order.
     *
     * @return the values, unmodifiable, never {@code null}
     */
    public List<Object> values() {
        return Collections.unmodifiableList(Arrays.asList(values));
    }

    /**
     * Returns whether another object is a key with the same values.
     *
     * @implSpec whole numbers of any width compare by value, other values by {@code equals}.
     * @param other the object to compare, may be {@code null}
     * @return {@code true} when {@code other} is a {@code CompositeKey} with equal values in the same order
     */
    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (other == null || other.getClass() != CompositeKey.class) {
            return false;
        }
        Object[] that = ((CompositeKey) other).values;
        if (that.length != values.length) {
            return false;
        }
        for (int i = 0; i < values.length; i++) {
            if (!AttributeValues.sameKey(values[i], that[i])) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns a hash code that agrees with {@link #equals}.
     *
     * @implSpec whole numbers of any width hash by value, other values by {@code hashCode}.
     * @return the hash code
     */
    @Override
    public int hashCode() {
        int hash = 1;
        for (Object value : values) {
            hash = 31 * hash + AttributeValues.keyHash(value);
        }
        return hash;
    }

    /**
     * Returns the values as text, such as {@code [7, 3]}.
     *
     * @return the text form, never {@code null}
     */
    @Override
    public String toString() {
        return Arrays.toString(values);
    }
}
