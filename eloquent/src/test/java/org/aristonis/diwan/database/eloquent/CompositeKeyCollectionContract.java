package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.LoggedQuery;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Collection behaviour of a composite-key model against a real database; one subclass per database
 * supplies the connection, the query factory and the schema builder.
 */
abstract class CompositeKeyCollectionContract {

    private static final int PRODUCTS = 100;
    private static final int LEVELS = 10;

    /** A model keyed by product and level. */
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
        protected List<String> guarded() {
            return Collections.emptyList();
        }
    }

    private Connection connection;
    private ModelQuery<ProductLevelPrice> prices;

    /** Opens a new, empty database connection. */
    abstract Connection openConnection();

    /** Returns the query factory for the connection. */
    abstract QueryFactory factoryFor(Connection connection);

    /** Returns the schema builder for the connection. */
    abstract Schema schemaFor(Connection connection);

    /** Returns how many select queries the 1,000 model fresh runs. */
    abstract int expectedFreshSelects();

    /** Releases the database; the default does nothing. */
    void closeDatabase() throws Exception {
    }

    @BeforeEach
    void open() {
        connection = openConnection();
        schemaFor(connection).create("product_level_prices", t -> {
            t.integer("product_id");
            t.integer("level_id");
            t.integer("price");
            t.timestamps();
            t.primary("product_id", "level_id");
        });
        prices = ProductLevelPrice.QUERY.on(factoryFor(connection));
        connection.events().enableQueryLog();
    }

    @AfterEach
    void close() throws Exception {
        closeDatabase();
    }

    private void seed(int products, int levels) {
        for (int p = 1; p <= products; p++) {
            for (int l = 1; l <= levels; l++) {
                connection.statement("insert into product_level_prices (product_id, level_id, price) values (?, ?, ?)",
                        p, l, p * 100 + l);
            }
        }
    }

    private static Map<String, Object> row(int product, int level, int price) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("product_id", product);
        row.put("level_id", level);
        row.put("price", price);
        return row;
    }

    private List<Map<String, Object>> rowsOf(int... pairs) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) {
            rows.add(row(pairs[i], pairs[i + 1], pairs[i] * 100 + pairs[i + 1]));
        }
        return rows;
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

    @Test
    void collectionFindReturnsModelByCompositeKey() {
        seed(2, 2);
        ModelCollection<ProductLevelPrice> all = prices.hydrate(rowsOf(1, 1, 1, 2, 2, 1, 2, 2));

        ProductLevelPrice found = all.find(CompositeKey.of(2, 1)).get();

        assertEquals(2, ((Number) found.getAttribute("product_id")).intValue());
        assertEquals(1, ((Number) found.getAttribute("level_id")).intValue());
        assertFalse(all.find(CompositeKey.of(9, 9)).isPresent());
    }

    @Test
    void modelKeysReturnsCompositeKeysInOrder() {
        ModelCollection<ProductLevelPrice> all = prices.hydrate(rowsOf(2, 2, 1, 1, 2, 1));

        List<Object> keys = all.modelKeys();

        assertEquals(Arrays.<Object>asList(CompositeKey.of(2, 2), CompositeKey.of(1, 1), CompositeKey.of(2, 1)),
                keys);
    }

    @Test
    void freshOf1000ModelsRunsChunkedQueriesAndKeepsCollectionOrder() {
        seed(PRODUCTS, LEVELS);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int p = PRODUCTS; p >= 1; p--) {
            for (int l = 1; l <= LEVELS; l++) {
                rows.add(row(p, l, 0));
            }
        }
        ModelCollection<ProductLevelPrice> stale = prices.hydrate(rows);
        connection.events().flushQueryLog();

        ModelCollection<ProductLevelPrice> fresh = stale.fresh();

        assertEquals(PRODUCTS * LEVELS, fresh.size());
        assertEquals(stale.modelKeys(), fresh.modelKeys());
        assertEquals(expectedFreshSelects(), selectCount());
        assertEquals(PRODUCTS * 100 + 1, ((Number) fresh.get(0).getAttribute("price")).intValue());
    }

    @Test
    void freshReturnsCopiesNotSameInstances() {
        seed(2, 2);
        ModelCollection<ProductLevelPrice> stale = prices.hydrate(rowsOf(1, 1, 2, 2));

        ModelCollection<ProductLevelPrice> fresh = stale.fresh();

        assertEquals(2, fresh.size());
        for (int i = 0; i < fresh.size(); i++) {
            assertNotSame(stale.get(i), fresh.get(i));
        }
        assertEquals(stale.modelKeys(), fresh.modelKeys());
    }

    @Test
    void freshSkipsUnsavedModels() {
        seed(2, 2);
        ProductLevelPrice unsaved = prices.newModel();
        ProductLevelPrice saved = prices.hydrate(rowsOf(2, 1)).get(0);
        ModelCollection<ProductLevelPrice> mixed = new ModelCollection<>(Arrays.asList(unsaved, saved), prices);
        connection.events().flushQueryLog();

        ModelCollection<ProductLevelPrice> fresh = mixed.fresh();

        assertEquals(1, fresh.size());
        assertEquals(CompositeKey.of(2, 1), fresh.get(0).getKey());
        assertTrue(fresh.get(0).exists());
        for (LoggedQuery query : connection.events().getQueryLog()) {
            assertFalse(query.bindings().contains(null));
        }
    }
}
