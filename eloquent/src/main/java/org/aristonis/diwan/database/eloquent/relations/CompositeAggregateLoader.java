package org.aristonis.diwan.database.eloquent.relations;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.aristonis.diwan.database.eloquent.CompositeKey;
import org.aristonis.diwan.database.eloquent.EloquentBuilder;
import org.aristonis.diwan.database.eloquent.Model;
import org.aristonis.diwan.database.eloquent.internal.Access;
import org.aristonis.diwan.database.eloquent.internal.EloquentAccess;

/**
 * Loads relation aggregates onto models that have a composite primary key.
 *
 * <p>One key-only query of the models' class selects every key column and the aggregate subselects,
 * filtered by the models' keys. The query is copied per chunk of keys, and the chunk size leaves
 * room for the constraint bindings and for one binding per key column. A model with a {@code null}
 * key part is skipped, as is a model whose row is gone. The rows are copied back through
 * {@link AggregateLoader}, so the filled columns, the synced originals and the cast overlay match
 * the single-key path.
 *
 * <p>Stateless; safe to use from any thread. The models it is given are not.
 */
final class CompositeAggregateLoader {

    private CompositeAggregateLoader() {
    }

    /**
     * Loads the aggregates of the given relations onto composite-key models of one class.
     *
     * @param models the models, never {@code null} and not empty
     * @param first the first model, whose class gives the key columns, never {@code null}
     * @param relations the constraints keyed by raw name, {@code as} alias included, never
     *     {@code null}
     * @param column the aggregated column: a {@code String} or a core {@code Expression}, never
     *     {@code null}
     * @param function the aggregate function, or {@code null} for one related row's column
     * @throws NullPointerException if an argument is {@code null}
     * @throws IllegalArgumentException if the constraint bindings leave no room for one key
     * @throws IllegalStateException if a constraint uses a clause the subselect cannot carry
     */
    static void load(List<? extends Model> models, Model first,
            Map<String, Consumer<EloquentBuilder<?>>> relations, Object column, String function) {
        Set<CompositeKey> keys = new LinkedHashSet<>();
        for (Model model : models) {
            Object key = model.getKey();
            if (key != null) {
                keys.add((CompositeKey) key);
            }
        }
        if (keys.isEmpty()) {
            return;
        }
        EloquentAccess access = Access.eloquent();
        EloquentBuilder<Model> outer = access.newQueryOn(first).withoutGlobalScopes()
                .select(first.getKeyNames().toArray(new Object[0]));
        RelationAggregates.add(outer, relations, column, function);
        Map<Object, Map<String, Object>> rows = new HashMap<>();
        for (List<CompositeKey> chunk : access.compositeKeyChunks(outer, new ArrayList<>(keys))) {
            // A copy per chunk: the subselects and their constraints are not built again.
            EloquentBuilder<Model> query = access.copy(outer);
            query.whereKey(chunk);
            for (Map<String, Object> row : query.toBase().get()) {
                Object key = lookupKey(access.compositeKeyOf(row, first));
                if (key != null) {
                    rows.put(key, row);
                }
            }
        }
        AggregateLoader.copyBack(models, rows, model -> lookupKey(model.getKey()), first.getKeyNames(),
                access.castsToMerge(outer));
    }

    /**
     * Turns a composite key into the value that matches a model to its row: each part in the
     * single-key normal form, so a cast value on the model meets the raw value in the row.
     *
     * @param key the composite key, or {@code null}
     * @return the parts in normal form, or {@code null} when {@code key} is {@code null}
     */
    private static Object lookupKey(Object key) {
        if (key == null) {
            return null;
        }
        List<Object> parts = new ArrayList<>();
        for (Object part : ((CompositeKey) key).values()) {
            parts.add(EagerKeys.normalise(part));
        }
        return parts;
    }
}
