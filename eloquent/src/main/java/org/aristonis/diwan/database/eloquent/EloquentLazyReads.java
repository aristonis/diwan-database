package org.aristonis.diwan.database.eloquent;

import org.aristonis.diwan.collection.Enumerable;
import org.aristonis.diwan.database.Row;
import org.aristonis.diwan.database.eloquent.casts.Cast;
import org.aristonis.diwan.database.query.QueryCursor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Consumer;

/**
 * The lazy and cursor reads of one {@link EloquentBuilder}: sequences of models read in chunks,
 * and the open row cursor. The builder forwards to it; it holds no state of its own.
 *
 * @param <T> the model class
 */
final class EloquentLazyReads<T extends Model> {

    private final EloquentBuilder<T> builder;

    EloquentLazyReads(EloquentBuilder<T> builder) {
        this.builder = builder;
    }

    Enumerable<T> lazy(int count) {
        return mapped(builder.orderedByKey().lazy(count), count);
    }

    Enumerable<T> lazyById(int count) {
        if (builder.getModel().isCompositeKey()) {
            return mapped(builder.scoped().lazyById(count, builder.getModel().keyColumns()), count);
        }
        String key = builder.getModel().getKeyName();
        return lazyById(count, key, key);
    }

    Enumerable<T> lazyById(int count, String column, String alias) {
        return mapped(builder.scoped().lazyById(count, column, alias), count);
    }

    private Enumerable<T> mapped(Enumerable<Row> rows, int count) {
        // Lazy-load prevention marks per page, as the pages are hydrated as a whole.
        if (builder.hasEagerLoads() || ModelQuery.preventsLazyLoading()) {
            Map<String, Consumer<EloquentBuilder<?>>> eager = builder.getEagerLoads();
            return () -> new EagerBuffer(rows.iterator(), count, eager);
        }
        return () -> {
            Iterator<Row> it = rows.iterator();
            return new Iterator<T>() {
                @Override
                public boolean hasNext() {
                    return it.hasNext();
                }

                @Override
                public T next() {
                    return builder.hydrateOne(it.next().toMap());
                }
            };
        };
    }

    QueryCursor<T> cursor() {
        if (builder.hasEagerLoads()) {
            throw new IllegalStateException("Eager loading is not supported with cursor(); use lazy()");
        }
        Map<String, Cast<?>> casts = builder.castsToMerge();
        Consumer<? super T> hook = builder.rowHook();
        return builder.scoped().cursor().map(row -> builder.hydrateOne(row.toMap(), casts, hook));
    }

    // Reads count rows (the core reads pages of count), eager loads them as one collection, then
    // yields them, so a lazy sequence with eager loads runs one relation query per page.
    private final class EagerBuffer implements Iterator<T> {
        private final Iterator<Row> rows;
        private final int count;
        private final Map<String, Consumer<EloquentBuilder<?>>> eager;
        private Iterator<T> buffer = Collections.emptyIterator();

        EagerBuffer(Iterator<Row> rows, int count, Map<String, Consumer<EloquentBuilder<?>>> eager) {
            this.rows = rows;
            this.count = Math.max(1, count);
            this.eager = eager;
        }

        @Override
        public boolean hasNext() {
            if (!buffer.hasNext() && rows.hasNext()) {
                List<T> page = new ArrayList<>(count);
                while (page.size() < count && rows.hasNext()) {
                    page.add(builder.hydrateOne(rows.next().toMap()));
                }
                if (page.size() > 1 && ModelQuery.preventsLazyLoading()) {
                    page.forEach(Model::markLazyLoadingPrevented);
                }
                EloquentBuilder.eagerLoad(page, eager, false);
                buffer = page.iterator();
            }
            return buffer.hasNext();
        }

        @Override
        public T next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            return buffer.next();
        }
    }
}
