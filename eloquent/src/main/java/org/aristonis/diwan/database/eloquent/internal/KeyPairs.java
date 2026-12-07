package org.aristonis.diwan.database.eloquent.internal;

import org.aristonis.diwan.database.Internal;
import org.aristonis.diwan.database.eloquent.Model;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The validated column pairs of a relation declared with lists of key columns, matched by position.
 *
 * <p>For a has-one or has-many relation the pairs join the foreign columns on the related model to
 * the local columns on the parent; for a belongs-to relation they join the foreign columns on the
 * child to the owner columns on the owner.
 *
 * <p>Internal: not API.
 */
@Internal
public final class KeyPairs {

    private static final String COLUMN_SEPARATOR = ", ";

    private final List<String> foreign;
    private final List<String> other;

    private KeyPairs(List<String> foreign, List<String> other) {
        this.foreign = foreign;
        this.other = other;
    }

    /**
     * Validates and copies two lists of key columns that pair by position.
     *
     * @param model the declaring model, used only to name its class in messages, never {@code null}
     * @param foreign the foreign columns, never {@code null}
     * @param other the local or owner columns, never {@code null}
     * @return the pairs
     * @throws NullPointerException if a list is {@code null}
     * @throws IllegalArgumentException if a list is empty, the lists differ in size, a name is
     *         {@code null} or blank, or a name repeats within one list
     */
    public static KeyPairs of(Model model, List<String> foreign, List<String> other) {
        Objects.requireNonNull(foreign, "foreign");
        Objects.requireNonNull(other, "other");
        if (foreign.isEmpty() || foreign.size() != other.size()) {
            throw new IllegalArgumentException("Model [" + model.getClass().getName()
                    + "] declares key columns [" + join(foreign) + "] paired with [" + join(other)
                    + "]: both lists need at least 1 column and the same size");
        }
        check(model, foreign);
        check(model, other);
        return new KeyPairs(Collections.unmodifiableList(new ArrayList<>(foreign)),
                Collections.unmodifiableList(new ArrayList<>(other)));
    }

    /**
     * Describes a String-form relation as one pair.
     *
     * @param foreign the foreign column, never {@code null}
     * @param other the local or owner column, never {@code null}
     * @return the single pair
     * @throws NullPointerException if a column is {@code null}
     */
    public static KeyPairs single(String foreign, String other) {
        Objects.requireNonNull(foreign, "foreign");
        Objects.requireNonNull(other, "other");
        return new KeyPairs(Collections.singletonList(foreign), Collections.singletonList(other));
    }

    /**
     * Returns the foreign columns.
     *
     * @return the foreign columns in pair order, unmodifiable
     */
    public List<String> foreign() {
        return foreign;
    }

    /**
     * Returns the local or owner columns.
     *
     * @return the local or owner columns in pair order, unmodifiable
     */
    public List<String> other() {
        return other;
    }

    /**
     * Returns the number of pairs.
     *
     * @return the pair count, at least 1
     */
    public int size() {
        return foreign.size();
    }

    /**
     * Tells whether the relation matches more than one pair of columns.
     *
     * @return {@code true} when there are several pairs
     */
    public boolean isMultiPair() {
        return size() > 1;
    }

    /**
     * Builds the refusal for using a single-column feature on a relation with several key columns.
     *
     * @param relation the relation name, or {@code null} to name the foreign columns instead
     * @param model the declaring model, never {@code null}
     * @param what the refused feature, as a phrase
     * @return the exception to throw, never {@code null}; it is returned, not thrown
     */
    public IllegalStateException refusal(String relation, Model model, String what) {
        String name = relation != null ? relation : join(foreign);
        return new IllegalStateException("Cannot use " + what + " on relation [" + name + "] of ["
                + model.getClass().getName() + "]: it matches several key columns");
    }

    private static void check(Model model, List<String> names) {
        Set<String> seen = new HashSet<>();
        for (String name : names) {
            if (name == null || name.trim().isEmpty() || !seen.add(name)) {
                throw new IllegalArgumentException("Model [" + model.getClass().getName()
                        + "] declares key columns [" + join(names)
                        + "]: names must be distinct and non-blank");
            }
        }
    }

    private static String join(List<String> names) {
        List<String> shown = new ArrayList<>(names.size());
        for (String name : names) {
            shown.add(String.valueOf(name));
        }
        return String.join(COLUMN_SEPARATOR, shown);
    }
}
