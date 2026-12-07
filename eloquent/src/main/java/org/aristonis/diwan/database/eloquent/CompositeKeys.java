package org.aristonis.diwan.database.eloquent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.aristonis.diwan.database.eloquent.internal.ClassCache;
import org.aristonis.diwan.database.query.Builder;

/**
 * The key logic of a model with a composite key: declaration checks, key building, the refusals
 * for a missing key part and the coercion of finder arguments.
 *
 * <p>Every message names the model class, column names, types and counts, and never a key value.
 */
final class CompositeKeys {

    /** The fewest columns a composite key can name. */
    private static final int MIN_COLUMNS = 2;

    private static final String COLUMN_SEPARATOR = ", ";

    /** One slot per class, filled on first valid use; a racing second resolve is dropped. */
    private static final ClassCache<AtomicReference<List<String>>> DECLARED =
            ClassCache.of(type -> new AtomicReference<>());

    private CompositeKeys() {
    }

    /**
     * Returns the validated key columns of a composite model, checked once per class.
     *
     * @param model the model, never {@code null}
     * @return the key columns in declared order, unmodifiable, never {@code null}
     * @throws IllegalArgumentException if the declaration has fewer than two columns, a blank or
     *     {@code null} name, or a duplicate
     * @throws IllegalStateException if the model also overrides {@code primaryKey()}
     */
    static List<String> declared(ModelConfig model) {
        AtomicReference<List<String>> slot = DECLARED.get(model.getClass());
        List<String> cached = slot.get();
        if (cached != null) {
            return cached;
        }
        List<String> validated = validate(model);
        return slot.compareAndSet(null, validated) ? validated : slot.get();
    }

    /**
     * Builds the refusal for asking a composite model for a single key name.
     *
     * @param model the composite model, never {@code null}
     * @return the exception to throw, never {@code null}
     * @throws IllegalArgumentException if the declaration has fewer than two columns, a blank or
     *     {@code null} name, or a duplicate
     * @throws IllegalStateException if the model also overrides {@code primaryKey()}
     */
    static IllegalStateException keyNameRefusal(ModelConfig model) {
        declared(model);
        return new IllegalStateException("Model [" + model.getClass().getName()
                + "] has a composite key; use getKeyNames()");
    }

    /**
     * Reads the key of a model from its attributes, casts applied.
     *
     * @param model the composite model, never {@code null}
     * @return the key, or {@code null} when any key column has no value
     */
    static CompositeKey keyOf(Model model) {
        List<String> columns = model.keyColumns();
        Object[] values = new Object[columns.size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = model.getAttribute(columns.get(i));
        }
        return build(values);
    }

    /**
     * Reads the key of a model from a row about to be inserted.
     *
     * @param row the column values, never {@code null}
     * @param model the composite model, never {@code null}
     * @return the key, or {@code null} when any key column is missing from the row or {@code null}
     */
    static CompositeKey keyOf(Map<String, Object> row, Model model) {
        List<String> columns = model.keyColumns();
        Object[] values = new Object[columns.size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = row.get(columns.get(i));
        }
        return build(values);
    }

