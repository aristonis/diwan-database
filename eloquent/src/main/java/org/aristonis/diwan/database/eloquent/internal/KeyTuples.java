package org.aristonis.diwan.database.eloquent.internal;

import org.aristonis.diwan.database.Internal;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import org.aristonis.diwan.database.eloquent.CompositeKey;
import org.aristonis.diwan.database.query.Builder;

/**
 * Adds a filter on a list of composite keys to a query: one group of equalities per key, the groups
 * joined by {@code or}.
 *
 * <p>Internal: not API.
 */
@Internal
public final class KeyTuples {

    /**
     * The most {@code or} groups one composite eager load puts in a statement. A longer chain is slow
     * for PostgreSQL to plan. It does not guard SQLite's expression depth limit, which 1000 groups
     * would exceed; SQLite stays safe through its 900-binding eager chunk (450 two-part groups).
     */
    public static final int MAX_GROUPS_PER_STATEMENT = 1000;

    private KeyTuples() {
    }

    /**
     * Adds a clause that matches any of the keys, or none of them when {@code isNot} is set. An empty
     * list of keys becomes an empty {@code in} (or {@code not in}) on the first column. The caller
     * keeps the number of bindings within the query limit, for example by chunking the keys first.
     *
     * @param query the query that receives the clause, never {@code null}
     * @param columns the qualified key columns in key order, the same size as each key, never empty
     * @param keys the keys to match, never {@code null}
     * @param isNot {@code true} to exclude the keys instead of selecting them
     * @throws IndexOutOfBoundsException if a key has fewer values than {@code columns} has entries
     */
    public static void whereTuples(Builder query, List<String> columns, List<? extends CompositeKey> keys,
            boolean isNot) {
        if (keys.isEmpty()) {
            String first = columns.get(0);
            if (isNot) {
                query.whereNotIn(first, Collections.emptyList());
            } else {
                query.whereIn(first, Collections.emptyList());
            }
            return;
        }
        Consumer<Builder> anyKey = outer -> {
            for (CompositeKey key : keys) {
                outer.orWhere(group -> matchKey(group, columns, key));
            }
        };
        if (isNot) {
            query.whereNot(anyKey);
        } else {
            query.where(anyKey);
        }
    }

    private static void matchKey(Builder group, List<String> columns, CompositeKey key) {
        for (int i = 0; i < columns.size(); i++) {
            group.where(columns.get(i), "=", key.get(i));
        }
    }
}
