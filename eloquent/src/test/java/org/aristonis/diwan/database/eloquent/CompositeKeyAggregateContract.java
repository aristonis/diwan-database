package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.LoggedQuery;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Relation aggregates on composite-key models against a real database; one subclass per database
 * supplies the connection, the query factory, the schema builder and the number of queries a large
 * collection needs.
 */
abstract class CompositeKeyAggregateContract {

    private static final int PRODUCTS = 100;
    private static final int LEVELS = 10;
    private static final int ITEM_CYCLE = 4;
    private static final double DELTA = 0.0001;

    /** A model keyed by product and level, whose relations name explicit columns. */
    static final class ProductLevelPrice extends Model {
        static final ModelQuery<ProductLevelPrice> QUERY =
                ModelQuery.of(ProductLevelPrice.class, ProductLevelPrice::new);

        @Override
        protected String table() {
            return "product_level_prices";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(ProductLevelPrice.class).add("items", ProductLevelPrice::items)
                    .add("samples", ProductLevelPrice::samples);
        }

        /** The items of the same product, so parents of one product share them. */
        public HasMany<Item> items() {
            return hasMany(Item.class, "product_id", "product_id");
        }

        /** The items of the same level, so parents of one product differ by their second key part. */
        public HasMany<Item> samples() {
            return hasMany(Item.class, "level_id", "level_id");
        }
    }

    /** A single-key related model with a numeric column. */
    static final class Item extends Model {
        static final ModelQuery<Item> QUERY = ModelQuery.of(Item.class, Item::new);

        @Override
        protected String table() {
            return "items";
        }
    }

    private Connection connection;
    private ModelQuery<ProductLevelPrice> prices;
    private int nextItemId;

    /** Opens a new, empty database connection. */
    abstract Connection openConnection();

    /** Returns the query factory for the connection. */
    abstract QueryFactory factoryFor(Connection connection);

    /** Returns the schema builder for the connection. */
    abstract Schema schemaFor(Connection connection);

    /** Returns how many select queries one aggregate load of 1,000 composite keys runs. */
    abstract int expectedLargeLoadSelects();

    /** Releases the database; the default does nothing. */
    void closeDatabase() throws Exception {
    }

    @BeforeEach
    void open() {
        connection = openConnection();
        Schema schema = schemaFor(connection);
        schema.create("product_level_prices", t -> {
            t.integer("product_id");
            t.integer("level_id");
            t.integer("price");
            t.primary("product_id", "level_id");
        });
        schema.create("items", t -> {
            t.integer("id");
            t.integer("product_id");
            t.integer("level_id");
            t.integer("amount");
        });
        prices = ProductLevelPrice.QUERY.on(factoryFor(connection));
        nextItemId = 1;
        connection.events().enableQueryLog();
    }

    @AfterEach
    void close() throws Exception {
        closeDatabase();
    }

    private void insertPrice(int product, int level) {
        connection.statement("insert into product_level_prices (product_id, level_id, price) values (?, ?, ?)",
                product, level, product * 100 + level);
    }

    private void insertItem(int product, int level, int amount) {
        connection.statement("insert into items (id, product_id, level_id, amount) values (?, ?, ?, ?)",
                nextItemId++, product, level, amount);
    }

    /**
     * Stores parents (1,1), (1,2), (2,1), (2,2), (3,3) and four items: by product, product 1 has
     * three and product 2 has one; by level, level 1 has three and level 2 has one.
     */
    private void seedSmall() {
        insertPrice(1, 1);
        insertPrice(1, 2);
        insertPrice(2, 1);
        insertPrice(2, 2);
        insertPrice(3, 3);
        insertItem(1, 1, 10);
        insertItem(1, 1, 20);
        insertItem(1, 2, 30);
        insertItem(2, 1, 40);
    }