    /**
     * Checks that every key column has a value in the row an insert is about to write. It runs after
     * the creating hooks, so a hook may fill a key column, and it reads the raw values written.
     *
     * @param model the composite model, never {@code null}
     * @param attributes the raw row the insert writes, never {@code null}
     * @throws IllegalStateException if a key column has no value; the message names the columns
     */
    static void requireInsertValues(Model model, Map<String, Object> attributes) {
        List<String> missing = new ArrayList<>();
        for (String column : model.keyColumns()) {
            if (attributes.get(column) == null) {
                missing.add(column);
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Cannot insert model [" + model.getClass().getName()
                    + "]: no value for key column(s) [" + String.join(COLUMN_SEPARATOR, missing) + "]");
        }
    }

    /**
     * Checks that every key column has an original or current value before a keyed write.
     *
     * @param model the composite model, never {@code null}
     * @throws IllegalStateException if a key column has neither; the message names the columns
     */
    static void requireSaveValues(Model model) {
        saveValues(model);
    }

    /**
     * Adds one equality per key column, matched on the original key value, to a query.
     *
     * @param model the composite model, never {@code null}
     * @param query the query to narrow, never {@code null}
     * @return {@code query}, never {@code null}
     * @throws IllegalStateException if a key column has neither an original nor a current value
     */
    static Builder matchOriginal(Model model, Builder query) {
        List<String> columns = model.keyColumns();
        List<Object> values = saveValues(model);
        for (int i = 0; i < columns.size(); i++) {
            query.where(columns.get(i), "=", values.get(i));
        }
        return query;
    }

    /**
     * Turns a finder argument into a key of the right size.
     *
     * @param model the composite model, never {@code null}
     * @param value a {@link CompositeKey}, or a model whose key is one, may be {@code null}
     * @return the key, never {@code null}
     * @throws IllegalArgumentException if the value is not a {@link CompositeKey} with one value
     *     per key column
     */
    static CompositeKey require(Model model, Object value) {
        Object unwrapped = value instanceof Model ? ((Model) value).getKey() : value;
        int size = model.keyColumns().size();
        if (unwrapped instanceof CompositeKey && ((CompositeKey) unwrapped).size() == size) {
            return (CompositeKey) unwrapped;
        }
        throw new IllegalArgumentException("Model [" + model.getClass().getName()
                + "] has composite key [" + String.join(COLUMN_SEPARATOR, model.keyColumns())
                + "]: expected CompositeKey.of(" + size + " values), got " + describe(unwrapped));
    }

    /**
     * Turns finder arguments into distinct keys, first occurrence first.
     *
     * <p>Every element is checked before the list is returned, so no query runs on a bad element.
     *
     * @param model the composite model, never {@code null}
     * @param values the finder arguments, never {@code null}
     * @return the distinct keys in input order, mutable and owned by the caller, never {@code null}
     * @throws IllegalArgumentException if an element is not a {@link CompositeKey} with one value
     *     per key column
     */
    static List<CompositeKey> distinct(Model model, Collection<?> values) {
        Set<CompositeKey> keys = new LinkedHashSet<>();
        for (Object value : values) {
            keys.add(require(model, value));
        }
        return new ArrayList<>(keys);
    }

    /**
     * Builds the refusal for passing a {@link CompositeKey} to a model without a composite key.
     *
     * @param model the single-key or keyless model, never {@code null}
     * @return the exception to throw, never {@code null}
     */
    static IllegalArgumentException refusedOnSingleKey(Model model) {
        return new IllegalArgumentException("Model [" + model.getClass().getName()
                + "] has key columns [" + String.join(COLUMN_SEPARATOR, model.keyColumns())
                + "]; a CompositeKey is accepted only by a composite-key model");
    }

    private static List<String> validate(ModelConfig model) {
        List<String> names = model.compositeKey();
        Set<String> seen = new HashSet<>();
        boolean isValid = names.size() >= MIN_COLUMNS;
        for (String name : names) {
            isValid = isValid && name != null && !name.trim().isEmpty() && seen.add(name);
        }
        if (!isValid) {
            throw new IllegalArgumentException("Model [" + model.getClass().getName()
                    + "] declares composite key [" + joinNames(names)
                    + "]: compositeKey() needs at least 2 distinct, non-blank column names");
        }
        if (!ModelConfig.DEFAULT_KEY.equals(model.primaryKey())) {
            throw new IllegalStateException("Model [" + model.getClass().getName()
                    + "] overrides primaryKey() and compositeKey(); "
                    + "declare only compositeKey() for a composite key");
        }
        return Collections.unmodifiableList(new ArrayList<>(names));
    }

    private static String joinNames(List<String> names) {
        List<String> shown = new ArrayList<>(names.size());
        for (String name : names) {
            shown.add(String.valueOf(name));
        }
        return String.join(COLUMN_SEPARATOR, shown);
    }

    private static List<Object> saveValues(Model model) {
        List<Object> values = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (String column : model.keyColumns()) {
            Object value = model.hasRawOriginal(column)
                    ? model.getRawOriginal(column) : model.getAttribute(column);
            values.add(value);
            if (value == null) {
                missing.add(column);
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Model [" + model.getClass().getName()
                    + "] has no value for key column(s) [" + String.join(COLUMN_SEPARATOR, missing) + "]");
        }
        return values;
    }

    private static CompositeKey build(Object[] values) {
        for (Object value : values) {
            if (value == null) {
                return null;
            }
        }
        return CompositeKey.of(values);
    }

    private static String describe(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof CompositeKey) {
            int size = ((CompositeKey) value).size();
            return "a CompositeKey of " + size + (size == 1 ? " value" : " values");
        }
        return "a plain " + value.getClass().getSimpleName();
    }
}
