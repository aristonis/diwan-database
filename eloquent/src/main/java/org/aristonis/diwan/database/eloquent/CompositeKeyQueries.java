package org.aristonis.diwan.database.eloquent;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import org.aristonis.diwan.database.eloquent.internal.KeyChunks;
import org.aristonis.diwan.database.query.Builder;

/**
 * The where groups and chunk sizes for models with a composite key. The key columns come from
 * {@link ModelConfig#keyColumns()}; each key becomes one group of qualified equality clauses.
 */
final class CompositeKeyQueries {

    private CompositeKeyQueries() {
    }

    /**
     * Adds a clause on the composite key: a flat {@code and} of equalities for one key, a group of
     * {@code or} groups for a collection, or the empty-list rule for an empty collection.
     *
     * @param builder the builder that receives the clause, never {@code null}
     * @param query the query builder that {@code builder} wraps, never {@code null}
     * @param id a {@link CompositeKey}, a model, or a collection of them
     * @param isNot {@code true} to exclude the keys instead of selecting them
     * @param <T> the model class
     * @return {@code builder}
     * @throws IllegalArgumentException if a key is not a composite key of the right size, or the
     *         keys need more bindings than one query allows
     */
    static <T extends Model> EloquentBuilder<T> whereKey(EloquentBuilder<T> builder, Builder query, Object id,
            boolean isNot) {
        T model = builder.getModel();
        if (id instanceof Collection) {
            whereKeys(builder, query, CompositeKeys.distinct(model, (Collection<?>) id), isNot);
            return builder;
        }
        CompositeKey key = CompositeKeys.require(model, id);
        if (isNot) {
            query.whereNot(group -> matchKey(group, model, key));
        } else {
            matchKey(query, model, key);
        }
        return builder;
    }

    /**
     * Splits keys into lists that each fit one query, leaving room for the bindings the builder
     * already holds.
     *
     * @param builder the builder whose bindings and grammar set the room, never {@code null}
     * @param keys the keys to split, never {@code null}
     * @param <T> the model class
     * @return the key lists in order, never {@code null}
     * @throws IllegalArgumentException if the query leaves no room for one key, or has a limit or
     *         offset and the keys need more than one query
     */
    static <T extends Model> List<List<CompositeKey>> chunks(EloquentBuilder<T> builder, List<CompositeKey> keys) {
        int columnCount = builder.getModel().keyColumns().size();
        int used = builder.getBindings().size();
        int limit = limit(builder);
        if (limit - used < columnCount) {
            throw new IllegalArgumentException("The query already holds " + used + " bindings of the limit of "
                    + limit + " per query; no room for a key of " + columnCount + " columns");
        }
        List<List<CompositeKey>> chunks = KeyChunks.chunks(keys, (limit - used) / columnCount);
        if (chunks.size() > 1 && hasLimitOrOffset(builder)) {
            throw new IllegalArgumentException("A limit or offset cannot span " + chunks.size()
                    + " queries; the keys need more than one query");
        }
        return chunks;
    }

    private static <T extends Model> boolean hasLimitOrOffset(EloquentBuilder<T> builder) {
        Builder base = builder.toBase();
        return base.getLimit().isPresent() || base.getOffset().isPresent();
    }

    private static <T extends Model> void whereKeys(EloquentBuilder<T> builder, Builder query,
            List<CompositeKey> keys, boolean isNot) {
        T model = builder.getModel();
        if (keys.isEmpty()) {
            String first = model.qualifyColumn(model.keyColumns().get(0));
            if (isNot) {
                query.whereNotIn(first, Collections.emptyList());
            } else {
                query.whereIn(first, Collections.emptyList());
            }
            return;
        }
        requireWithinLimit(builder, keys.size() * model.keyColumns().size());
        Consumer<Builder> anyKey = outer -> {
            for (CompositeKey key : keys) {
                outer.orWhere(group -> matchKey(group, model, key));
            }
        };
        if (isNot) {
            query.whereNot(anyKey);
        } else {
            query.where(anyKey);
        }
    }

    private static <T extends Model> void requireWithinLimit(EloquentBuilder<T> builder, int keyBindings) {
        int used = keyBindings + builder.getBindings().size();
        int limit = limit(builder);
        if (used > limit) {
            throw new IllegalArgumentException("whereKey needs " + used + " bindings, over the limit of " + limit
                    + " per query; use findMany or destroy, which split the keys");
        }
    }

    // One composite key list compiles to a left-deep chain of "or" groups, so SQLite's expression
    // depth limit (1000 by default) caps it as well as the binding count; this stays safe while the
    // grammar's eager chunk size keeps SQLite at 900 bindings.
    private static <T extends Model> int limit(EloquentBuilder<T> builder) {
        return builder.toBase().getGrammar().eagerKeyChunkSize();
    }

    private static void matchKey(Builder group, Model model, CompositeKey key) {
        List<String> columns = model.keyColumns();
        for (int i = 0; i < columns.size(); i++) {
            group.where(model.qualifyColumn(columns.get(i)), "=", key.get(i));
        }
    }
}
