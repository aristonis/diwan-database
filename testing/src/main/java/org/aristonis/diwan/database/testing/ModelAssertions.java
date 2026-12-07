package org.aristonis.diwan.database.testing;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.aristonis.diwan.database.eloquent.CompositeKey;
import org.aristonis.diwan.database.eloquent.Model;
import org.aristonis.diwan.database.query.Builder;
import org.aristonis.diwan.database.query.QueryFactory;

/**
 * The bodies of the model assertions. Only this class touches the eloquent module's code, so
 * {@link DatabaseAssertions} loads without it until a model assertion is called.
 */
final class ModelAssertions {

    private static final String HIDDEN = "[hidden]";

    private ModelAssertions() {
    }

    static void exists(DatabaseAssertions assertions, Model model) {
        List<String> names = keyNames(model);
        Object key = model.getKey();
        if (key == null) {
            throw new AssertionError("Model [" + model.getClass().getName() + "] has no value for its key ["
                    + String.join(", ", names) + "], so it is not in [" + model.getTable() + "].");
        }
        List<Object> values = keyValues(key);
        if (!hasRow(assertions.db(), model, names, values, false)) {
            throw new AssertionError("No row in [" + model.getTable() + "] has " + label(model, names, values) + ". "
                    + similar(assertions, model, names));
        }
    }

    static void missing(DatabaseAssertions assertions, Model model) {
        List<String> names = keyNames(model);
        Object key = model.getKey();
        if (key == null) {
            return;
        }
        List<Object> values = keyValues(key);
        if (hasRow(assertions.db(), model, names, values, false)) {
            throw new AssertionError("Found a row in [" + model.getTable() + "] with " + label(model, names, values)
                    + ", expected none.");
        }
    }

    static void softDeleted(DatabaseAssertions assertions, Model model, boolean isExpectedDeleted) {
        if (!model.isSoftDeletable()) {
            throw new AssertionError("Model [" + model.getClass().getName()
                    + "] does not soft-delete, so it cannot be asserted as "
                    + (isExpectedDeleted ? "soft deleted." : "not soft deleted."));
        }
        exists(assertions, model);
        List<String> names = keyNames(model);
        List<Object> values = keyValues(model.getKey());
        boolean isDeleted = hasRow(assertions.db(), model, names, values, true);
        if (isDeleted != isExpectedDeleted) {
            throw new AssertionError("The row in [" + model.getTable() + "] with " + label(model, names, values)
                    + (isDeleted ? " is soft deleted, expected it not to be."
                            : " is not soft deleted, expected it to be."));
        }
    }

    /** Tells whether a row has every key value and, if asked, a set deleted-at column. */
    private static boolean hasRow(QueryFactory db, Model model, List<String> names, List<Object> values,
            boolean isDeletedOnly) {
        Builder query = db.table(model.getTable());
        for (int i = 0; i < names.size(); i++) {
            query.where(names.get(i), values.get(i));
        }
        if (isDeletedOnly) {
            query.whereNotNull(model.getDeletedAtColumn());
        }
        return query.exists();
    }

    private static String similar(DatabaseAssertions assertions, Model model, List<String> names) {
        // Listing rows would print the key values of a hidden key column.
        if (!Collections.disjoint(model.getHidden(), names)) {
            return names.size() == 1 ? "Similar rows are not listed because the key column is hidden."
                    : "Similar rows are not listed because a key column is hidden.";
        }
        return AssertionMessages.similarRows(assertions.db(), model.getTable(), names);
    }

    private static List<String> keyNames(Model model) {
        List<String> names = model.getKeyNames();
        if (names.isEmpty()) {
            throw new IllegalArgumentException("Model [" + model.getClass().getName() + "] has no primary key column");
        }
        return names;
    }

    /** Splits a key into its values, one per key column. */
    private static List<Object> keyValues(Object key) {
        return key instanceof CompositeKey ? ((CompositeKey) key).values() : Collections.singletonList(key);
    }

    /** Joins {@code column = value} pairs, printing the hidden marker for a hidden column. */
    private static String label(Model model, List<String> names, List<Object> values) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            parts.add(names.get(i) + " = " + shown(model, names.get(i), values.get(i)));
        }
        return String.join(", ", parts);
    }

    private static String shown(Model model, String column, Object value) {
        return model.getHidden().contains(column) ? HIDDEN : String.valueOf(value);
    }
}
