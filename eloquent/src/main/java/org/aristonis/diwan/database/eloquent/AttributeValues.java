package org.aristonis.diwan.database.eloquent;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import org.aristonis.diwan.database.eloquent.casts.CastValues;

/** Conversions and comparisons of raw attribute values, shared by the model layers. */
final class AttributeValues {

    private static final Pattern NUMERIC = Pattern.compile("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?");

    private AttributeValues() {
    }

    /**
     * Returns whether a changed value equals its original as Laravel's dirty check sees it,
     * without casts. Never throws.
     */
    static boolean equivalent(Object current, Object original, String dateFormat) {
        if (current == original) {
            return true;
        }
        if (current == null || original == null) {
            return false;
        }
        if (current instanceof byte[] && original instanceof byte[]) {
            return Arrays.equals((byte[]) current, (byte[]) original);
        }
        if (isTemporal(current) || isTemporal(original)) {
            Instant a = tryInstant(current, dateFormat);
            Instant b = tryInstant(original, dateFormat);
            return a != null && a.equals(b);
        }
        if (isNumeric(current) && isNumeric(original)) {
            // Laravel compares numeric values as strings (strcmp): 1, 1.0 and "1" match, "1.0" does not.
            return numericText(current).equals(numericText(original));
        }
        return current.equals(original);
    }

    /** Returns whether two keys are the same: equal, or integral numbers of the same value. */
    static boolean sameKey(Object a, Object b) {
        if (a == null || b == null) {
            return false;
        }
        if (isIntegral(a) && isIntegral(b)) {
            return ((Number) a).longValue() == ((Number) b).longValue();
        }
        return a.equals(b);
    }

    /**
     * Returns a hash code for a key part that agrees with {@link #sameKey}, so {@code 1} and {@code 1L} hash alike.
     *
     * @param value the key part, never {@code null}
     * @return the hash code, equal for whole numbers of the same value
     * @throws NullPointerException if {@code value} is {@code null}
     */
    static int keyHash(Object value) {
        if (isIntegral(value)) {
            return Long.hashCode(((Number) value).longValue());
        }
        return value.hashCode();
    }

    /**
     * Returns whether two composite keys match loosely, part by part with the single-key rule.
     *
     * @param a one key, never {@code null}
     * @param b the other key, never {@code null}
     * @return {@code true} when both have the same size and every part matches loosely
     */
    private static boolean looseParts(CompositeKey a, CompositeKey b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!looseKey(a.get(i), b.get(i))) {
                return false;
            }
        }
        return true;
    }

    /** Returns whether two keys match loosely, as PHP's {@code ==}: numbers and numeric text by value. */
    static boolean looseKey(Object a, Object b) {
        if (sameKey(a, b)) {
            return true;
        }
        if (a instanceof CompositeKey && b instanceof CompositeKey) {
            return looseParts((CompositeKey) a, (CompositeKey) b);
        }
        if (a == null || b == null || !isNumeric(a) || !isNumeric(b)) {
            return false;
        }
        BigDecimal x = CastValues.decimal(a);
        BigDecimal y = CastValues.decimal(b);
        return x != null && y != null && x.compareTo(y) == 0;
    }

    /**
     * Returns a form of a key whose {@code equals} and {@code hashCode} agree with {@link #looseKey},
     * so keys can be looked up in a hash map. For keys that are not {@code null}, {@code looseKey(a, b)}
     * holds exactly when the forms are equal. A composite key with a {@code null} part never matches,
     * so its form is a fresh object that equals only itself.
     *
     * @param key the key, a {@link CompositeKey}, a number, text or any other value; may be {@code null}
     * @return {@code null} for {@code null}, a fresh object for a composite key with a {@code null} part,
     *     an unmodifiable list of the forms of the parts for any other composite key,
     *     the value without trailing zeros for a number or numeric text, otherwise the value itself
     */
    static Object looseForm(Object key) {
        if (key instanceof CompositeKey) {
            CompositeKey composite = (CompositeKey) key;
            List<Object> parts = new ArrayList<>(composite.size());
            for (int i = 0; i < composite.size(); i++) {
                if (composite.get(i) == null) {
                    return new Object();
                }
                parts.add(looseForm(composite.get(i)));
            }
            return Collections.unmodifiableList(parts);
        }
        if (key != null && isNumeric(key)) {
            BigDecimal decimal = CastValues.decimal(key);
            if (decimal != null) {
                return decimal.signum() == 0 ? BigDecimal.ZERO : decimal.stripTrailingZeros();
            }
        }
        return key;
    }

    private static boolean isIntegral(Object value) {
        return value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte;
    }

    private static boolean isTemporal(Object value) {
        return value instanceof Temporal;
    }

    private static boolean isNumeric(Object value) {
        return value instanceof Number || value instanceof String && NUMERIC.matcher((String) value).matches();
    }

    private static String numericText(Object value) {
        if (value instanceof String) {
            return (String) value;
        }
        BigDecimal decimal = CastValues.decimal(value);
        return decimal == null ? value.toString() : decimal.stripTrailingZeros().toPlainString();
    }

    private static Instant tryInstant(Object value, String dateFormat) {
        try {
            return CastValues.toInstant(value, dateFormat);
        } catch (IllegalArgumentException | DateTimeParseException e) {
            // A value that is not a moment never equals one: the attribute counts as dirty.
            return null;
        }
    }
}