    private static Map<String, Object> row(int product, int level) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("product_id", product);
        row.put("level_id", level);
        row.put("price", product * 100 + level);
        return row;
    }

    private ModelCollection<ProductLevelPrice> parents(int... pairs) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) {
            rows.add(row(pairs[i], pairs[i + 1]));
        }
        return prices.hydrate(rows);
    }

    private int selectCount() {
        int count = 0;
        for (LoggedQuery query : connection.events().getQueryLog()) {
            if (query.sql().startsWith("select")) {
                count++;
            }
        }
        return count;
    }

    private static long longOf(Model model, String attribute) {
        return ((Number) model.getAttribute(attribute)).longValue();
    }

    @Test
    void modelLoadCountSetsItemsCount() {
        seedSmall();
        ProductLevelPrice model = parents(1, 1).get(0);

        model.loadCount("items");

        assertEquals(3, longOf(model, "items_count"));
    }

    @Test
    void collectionLoadCountSetsEveryModel() {
        seedSmall();
        ModelCollection<ProductLevelPrice> all = parents(1, 1, 1, 2, 2, 1, 2, 2);

        all.loadCount("items");

        assertEquals(3, longOf(all.get(0), "items_count"));
        assertEquals(3, longOf(all.get(1), "items_count"));
        assertEquals(1, longOf(all.get(2), "items_count"));
        assertEquals(1, longOf(all.get(3), "items_count"));
    }

    @Test
    void collectionLoadSumLoadMaxLoadAggregateAvgSetValuesOnTheRightModels() {
        seedSmall();
        ModelCollection<ProductLevelPrice> all = parents(1, 1, 2, 2);

        all.loadSum("items", "amount").loadMax("items", "amount").loadAggregate("items", "amount", "avg");

        assertEquals(60, longOf(all.get(0), "items_sum_amount"));
        assertEquals(30, longOf(all.get(0), "items_max_amount"));
        assertEquals(20.0, ((Number) all.get(0).getAttribute("items_avg_amount")).doubleValue(), DELTA);
        assertEquals(40, longOf(all.get(1), "items_sum_amount"));
        assertEquals(40, longOf(all.get(1), "items_max_amount"));
        assertEquals(40.0, ((Number) all.get(1).getAttribute("items_avg_amount")).doubleValue(), DELTA);
    }

    @Test
    void modelWithNoRelatedRowsGetsCountZero() {
        seedSmall();
        ProductLevelPrice model = parents(3, 3).get(0);

        model.loadCount("items").loadSum("items", "amount");

        assertEquals(0, longOf(model, "items_count"));
        assertNull(model.getAttribute("items_sum_amount"));
    }

    @Test
    void twoParentsWithEqualFirstKeyPartGetOwnValues() {
        seedSmall();
        ModelCollection<ProductLevelPrice> all = parents(1, 1, 1, 2);

        all.loadCount("samples").loadSum("samples", "amount");

        assertEquals(3, longOf(all.get(0), "samples_count"));
        assertEquals(70, longOf(all.get(0), "samples_sum_amount"));
        assertEquals(1, longOf(all.get(1), "samples_count"));
        assertEquals(30, longOf(all.get(1), "samples_sum_amount"));
    }

    @Test
    void modelWithNullKeyPartIsSkipped() {
        seedSmall();
        ProductLevelPrice unsaved = prices.newModel();
        ProductLevelPrice saved = parents(2, 1).get(0);
        ModelCollection<ProductLevelPrice> mixed = new ModelCollection<>(Arrays.asList(unsaved, saved), prices);

        mixed.loadCount("items");

        assertNull(unsaved.getAttribute("items_count"));
        assertEquals(1, longOf(saved, "items_count"));
    }

    @Test
    void collectionLargerThanOneChunkRunsSeveralQueriesAndCopiesBack() {
        List<ProductLevelPrice> models = seedLarge();
        ModelCollection<ProductLevelPrice> all = new ModelCollection<>(models, prices);
        connection.events().flushQueryLog();

        all.loadCount("items");

        assertEquals(expectedLargeLoadSelects(), selectCount());
        for (int i : new int[] {0, 449, 450, 899, 900, PRODUCTS * LEVELS - 1}) {
            ProductLevelPrice model = all.get(i);
            int product = ((Number) model.getAttribute("product_id")).intValue();
            assertEquals(product % ITEM_CYCLE, longOf(model, "items_count"), "model " + i);
        }
    }

    private List<ProductLevelPrice> seedLarge() {
        List<ProductLevelPrice> models = new ArrayList<>();
        for (int p = 1; p <= PRODUCTS; p++) {
            for (int l = 1; l <= LEVELS; l++) {
                insertPrice(p, l);
                models.add(parents(p, l).get(0));
            }
            for (int n = 0; n < p % ITEM_CYCLE; n++) {
                insertItem(p, 1, n);
            }
        }
        return models;
    }

    @Test
    void loadedValuesAreNotDirty() {
        seedSmall();
        ModelCollection<ProductLevelPrice> all = parents(1, 1, 2, 1);

        all.loadCount("items").loadSum("items", "amount");

        for (ProductLevelPrice model : all) {
            assertFalse(model.isDirty());
        }
    }
}
