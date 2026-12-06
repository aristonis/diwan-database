package org.aristonis.diwan.database.eloquent;

import org.aristonis.diwan.database.Row;
import org.aristonis.diwan.database.Rows;
import org.aristonis.diwan.database.eloquent.exception.InvalidCastException;
import org.aristonis.diwan.database.eloquent.exception.ModelNotFoundException;
import org.aristonis.diwan.database.eloquent.exception.MultipleRecordsFoundException;
import org.aristonis.diwan.database.eloquent.page.CursorModelPage;
import org.aristonis.diwan.database.eloquent.page.ModelPage;
import org.aristonis.diwan.database.eloquent.page.SimpleModelPage;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.aristonis.diwan.database.eloquent.casts.Cast;
import org.aristonis.diwan.database.query.Builder;
import org.aristonis.diwan.database.query.Cursor;
import org.aristonis.diwan.database.query.CursorPage;
import org.aristonis.diwan.database.query.LengthAwarePage;
import org.aristonis.diwan.database.query.QueryCursor;
import org.aristonis.diwan.database.query.Results;
import org.aristonis.diwan.database.query.SimplePage;

/**
 * A query on one model's table that returns models: Laravel's Eloquent builder over the core
 * query builder.
 *
 * <p>Clause methods forward to the wrapped {@link Builder} and return this builder, so the SQL is
 * the query builder's. Read methods turn rows into models of {@code T} that exist, are clean and
 * have had their {@code retrieved()} hook run. Methods change this builder, as Laravel's do; start
 * a new one from {@link ModelQuery#query()} for each query. Not safe to share across threads.
 *
 * <p>Relations named with {@link #with(String...)} are eager loaded after each read that returns
 * models: {@link #get()}, {@link #first()} and the finds built on them, each chunk, each page and
 * each buffer of {@link #lazy(int)}. {@link #cursor()} refuses them.
 *
 * @param <T> the model class
 */
public final class EloquentBuilder<T extends Model> extends EloquentAggregates<T> {

    private static final int DEFAULT_CHUNK = 1000;

    EloquentBuilder(ModelQuery<T> source, T model) {
        this(source, model, model.newBaseQuery());
        attachClassScopes();
    }

    EloquentBuilder(ModelQuery<T> source, T model, Builder query) {
        super(source, model, query);
    }

    /**
     * Returns existing models built from rows, without a query. While
     * {@link ModelQuery#preventsLazyLoading()} is on and there is more than one row, each model is
     * marked so that a lazy relation read on it throws.
     *
     * @param rows the rows, never {@code null}
     * @return the models, in row order, never {@code null}
     */
    public ModelCollection<T> hydrate(List<? extends Map<String, ?>> rows) {
        List<T> models = new ArrayList<>(rows.size());
        // Laravel's Builder::hydrate: only a result of more than one row is marked
        boolean isMarked = rows.size() > 1 && ModelQuery.preventsLazyLoading();
        for (Map<String, ?> row : rows) {
            T model = hydrateOne(row);
            if (isMarked) {
                model.markLazyLoadingPrevented();
            }
            models.add(model);
        }
        return new ModelCollection<>(models, source);
    }

    /**
     * Returns existing models built from rows, without a query, as {@link #hydrate(List)} does.
     *
     * @param rows the rows, never {@code null}
     * @return the models, in row order, never {@code null}
     */
    public ModelCollection<T> hydrate(Rows rows) {
        return hydrate(rows.toMaps());
    }

    private T hydrateOne(Map<String, ?> row) {
        return hydrateOne(row, castsToMerge(), rowHook());
    }

    private T hydrateOne(Map<String, ?> row, Map<String, Cast<?>> casts, Consumer<? super T> hook) {
        T loaded = source.newModel();
        // Before hydrateFrom, so retrieved() already reads through the casts (Laravel newFromBuilder).
        if (!casts.isEmpty()) {
            loaded.mergeResolvedCasts(casts);
        }
        loaded.hydrateFrom(new LinkedHashMap<String, Object>(row));
        if (hook != null) {
            hook.accept(loaded);
        }
        return loaded;
    }

    // ---- reads ----

    /**
     * Runs the query and returns its models.
     *
     * @return the models, never {@code null}
     */
    public ModelCollection<T> get() {
        return eagerLoaded(hydrate(scoped().get()));
    }

