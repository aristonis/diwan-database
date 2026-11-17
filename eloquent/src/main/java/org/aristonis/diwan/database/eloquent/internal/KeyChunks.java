package org.aristonis.diwan.database.eloquent.internal;

import org.aristonis.diwan.database.Internal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Splits a list of keys into consecutive chunks, so a query can bind a bounded number of values.
 *
 * <p>Internal: not API.
 */
@Internal
public final class KeyChunks {

    private KeyChunks() {
    }

    /**
     * Splits keys into consecutive chunks of at most {@code size} keys, in order.
     *
     * @param <T> the key type
     * @param keys the keys, never {@code null}
     * @param size the largest chunk, at least 1
     * @return the chunks, each a new list, none empty; empty for no keys
     * @throws IllegalArgumentException if {@code size} is below 1
     */
    public static <T> List<List<T>> chunks(List<T> keys, int size) {
        if (size < 1) {
            throw new IllegalArgumentException("Chunk size must be at least 1: " + size);
        }
        if (keys.isEmpty()) {
            return Collections.emptyList();
        }
        List<List<T>> chunks = new ArrayList<>((keys.size() + size - 1) / size);
        for (int from = 0; from < keys.size(); from += size) {
            chunks.add(new ArrayList<>(keys.subList(from, Math.min(keys.size(), from + size))));
        }
        return chunks;
    }
}
