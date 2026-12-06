package org.aristonis.diwan.database.schema.grammar;

import org.aristonis.diwan.database.Internal;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * One typed rule of a table check, passed to a grammar in {@link Command#RULE}.
 *
 * <p>Instances are immutable and hold values, never SQL text. The factories check every value, so a
 * grammar only writes the rule.
 */
@Internal
public final class CheckRule {

    /** What the rule tests. */
    @Internal
    public enum Kind {
        /** The column is greater than one number. */
        GREATER_THAN,
        /** The column is one of several texts. */
        IN,
        /** The column is not empty after its spaces are trimmed. */
        NOT_BLANK,
        /** The column lies between two numbers, both included. */
        BETWEEN,
        /** The text length of the column lies between two sizes, both included. */
        LENGTH
    }

    /** The largest absolute scale or precision a check number may have. */
    private static final int MAX_NUMBER_DIGITS = 1000;

    private final Kind kind;
    private final List<Object> values;

    private CheckRule(Kind kind, List<Object> values) {
        this.kind = kind;
        this.values = Collections.unmodifiableList(new ArrayList<>(values));
    }

    /**
     * Creates the rule that the column is greater than a number.
     *
     * @param bound the number, never {@code null}
     * @return the rule, never {@code null}
     * @throws NullPointerException if {@code bound} is {@code null}
     * @throws IllegalArgumentException if the number is not finite, too large or its type is not supported
     */
    public static CheckRule greaterThan(Number bound) {
        return new CheckRule(Kind.GREATER_THAN, Collections.<Object>singletonList(number(bound)));
    }

    /**
     * Creates the rule that the column is one of some texts.
     *
     * @param texts the allowed texts, never {@code null}, not empty, with no {@code null} element
     * @return the rule, never {@code null}
     * @throws NullPointerException if {@code texts} or an element is {@code null}
     * @throws IllegalArgumentException if no text is given or a text holds a NUL character
     */
    public static CheckRule in(String... texts) {
        Objects.requireNonNull(texts, "values");
        if (texts.length == 0) {
            throw new IllegalArgumentException("A check on a set of values needs at least one value");
        }
        List<Object> copy = new ArrayList<>();
        for (String text : texts) {
            Objects.requireNonNull(text, "value");
            if (text.indexOf('\0') >= 0) {
                throw new IllegalArgumentException("A check value contains a NUL character");
            }
            copy.add(text);
        }
        return new CheckRule(Kind.IN, copy);
    }

    /**
     * Creates the rule that the column is not blank.
     *
     * @return the rule, never {@code null}
     */
    public static CheckRule notBlank() {
        return new CheckRule(Kind.NOT_BLANK, Collections.<Object>emptyList());
    }

    /**
     * Creates the rule that the column lies between two numbers.
     *
     * @param min the lower bound, never {@code null}
     * @param max the upper bound, never {@code null}
     * @return the rule, never {@code null}
     * @throws NullPointerException if a bound is {@code null}
     * @throws IllegalArgumentException if a bound is not finite, too large, its type is not supported, or
     *     {@code min} is greater than {@code max}
     */
    public static CheckRule between(Number min, Number max) {
        BigDecimal low = number(min);
        BigDecimal high = number(max);
        if (low.compareTo(high) > 0) {
            throw new IllegalArgumentException("The lower bound of a check is greater than the upper bound");
        }
        return new CheckRule(Kind.BETWEEN, Arrays.<Object>asList(low, high));
    }

    /**
     * Creates the rule that the text length of the column lies between two sizes.
     *
     * @param min the shortest length, at least zero
     * @param max the longest length, at least {@code min}
     * @return the rule, never {@code null}
     * @throws IllegalArgumentException if {@code min} is negative or greater than {@code max}
     */
    public static CheckRule length(int min, int max) {
        if (min < 0 || max < min) {
            throw new IllegalArgumentException("The length bounds of a check are not a valid range");
        }
        return new CheckRule(Kind.LENGTH, Arrays.<Object>asList(BigDecimal.valueOf(min), BigDecimal.valueOf(max)));
    }

    private static BigDecimal bounded(BigDecimal value) {
        if (Math.abs((long) value.scale()) > MAX_NUMBER_DIGITS || value.precision() > MAX_NUMBER_DIGITS) {
            throw new IllegalArgumentException("A check number is too large");
        }
        return value;
    }

    private static BigDecimal number(Number value) {
        Objects.requireNonNull(value, "number");
        if (value instanceof BigDecimal) {
            return bounded((BigDecimal) value);
        }
        if (value instanceof BigInteger) {
            return bounded(new BigDecimal((BigInteger) value));
        }
        if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
            return BigDecimal.valueOf(value.longValue());
        }
        if (value instanceof Float || value instanceof Double) {
            double d = value.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw new IllegalArgumentException("A check number must be finite");
            }
            return new BigDecimal(value instanceof Float ? value.toString() : Double.toString(d));
        }
        throw new IllegalArgumentException("A check number has an unsupported type");
    }

    /**
     * Returns what the rule tests.
     *
     * @return the kind, never {@code null}
     */
    public Kind kind() {
        return kind;
    }

    /**
     * Returns the checked values.
     *
     * @return an unmodifiable list: one {@link BigDecimal} for {@link Kind#GREATER_THAN}, the texts
     *     for {@link Kind#IN}, two {@link BigDecimal} bounds for {@link Kind#BETWEEN} and
     *     {@link Kind#LENGTH}, empty for {@link Kind#NOT_BLANK}
     */
    public List<Object> values() {
        return values;
    }
}