    /**
     * Returns the first matching model.
     *
     * @return the model, or empty
     */
    public Optional<T> first() {
        Optional<Row> row = scoped().first();
        if (!row.isPresent()) {
            return Optional.empty();
        }
        T found = hydrateOne(row.get().toMap());
        eagerLoaded(new ModelCollection<>(Collections.singletonList(found), source));
        return Optional.of(found);
    }

    /**
     * Returns the first matching model or throws.
     *
     * @return the model, never {@code null}
     * @throws ModelNotFoundException if none matches: {@code "No query results for model [Class]."}
     */
    public T firstOrFail() {
        Optional<T> found = first();
        if (!found.isPresent()) {
            throw notFound(Collections.emptyList());
        }
        return found.get();
    }

    /**
     * Returns the first matching model, or the callback's result when none matches.
     *
     * @param fallback gives the result when none matches, never {@code null}
     * @return the model or the fallback's result
     */
    public T firstOr(Supplier<T> fallback) {
        Optional<T> found = first();
        return found.isPresent() ? found.get() : fallback.get();
    }

    /**
     * Returns the first model where a column equals a value.
     *
     * @param column the column, never {@code null}
     * @param value the value
     * @return the model, or empty
     */
    public Optional<T> firstWhere(String column, Object value) {
        return where(column, value).first();
    }

    /**
     * Returns the first model where a column compares to a value.
     *
     * @param column the column, never {@code null}
     * @param operator the operator, never {@code null}
     * @param value the value
     * @return the model, or empty
     */
    public Optional<T> firstWhere(String column, String operator, Object value) {
        return where(column, operator, value).first();
    }

    /**
     * Returns the only matching model, reading at most two rows.
     *
     * @return the model, never {@code null}
     * @throws ModelNotFoundException if none matches
     * @throws MultipleRecordsFoundException if more than one matches
     */
    public T sole() {
        ModelCollection<T> found = take(2).get();
        if (found.isEmpty()) {
            throw notFound(Collections.emptyList());
        }
        if (found.size() > 1) {
            throw new MultipleRecordsFoundException(found.size());
        }
        return found.get(0);
    }

    /**
     * Finds a model by its primary key.
     *
     * <p>A collection of keys is refused: Laravel's {@code find} switches to {@code findMany} for
     * one, which a single return type cannot express here. {@link #find(Collection)} and
     * {@link #findMany(Collection)} take collections.
     *
     * @param id the key, or a model whose key to use
     * @return the model, or empty
     * @throws IllegalArgumentException if {@code id} is a {@link Collection}
     */
    public Optional<T> find(Object id) {
        if (id instanceof Collection) {
            throw new IllegalArgumentException("find() takes one key; use findMany() for a collection of keys");
        }
        return whereKey(id).first();
    }

    /**
     * Finds the models with the given keys, as {@link #findMany(Collection)}; the overload Laravel
     * reaches by passing an array to {@code find}.
     *
     * @param ids the keys, or models whose keys to use, never {@code null}
     * @return the models found, in the database's order, never {@code null}
     */
    public ModelCollection<T> find(Collection<?> ids) {
        return findMany(ids);
    }

    /**
     * Finds the models with the given keys; no query runs for an empty collection. On a composite
     * key model each key is a {@link CompositeKey} (or a model), duplicates are dropped, and the
     * keys are split over as many queries as the binding limit needs; the result then follows the
     * order of those queries, with no global order.
     *
     * @param ids the keys, never {@code null}
     * @return the models found, in the database's order, never {@code null}
     * @throws IllegalArgumentException if a key is not a {@link CompositeKey} of the key size
     */
    public ModelCollection<T> findMany(Collection<?> ids) {
        if (ids.isEmpty()) {
            return new ModelCollection<>(new ArrayList<T>(), source);
        }
        if (model.isCompositeKey()) {
            return findManyComposite(ids);
        }
        return whereKey(ids).get();
    }

    // copy() keeps the scopes, eager loads and row hook on every chunk's query.
    private ModelCollection<T> findManyComposite(Collection<?> ids) {
        List<CompositeKey> keys = CompositeKeys.distinct(model, ids);
        List<T> found = new ArrayList<>();
        for (List<CompositeKey> chunk : CompositeKeyQueries.chunks(this, keys)) {
            found.addAll(copy().whereKey(chunk).get());
        }
        return new ModelCollection<>(found, source);
    }

