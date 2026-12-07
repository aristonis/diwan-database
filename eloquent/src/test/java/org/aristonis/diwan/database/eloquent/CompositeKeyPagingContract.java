package org.aristonis.diwan.database.eloquent;

import org.aristonis.diwan.database.Rows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.eloquent.exception.LazyLoadingViolationException;
import org.aristonis.diwan.database.eloquent.page.CursorModelPage;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.aristonis.diwan.database.query.Cursor;
import org.aristonis.diwan.database.query.QueryFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Keyset paging of a composite-key model against a real database. A subclass supplies the
 * connection; every test runs on the same seven rows with a repeating first key column, so a
 * page boundary falls inside a run of equal first parts.
 */
abstract class CompositeKeyPagingContract {

    private static final List<String> KEY_COLUMNS = Arrays.asList("product_id", "level_id");
    private static final String TABLE = "product_level_prices";
    private static final String[] ALL_KEYS = {"1-1", "1-2", "1-3", "2-1", "2-2", "3-1", "3-2"};
    private static final int PAGE = 3;

    /** A composite-key model on {@code product_level_prices}, no timestamps. */
    static final class ProductLevelPrice extends Model {
        static final ModelQuery<ProductLevelPrice> QUERY =
                ModelQuery.of(ProductLevelPrice.class, ProductLevelPrice::new);

        @Override
        protected String table() {
            return TABLE;
        }

        @Override
        protected List<String> compositeKey() {
            return KEY_COLUMNS;
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(ProductLevelPrice.class).add("items", ProductLevelPrice::items);
        }

        public HasMany<Item> items() {
            return hasMany(Item.class, "product_id", "product_id");
        }
    }

    /** A child row linked to a price by the product column. */
    static final class Item extends Model {
        static final ModelQuery<Item> QUERY = ModelQuery.of(Item.class, Item::new);

        @Override
        protected String table() {
            return "items";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }
    }

    private Connection connection;
    private QueryFactory db;
    private ModelQuery<ProductLevelPrice> prices;
    private final List<String> executed = new ArrayList<>();

    /**
     * Opens the database of the run, or skips the test when it is not available.
     *
     * @return a connection to an empty database, never {@code null}
     * @throws Exception if the database cannot be opened
     */
    abstract Connection openConnection() throws Exception;

    /**
     * Wraps the connection of the run in its query builder.
     *
     * @param opened the connection from {@link #openConnection()}, never {@code null}
     * @return the query factory, never {@code null}
     */
    abstract QueryFactory factoryOf(Connection opened);

    /**
     * Releases what {@link #openConnection()} opened.
     *
     * @throws Exception if closing fails
     */
    abstract void closeConnection() throws Exception;

    @BeforeEach
    void open() throws Exception {
        connection = openConnection();
        db = factoryOf(connection);
        connection.statement("create table \"" + TABLE + "\" (\"product_id\" integer not null, "
                + "\"level_id\" integer not null, \"price\" integer not null, "
                + "primary key (\"product_id\", \"level_id\"))");
        connection.statement("create table \"items\" (\"id\" integer primary key, \"product_id\" integer not null)");
        for (String key : ALL_KEYS) {
            int a = Integer.parseInt(key.substring(0, 1));
            int b = Integer.parseInt(key.substring(2));
            connection.statement("insert into \"" + TABLE + "\" (\"product_id\", \"level_id\", \"price\") values ("
                    + a + ", " + b + ", " + (a * 10 + b) + ")");
        }
        connection.statement("insert into \"items\" (\"id\", \"product_id\") values (1, 1), (2, 1), (3, 2)");
        prices = ProductLevelPrice.QUERY.on(db);
        connection.events().listen(event -> executed.add(event.sql()));
    }

    @AfterEach
    void close() throws Exception {
        ModelQuery.preventLazyLoading(false);
        closeConnection();
    }

    private static String keyOf(org.aristonis.diwan.database.Row row) {
        return ((Number) row.get("product_id")).longValue() + "-" + ((Number) row.get("level_id")).longValue();
    }

    private static String keyOf(Model model) {
        return ((Number) model.getAttribute("product_id")).longValue() + "-"
                + ((Number) model.getAttribute("level_id")).longValue();
    }

    private static List<String> keysOf(ModelCollection<ProductLevelPrice> page) {
        List<String> keys = new ArrayList<>();
        for (ProductLevelPrice model : page) {
            keys.add(keyOf(model));
        }
        return keys;
    }

    private long eagerQueries() {
        return executed.stream().filter(sql -> sql.startsWith("select * from \"items\"")).count();
    }

    private void dropLastProduct() {
        connection.statement("delete from \"" + TABLE + "\" where \"product_id\" = 3");
    }

    @Test
    void chunkByIdYieldsPagesOfThreeThreeOneInKeyOrder() {
        List<List<String>> pages = new ArrayList<>();

        boolean completed = prices.query().chunkById(PAGE, page -> pages.add(keysOf(page)));

        assertTrue(completed);
        assertEquals(Arrays.asList(Arrays.asList("1-1", "1-2", "1-3"), Arrays.asList("2-1", "2-2", "3-1"),
                Collections.singletonList("3-2")), pages);
    }

    @Test
    void chunkByIdWhileCallbackUpdatesNonKeyColumnVisitsEveryRowOnce() {
        List<String> visited = new ArrayList<>();

        prices.query().chunkById(PAGE, page -> {
            for (ProductLevelPrice model : page) {
                visited.add(keyOf(model));
                model.setAttribute("price", ((Number) model.getAttribute("price")).intValue() + 1000);
                model.save();
            }
            return true;
        });

        assertEquals(Arrays.asList(ALL_KEYS), visited);
        Rows rows = connection.select("select \"price\" as p from \"" + TABLE
                + "\" where \"price\" < 1000");
        assertTrue(rows.isEmpty());
    }

