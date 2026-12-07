package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.eloquent.exception.ModelNotFoundException;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What the finders do on a composite-key model, whatever the database. Each test runs on a fresh
 * table seeded with the rows (1,1), (1,2), (2,1) and (2,2); a subclass supplies the database.
 */
abstract class CompositeKeyFinderContract {

    /** A composite-key model with timestamps. */
    static final class ProductLevelPrice extends Model {
        static final ModelQuery<ProductLevelPrice> QUERY = ModelQuery.of(ProductLevelPrice.class,
                ProductLevelPrice::new);

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }
    }

    /** The same table as {@link ProductLevelPrice}, with listeners registered by the hook test only. */
    static final class HookedPrice extends Model {
        static final ModelQuery<HookedPrice> QUERY = ModelQuery.of(HookedPrice.class, HookedPrice::new);

        @Override
        protected String table() {
            return "product_level_prices";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }
    }

    /** A soft-deleting composite-key model on its own table. */
    static final class TrashedPrice extends Model {
        static final ModelQuery<TrashedPrice> QUERY = ModelQuery.of(TrashedPrice.class, TrashedPrice::new);

        @Override
        protected String table() {
            return "trashed_prices";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }

        @Override
        protected boolean softDeletes() {
            return true;
        }
    }

    private static final int[][] SEEDED = {{1, 1}, {1, 2}, {2, 1}, {2, 2}};

    private QueryFactory db;
    private ModelQuery<ProductLevelPrice> prices;

    /** Opens a new, empty database and returns its query factory. */
    abstract QueryFactory open() throws Exception;

    /** Returns the schema builder of the database {@link #open()} returned. */
    abstract Schema schema(Connection connection);

    /** Releases what {@link #open()} acquired. */
    void close() throws Exception {
    }

    @BeforeEach
    void setUp() throws Exception {
        db = open();
        Connection connection = db.connection();
        schema(connection).create("product_level_prices", t -> {
            t.integer("product_id");
            t.integer("level_id");
            t.integer("price");
            t.timestamps();
            t.primary("product_id", "level_id");
        });
        schema(connection).create("trashed_prices", t -> {
            t.integer("product_id");
            t.integer("level_id");
            t.integer("price");
            t.timestamps();
            t.softDeletes();
            t.primary("product_id", "level_id");
        });
        for (int[] key : SEEDED) {
            String values = key[0] + ", " + key[1] + ", " + (key[0] * 10 + key[1]);
            connection.statement("insert into product_level_prices (product_id, level_id, price) values ("
                    + values + ")");
            connection.statement("insert into trashed_prices (product_id, level_id, price) values ("
                    + values + ")");
        }
        prices = ProductLevelPrice.QUERY.on(db);
    }

    @AfterEach
    void tearDown() throws Exception {
        HookedPrice.QUERY.events().forget();
        close();
    }

    private static Set<CompositeKey> keysOf(Iterable<? extends Model> models) {
        Set<CompositeKey> keys = new HashSet<>();
        for (Model model : models) {
            keys.add((CompositeKey) model.getKey());
        }
        return keys;
    }

    private static Set<CompositeKey> keys(CompositeKey... keys) {
        return new HashSet<>(Arrays.asList(keys));
    }

    private int rowCount(String table) {
        return ((Number) db.connection().select("select count(*) as n from " + table).get(0).get("n")).intValue();
    }

    @Test
    void findReturnsOnlyMatchingRow() {
        Optional<ProductLevelPrice> found = prices.find(CompositeKey.of(1, 2));

        assertTrue(found.isPresent());
        assertEquals(CompositeKey.of(1, 2), found.get().getKey());
        assertEquals(12, ((Number) found.get().getAttribute("price")).intValue());
        assertTrue(found.get().exists());
    }

    @Test
    void findOnMissReturnsEmpty() {
        assertFalse(prices.find(CompositeKey.of(9, 9)).isPresent());
    }

    @Test
    void findOrFailMissThrowsModelNotFoundWithKeyInMessage() {
        ModelNotFoundException thrown = assertThrows(ModelNotFoundException.class,
                () -> prices.findOrFail(CompositeKey.of(9, 9)));

        assertTrue(thrown.getMessage().contains("[9, 9]"));
        assertTrue(thrown.getMessage().contains(ProductLevelPrice.class.getName()));
    }

    @Test
    void findOrNewReturnsNewModelOnMiss() {
        ProductLevelPrice created = prices.query().findOrNew(CompositeKey.of(9, 9));

        assertFalse(created.exists());
        assertEquals(null, created.getKey());
    }

    @Test
    void findOrNewReturnsExistingModelOnHit() {
        ProductLevelPrice found = prices.query().findOrNew(CompositeKey.of(2, 1));

        assertTrue(found.exists());
        assertEquals(CompositeKey.of(2, 1), found.getKey());
    }

    @Test
    void findOrRunsCallbackOnMiss() {
        AtomicInteger calls = new AtomicInteger();
        ProductLevelPrice fallback = prices.newModel();

        ProductLevelPrice missed = prices.query().findOr(CompositeKey.of(9, 9), () -> {
            calls.incrementAndGet();
            return fallback;
        });
        ProductLevelPrice hit = prices.query().findOr(CompositeKey.of(1, 1), () -> {
            calls.incrementAndGet();
            return fallback;
        });

        assertSame(fallback, missed);
        assertEquals(CompositeKey.of(1, 1), hit.getKey());
        assertEquals(1, calls.get());
    }

    @Test
    void findManyReturnsExactlyRequestedRows() {
        ModelCollection<ProductLevelPrice> found = prices.findMany(
                Arrays.asList(CompositeKey.of(1, 1), CompositeKey.of(2, 2)));

        assertEquals(2, found.size());
        assertEquals(keys(CompositeKey.of(1, 1), CompositeKey.of(2, 2)), keysOf(found));
    }

    @Test
    void findManyDropsDuplicatesAndAnEmptyListReturnsNothing() {
        ModelCollection<ProductLevelPrice> found = prices.findMany(
                Arrays.asList(CompositeKey.of(1, 1), CompositeKey.of(1, 1)));

        assertEquals(1, found.size());
        assertTrue(prices.findMany(Collections.emptyList()).isEmpty());
    }

    @Test
    void whereKeyFiltersRows() {
        ModelCollection<ProductLevelPrice> one = prices.query().whereKey(CompositeKey.of(2, 1)).get();
        ModelCollection<ProductLevelPrice> two = prices.query()
                .whereKey(Arrays.asList(CompositeKey.of(1, 2), CompositeKey.of(2, 2))).get();

        assertEquals(keys(CompositeKey.of(2, 1)), keysOf(one));
        assertEquals(keys(CompositeKey.of(1, 2), CompositeKey.of(2, 2)), keysOf(two));
    }

    @Test
    void whereKeyNotReturnsOtherThree() {
        ModelCollection<ProductLevelPrice> others = prices.query().whereKeyNot(CompositeKey.of(1, 1)).get();

        assertEquals(keys(CompositeKey.of(1, 2), CompositeKey.of(2, 1), CompositeKey.of(2, 2)), keysOf(others));
    }

    @Test
    void whereKeyNotOfTwoKeysReturnsOtherTwoAndOfNoKeysReturnsAll() {
        ModelCollection<ProductLevelPrice> others = prices.query()
                .whereKeyNot(Arrays.asList(CompositeKey.of(1, 1), CompositeKey.of(2, 2))).get();
        ModelCollection<ProductLevelPrice> all = prices.query().whereKeyNot(Collections.emptyList()).get();

        assertEquals(keys(CompositeKey.of(1, 2), CompositeKey.of(2, 1)), keysOf(others));
        assertEquals(4, all.size());
    }

    @Test
    void staticFacadesFindFindManyFindOrFail() {
        Optional<ProductLevelPrice> found = prices.find(CompositeKey.of(2, 2));
        ModelCollection<ProductLevelPrice> many = prices.findMany(
                Arrays.asList(CompositeKey.of(1, 2), CompositeKey.of(2, 1)));
        ProductLevelPrice orFail = prices.findOrFail(CompositeKey.of(1, 1));
        ModelCollection<ProductLevelPrice> viaFind = prices.find(Arrays.asList(CompositeKey.of(1, 1)));

        assertEquals(CompositeKey.of(2, 2), found.get().getKey());
        assertEquals(keys(CompositeKey.of(1, 2), CompositeKey.of(2, 1)), keysOf(many));
        assertEquals(CompositeKey.of(1, 1), orFail.getKey());
        assertEquals(1, viaFind.size());
        assertThrows(ModelNotFoundException.class, () -> prices.findOrFail(CompositeKey.of(8, 8)));
    }

    @Test
    void findOrFailOfCollectionNamesTheMissingKey() {
        ModelNotFoundException thrown = assertThrows(ModelNotFoundException.class,
                () -> prices.query().findOrFail(Arrays.asList(CompositeKey.of(1, 1), CompositeKey.of(9, 9))));

        assertTrue(thrown.getMessage().contains("[9, 9]"));
        assertFalse(thrown.getMessage().contains("[1, 1]"));
    }

    @Test
    void destroyReturnsTwoAndRunsHooks() {
        AtomicInteger deleting = new AtomicInteger();
        HookedPrice.QUERY.events().deleting(m -> {
            deleting.incrementAndGet();
            return true;
        });

        int destroyed = HookedPrice.QUERY.on(db)
                .destroy(Arrays.asList(CompositeKey.of(1, 1), CompositeKey.of(2, 2)));

        assertEquals(2, destroyed);
        assertEquals(2, deleting.get());
        assertEquals(2, rowCount("product_level_prices"));
        assertEquals(keys(CompositeKey.of(1, 2), CompositeKey.of(2, 1)),
                keysOf(prices.all()));
    }

    @Test
    void destroyOfVarargsKeysAndNoKeys() {
        int none = prices.destroy(Collections.emptyList());
        int one = prices.destroy(CompositeKey.of(1, 2));

        assertEquals(0, none);
        assertEquals(1, one);
        assertEquals(3, rowCount("product_level_prices"));
    }

    @Test
    void forceDestroyRemovesSoftDeletedRows() {
        ModelQuery<TrashedPrice> trashed = TrashedPrice.QUERY.on(db);
        trashed.findOrFail(CompositeKey.of(1, 1)).delete();
        trashed.findOrFail(CompositeKey.of(2, 2)).delete();
        assertEquals(2, trashed.all().size());
        assertEquals(0, trashed.destroy(Arrays.asList(CompositeKey.of(1, 1), CompositeKey.of(2, 2))));

        int removed = trashed.forceDestroy(Arrays.asList(CompositeKey.of(1, 1), CompositeKey.of(2, 2)));

        assertEquals(2, removed);
        assertEquals(2, rowCount("trashed_prices"));
        assertEquals(keys(CompositeKey.of(1, 2), CompositeKey.of(2, 1)), keysOf(trashed.all()));
    }
}