    /**
     * Finds a model by its primary key or throws.
     *
     * @param id the key
     * @return the model, never {@code null}
     * @throws ModelNotFoundException if there is none: {@code "No query results for model [Class] 5"}
     */
    public T findOrFail(Object id) {
        Optional<T> found = find(id);
        if (!found.isPresent()) {
            throw notFound(Collections.singletonList(id));
        }
        return found.get();
    }

    /**
     * Finds the models with the given keys, or throws naming the keys not found.
     *
     * @param ids the keys, never {@code null}
     * @return the models, never {@code null}
     * @throws ModelNotFoundException if any key is not found, listing those keys
     */
    public ModelCollection<T> findOrFail(Collection<?> ids) {
        ModelCollection<T> found = findMany(ids);
        Collection<Object> distinct = new LinkedHashSet<>(ids);
        if (found.size() == distinct.size()) {
            return found;
        }
        List<Object> missing = new ArrayList<>();
        for (Object id : distinct) {
            if (!found.find(id).isPresent()) {
                missing.add(id);
            }
        }
        throw notFound(missing);
    }

    /**
     * Finds a model by its primary key, or returns a new unsaved one.
     *
     * @param id the key
     * @return the model, never {@code null}
     */
    public T findOrNew(Object id) {
        Optional<T> found = find(id);
        return found.isPresent() ? found.get() : source.newModel();
    }

    /**
     * Finds a model by its primary key, or returns the callback's result.
     *
     * @param id the key
     * @param fallback gives the result when there is none, never {@code null}
     * @return the model or the fallback's result
     */
    public T findOr(Object id, Supplier<T> fallback) {
        Optional<T> found = find(id);
        return found.isPresent() ? found.get() : fallback.get();
    }

    /**
     * Returns one column of the first matching row, read as {@link #get()} reads it: through the
     * accessor, then the cast (including {@code withCasts}), of the column's result name, which
     * is the alias or the part after the last dot. A model is built for the row only when that
     * name has an accessor or a cast.
     *
     * @param column the column, never {@code null}
     * @return the value, or empty when no row matches, or when the value is {@code null} and the
     *     column has no accessor or cast
     * @throws NullPointerException if {@code column} is {@code null}
     * @throws InvalidCastException if a cast cannot read the value
     * @apiNote For the raw value use {@code toBase().value(column)}. The model sees only the
     *     plucked column, so an accessor that reads other attributes sees them as absent; the
     *     model's {@code retrieved()} hook, the {@code RETRIEVED} listeners and the builder's row
     *     hook run for the row then.
     */
    public Optional<Object> value(String column) {
        String name = Results.resultName(column);
        if (!readsThrough(name)) {
            return scoped().value(column);
        }
        List<Object> first = toBase().limit(1).pluck(column);
        if (first.isEmpty()) {
            return Optional.empty();
        }
        ModelCollection<T> models = hydrate(Collections.singletonList(row(name, first.get(0))));
        return Optional.ofNullable(models.get(0).getAttribute(name));
    }

    /**
     * Returns one column of every matching row, read as {@link #get()} reads it: through the
     * accessor, then the cast (including {@code withCasts}), of the column's result name, which
     * is the alias or the part after the last dot. A model is built per row only when that name
     * has an accessor or a cast.
     *
     * @param column the column, never {@code null}
     * @return the values, never {@code null}
     * @throws NullPointerException if {@code column} is {@code null}
     * @throws InvalidCastException if a cast cannot read a value
     * @apiNote For raw values use {@code toBase().pluck(column)}. The model sees only the plucked
     *     column, so an accessor that reads other attributes sees them as absent; the model's
     *     {@code retrieved()} hook, the {@code RETRIEVED} listeners and the builder's row hook run
     *     for each row then.
     */
    public List<Object> pluck(String column) {
        List<Object> raw = scoped().pluck(column);
        String name = Results.resultName(column);
        if (!readsThrough(name)) {
            return raw;
        }
        List<Map<String, Object>> rows = new ArrayList<>(raw.size());
        for (Object value : raw) {
            rows.add(row(name, value));
        }
        List<Object> values = new ArrayList<>(raw.size());
        for (T read : hydrate(rows)) {
            values.add(read.getAttribute(name));
        }
        return Collections.unmodifiableList(values);
    }