    @Test
    void chunkByIdStopsWhenCallbackReturnsFalse() {
        List<List<String>> pages = new ArrayList<>();

        boolean completed = prices.query().chunkById(PAGE, page -> {
            pages.add(keysOf(page));
            return false;
        });

        assertFalse(completed);
        assertEquals(1, pages.size());
    }

    @Test
    void lazyByIdVisitsEveryRowOnceInAscendingKeyOrder() {
        List<String> visited = new ArrayList<>();

        for (ProductLevelPrice model : prices.query().lazyById(PAGE)) {
            visited.add(keyOf(model));
        }

        assertEquals(Arrays.asList(ALL_KEYS), visited);
    }

    @Test
    void chunkByIdWithEagerLoadHydratesPerPage() {
        List<Integer> itemCounts = new ArrayList<>();
        executed.clear();

        prices.query().with("items").chunkById(PAGE, page -> {
            for (ProductLevelPrice model : page) {
                assertTrue(model.relationLoaded("items"));
                itemCounts.add(((ModelCollection<?>) model.getRelationValue("items")).size());
            }
            return true;
        });

        assertEquals(3L, eagerQueries());
        assertEquals(Arrays.asList(2, 2, 2, 1, 1, 0, 0), itemCounts);
    }

    @Test
    void chunkByIdWithCountConstraintHydratesPerPage() {
        List<Long> counts = new ArrayList<>();

        prices.query().withCount("items").chunkById(PAGE, page -> {
            for (ProductLevelPrice model : page) {
                counts.add(((Number) model.getAttribute("items_count")).longValue());
            }
            return true;
        });

        assertEquals(Arrays.asList(2L, 2L, 2L, 1L, 1L, 0L, 0L), counts);
    }

    @Test
    void lazyByIdWithLazyLoadPreventionFailsOnLazyAccessLikeCompositeKeyChunkTest() {
        ModelQuery.preventLazyLoading(true);
        ProductLevelPrice first = prices.query().lazyById(PAGE).iterator().next();

        assertThrows(LazyLoadingViolationException.class, () -> first.related("items"));
    }

    @Test
    void explicitColumnChunkByIdStillPagesByThatColumn() {
        List<List<String>> pages = new ArrayList<>();

        prices.query().chunkById(PAGE, page -> pages.add(keysOf(page)), "price", "price");

        assertEquals(Arrays.asList(Arrays.asList("1-1", "1-2", "1-3"), Arrays.asList("2-1", "2-2", "3-1"),
                Collections.singletonList("3-2")), pages);
    }

    @Test
    void cursorPaginateWalksForwardAndBackOverRepeatingFirstColumn() {
        dropLastProduct();
        List<List<String>> forward = new ArrayList<>();
        Cursor cursor = null;
        CursorModelPage<ProductLevelPrice> page;
        do {
            page = prices.query().cursorPaginate(2, cursor);
            forward.add(keysOf(page.items()));
            cursor = page.nextCursor().orElse(null);
        } while (cursor != null && forward.size() < 10);

        assertEquals(Arrays.asList(Arrays.asList("1-1", "1-2"), Arrays.asList("1-3", "2-1"),
                Collections.singletonList("2-2")), forward);

        List<List<String>> backward = new ArrayList<>();
        Optional<Cursor> previous = page.previousCursor();
        while (previous.isPresent() && backward.size() < 10) {
            page = prices.query().cursorPaginate(2, previous.get());
            backward.add(keysOf(page.items()));
            previous = page.previousCursor();
        }
        assertEquals(Arrays.asList(Arrays.asList("1-3", "2-1"), Arrays.asList("1-1", "1-2")), backward);
    }

    @Test
    void cursorPaginateKeepsOwnOrder() {
        dropLastProduct();
        List<String> forward = new ArrayList<>();
        Cursor cursor = null;
        do {
            CursorModelPage<ProductLevelPrice> page = prices.query()
                    .query(base -> base.orderBy("price", "desc")).cursorPaginate(2, cursor);
            forward.addAll(keysOf(page.items()));
            cursor = page.nextCursor().orElse(null);
        } while (cursor != null && forward.size() < 10);

        assertEquals(Arrays.asList("2-2", "2-1", "1-3", "1-2", "1-1"), forward);
    }

    @Test
    void coreEachByIdAndDescFormsOnTheCoreBuilder() {
        List<List<String>> descPages = new ArrayList<>();
        List<String> each = new ArrayList<>();
        List<String> lazyDesc = new ArrayList<>();

        db.table(TABLE).chunkByIdDesc(PAGE, rows -> {
            List<String> keys = new ArrayList<>();
            for (var row : rows) {
                keys.add(keyOf(row));
            }
            return descPages.add(keys);
        }, KEY_COLUMNS);
        db.table(TABLE).eachById(row -> each.add(keyOf(row)), PAGE, KEY_COLUMNS);
        for (var row : db.table(TABLE).lazyByIdDesc(PAGE, KEY_COLUMNS)) {
            lazyDesc.add(keyOf(row));
        }

        assertEquals(Arrays.asList(Arrays.asList("3-2", "3-1", "2-2"), Arrays.asList("2-1", "1-3", "1-2"),
                Collections.singletonList("1-1")), descPages);
        assertEquals(Arrays.asList(ALL_KEYS), each);
        assertEquals(Arrays.asList("3-2", "3-1", "2-2", "2-1", "1-3", "1-2", "1-1"), lazyDesc);
    }
}