    /**
     * Returns one column of every matching row keyed by another column, in row order; when two
     * rows share a key the later one wins. Values and keys are read as {@link #get()} reads them:
     * through the accessor, then the cast (including {@code withCasts}), of each column's result
     * name, which is the alias or the part after the last dot. A model is built per row only when
     * one of the two names has an accessor or a cast.
     *
     * @param column the value column, never {@code null}
     * @param key the key column, never {@code null}
     * @return the values by key, never {@code null}
     * @throws NullPointerException if {@code column} or {@code key} is {@code null}
     * @throws InvalidCastException if a cast cannot read a value or a key
     * @apiNote For raw values use {@code toBase().pluck(column, key)}. The model sees only the
     *     plucked column and the key column, so an accessor that reads other attributes sees them
     *     as absent; the model's {@code retrieved()} hook, the {@code RETRIEVED} listeners and the
     *     builder's row hook run for each row then. A later row wins also when two keys read to
     *     the same value.
     */
    public Map<Object, Object> pluck(String column, String key) {
        Map<Object, Object> raw = scoped().pluck(column, key);
        String name = Results.resultName(column);
        String keyName = Results.resultName(key);
        if (!readsThrough(name) && !readsThrough(keyName)) {
            return raw;
        }
        List<Map<String, Object>> rows = new ArrayList<>(raw.size());
        for (Map.Entry<Object, Object> entry : raw.entrySet()) {
            Map<String, Object> row = row(name, entry.getValue());
            row.put(keyName, entry.getKey());
            rows.add(row);
        }
        Map<Object, Object> values = new LinkedHashMap<>();
        for (T read : hydrate(rows)) {
            values.put(read.getAttribute(keyName), read.getAttribute(name));
        }
        return Collections.unmodifiableMap(values);
    }

    /** Tells whether {@code get()} would read the result name through an accessor or a cast. */
    private boolean readsThrough(String name) {
        return model.hasGetter(name) || model.hasCast(name) || castsToMerge().containsKey(name);
    }

    private static Map<String, Object> row(String name, Object value) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put(name, value);
        return row;
    }

    /**
     * Counts the matching rows.
     *
     * @return the count
     */
    public long count() {
        return scoped().count();
    }

    /**
     * Sums a column as an exact decimal at a scale, rounded half up; as
     * {@link Builder#sumDecimal(String, int)}.
     *
     * @param column the column, never {@code null}
     * @param scale the digits after the point, 0 or more
     * @return the sum at {@code scale}, never {@code null}
     * @throws NullPointerException if {@code column} is {@code null}
     * @throws IllegalArgumentException if {@code scale} is negative
     */
    public BigDecimal sumDecimal(String column, int scale) {
        return scoped().sumDecimal(column, scale);
    }

    /**
     * Sums a column as an exact decimal at a scale, rounded with a mode; as
     * {@link Builder#sumDecimal(String, int, RoundingMode)}.
     *
     * @param column the column, never {@code null}
     * @param scale the digits after the point, 0 or more
     * @param mode how the sum is rounded, never {@code null}
     * @return the sum at {@code scale}, never {@code null}
     * @throws NullPointerException if {@code column} or {@code mode} is {@code null}
     * @throws IllegalArgumentException if {@code scale} is negative
     */
    public BigDecimal sumDecimal(String column, int scale, RoundingMode mode) {
        return scoped().sumDecimal(column, scale, mode);
    }

    /**
     * Returns whether any row matches.
     *
     * @return whether a row exists
     */
    public boolean exists() {
        return scoped().exists();
    }

    private ModelNotFoundException notFound(List<?> ids) {
        return new ModelNotFoundException(model.getClass(), ids);
    }

    // ---- chunks and streams ----

    // Orders the query a terminal runs on; with no scope attached that is this builder's own query.
    private Builder orderedByKey() {
        Builder ordered = scoped();
        if (ordered.getOrders().isEmpty() && ordered.getUnionOrders().isEmpty()) {
            orderByKeyColumns(ordered);
        }
        return ordered;
    }

    private void orderByKeyColumns(Builder ordered) {
        if (!model.isCompositeKey()) {
            ordered.orderBy(model.getQualifiedKeyName(), "asc");
            return;
        }
        for (String column : model.keyColumns()) {
            ordered.orderBy(model.qualifyColumn(column), "asc");
        }
    }

    /**
     * Reads the models in chunks by offset, ordered by the key when the query has no order.
     *
     * @param count the models per chunk, at least 1
     * @param callback takes each chunk; returning {@code false} stops, never {@code null}
     * @return {@code false} when the callback stopped early
     */
    public boolean chunk(int count, Predicate<ModelCollection<T>> callback) {
        return orderedByKey().chunk(count, rows -> callback.test(eagerLoaded(hydrate(rows))));
    }

    /**
     * Visits each model, reading in chunks of 1000.
     *
     * @param callback takes each model; returning {@code false} stops, never {@code null}
     * @return {@code false} when the callback stopped early
     */
    public boolean each(Predicate<T> callback) {
        return each(callback, DEFAULT_CHUNK);
    }

    /**
     * Visits each model, reading in chunks.
     *
     * @param callback takes each model; returning {@code false} stops, never {@code null}
     * @param count the models per chunk, at least 1
     * @return {@code false} when the callback stopped early
     */
    public boolean each(Predicate<T> callback, int count) {
        return chunk(count, models -> {
            for (T one : models) {
                if (!callback.test(one)) {
                    return false;
                }
            }
            return true;
        });
    }

    /**
     * Reads the models in chunks by every key column on a composite model, by the primary key
     * otherwise, which stays correct while rows change.
     *
     * @param count the models per chunk, at least 1
     * @param callback takes each chunk; returning {@code false} stops, never {@code null}
     * @return {@code false} when the callback stopped early
     */
    public boolean chunkById(int count, Predicate<ModelCollection<T>> callback) {
        if (model.isCompositeKey()) {
            return scoped().chunkById(count, rows -> callback.test(eagerLoaded(hydrate(rows))), model.keyColumns());
        }
        return chunkById(count, callback, model.getKeyName(), model.getKeyName());
    }

    /**
     * Reads the models in chunks by a column.
     *
     * @param count the models per chunk, at least 1
     * @param callback takes each chunk; returning {@code false} stops, never {@code null}
     * @param column the column to page by, never {@code null}
     * @param alias the column's name in the rows, never {@code null}
     * @return {@code false} when the callback stopped early
     */
    public boolean chunkById(int count, Predicate<ModelCollection<T>> callback, String column, String alias) {
        return scoped().chunkById(count, rows -> callback.test(eagerLoaded(hydrate(rows))), column, alias);
    }

    /**
     * Returns the models as a lazy sequence, read in chunks of 1000 by offset.
     *
     * @return the models, read as iterated, never {@code null}
     */
    public Iterable<T> lazy() {
        return lazy(DEFAULT_CHUNK);
    }

    /**
     * Returns the models as a lazy sequence, read in chunks by offset.
     *
     * @param count the rows per read, at least 1
     * @return the models, read as iterated, never {@code null}
     */
    public Iterable<T> lazy(int count) {
        return mapped(orderedByKey().lazy(count), count);
    }

    /**
     * Returns the models as a lazy sequence, read in chunks by every key column on a composite
     * model, by the primary key otherwise.
     *
     * @param count the rows per read, at least 1
     * @return the models, read as iterated, never {@code null}
     */
    public Iterable<T> lazyById(int count) {
        if (model.isCompositeKey()) {
            return mapped(scoped().lazyById(count, model.keyColumns()), count);
        }
        return lazyById(count, model.getKeyName(), model.getKeyName());
    }

    /**
     * Returns the models as a lazy sequence, read in chunks by a column.
     *
     * @param count the rows per read, at least 1
     * @param column the column to page by, never {@code null}
     * @param alias the column's name in the rows, never {@code null}
     * @return the models, read as iterated, never {@code null}
     */
    public Iterable<T> lazyById(int count, String column, String alias) {
        return mapped(scoped().lazyById(count, column, alias), count);
    }

    private Iterable<T> mapped(Iterable<Row> rows, int count) {
        // Lazy-load prevention marks per page, as Laravel's lazy() hydrates each page as a whole.
        if (hasEagerLoads() || ModelQuery.preventsLazyLoading()) {
            Map<String, Consumer<EloquentBuilder<?>>> eager = getEagerLoads();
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
                    return hydrateOne(it.next().toMap());
                }
            };
        };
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
                    page.add(hydrateOne(rows.next().toMap()));
                }
                if (page.size() > 1 && ModelQuery.preventsLazyLoading()) {
                    page.forEach(Model::markLazyLoadingPrevented);
                }
                eagerLoad(page, eager, false);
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

    /**
     * Streams the models through one open {@link QueryCursor}; close it, best with try-with-resources.
     * {@code stream()} on it releases the connection only when the stream is closed.
     *
     * <p>Eager loads are refused: loading them per row would run one query per model, and Laravel
     * ignores them here. {@link #lazy(int)} reads in pages and eager loads each page.
     *
     * <p>The casts and the row hook are read once, when the cursor opens; a change to this builder
     * afterwards does not reach rows already streaming.
     *
     * <p>The cursor holds its session until it is closed, so a long loop over it leaves a PostgreSQL
     * connection idle in transaction. Writing through the same database inside the loop needs a
     * second connection, and a pool of one deadlocks. Use {@link #lazy(int)} for a slow loop or one
     * that writes.
     *
     * @return the open cursor, never {@code null}
     * @throws IllegalStateException if eager loads are set
     */
    public QueryCursor<T> cursor() {
        if (hasEagerLoads()) {
            throw new IllegalStateException("Eager loading is not supported with cursor(); use lazy()");
        }
        Map<String, Cast<?>> casts = castsToMerge();
        Consumer<? super T> hook = rowHook();
        return scoped().cursor().map(row -> hydrateOne(row.toMap(), casts, hook));
    }

    // ---- pages ----

    /**
     * Returns the first page, of the model's page size.
     *
     * @return the page, never {@code null}
     */
    public ModelPage<T> paginate() {
        return paginate(model.getPerPage(), 1);
    }

    /**
     * Returns the first page.
     *
     * @param perPage the models per page, at least 1
     * @return the page, never {@code null}
     */
    public ModelPage<T> paginate(int perPage) {
        return paginate(perPage, 1);
    }

    /**
     * Returns one page with the total count.
     *
     * @param perPage the models per page, at least 1
     * @param page the page number, from 1
     * @return the page, never {@code null}
     */
    public ModelPage<T> paginate(int perPage, int page) {
        LengthAwarePage rows = scoped().paginate(perPage, page);
        return new ModelPage<>(rows, eagerLoaded(hydrate(rows.items())));
    }

    /**
     * Returns the first page without a total, of the model's page size.
     *
     * @return the page, never {@code null}
     */
    public SimpleModelPage<T> simplePaginate() {
        return simplePaginate(model.getPerPage(), 1);
    }

    /**
     * Returns the first page without a total.
     *
     * @param perPage the models per page, at least 1
     * @return the page, never {@code null}
     */
    public SimpleModelPage<T> simplePaginate(int perPage) {
        return simplePaginate(perPage, 1);
    }

    /**
     * Returns one page without a total.
     *
     * @param perPage the models per page, at least 1
     * @param page the page number, from 1
     * @return the page, never {@code null}
     */
    public SimpleModelPage<T> simplePaginate(int perPage, int page) {
        SimplePage rows = scoped().simplePaginate(perPage, page);
        return new SimpleModelPage<>(rows, eagerLoaded(hydrate(rows.items())));
    }

    /**
     * Returns the first cursor page, of the model's page size.
     *
     * @return the page, never {@code null}
     */
    public CursorModelPage<T> cursorPaginate() {
        return cursorPaginate(model.getPerPage(), null);
    }

    /**
     * Returns the first cursor page.
     *
     * @param perPage the models per page, at least 1
     * @return the page, never {@code null}
     */
    public CursorModelPage<T> cursorPaginate(int perPage) {
        return cursorPaginate(perPage, null);
    }

    /**
     * Returns the cursor page a cursor points to, ordered by the qualified key columns when the
     * query has no order.
     *
     * @param perPage the models per page, at least 1
     * @param cursor the cursor from an earlier page, or {@code null} for the first page
     * @return the page, never {@code null}
     */
    public CursorModelPage<T> cursorPaginate(int perPage, Cursor cursor) {
        CursorPage rows = orderedByKey().cursorPaginate(perPage, cursor);
        return new CursorModelPage<>(rows, eagerLoaded(hydrate(rows.items())));
    }
}
