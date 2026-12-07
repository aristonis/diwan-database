package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.LoggedQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Insert of a composite-key model: no generated key, a refusal before any SQL when a part is missing. */
class CompositeKeyInsertTest {

    /** A price keyed by product and level; getKeyName() must never be reached. */
    static final class ProductLevelPrice extends Model {
        static final ModelQuery<ProductLevelPrice> QUERY =
                ModelQuery.of(ProductLevelPrice.class, ProductLevelPrice::new);
        static final AtomicInteger CREATING = new AtomicInteger();

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }

        @Override
        public String getKeyName() {
            throw new AssertionError("getKeyName() must not be called on a composite-key model");
        }

        @Override
        protected boolean creating() {
            CREATING.incrementAndGet();
            return true;
        }

        @Override
        protected List<String> guarded() {
            return java.util.Collections.emptyList();
        }
    }

    /** A price whose creating hook fills the level column. */
    static final class FillingPrice extends Model {
        static final ModelQuery<FillingPrice> QUERY = ModelQuery.of(FillingPrice.class, FillingPrice::new);

        @Override
        protected String table() {
            return "product_level_prices";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }

        @Override
        protected boolean creating() {
            setAttribute("level_id", 3);
            return true;
        }
    }

    /** A price whose creating hook clears the level column. */
    static final class ClearingPrice extends Model {
        static final ModelQuery<ClearingPrice> QUERY = ModelQuery.of(ClearingPrice.class, ClearingPrice::new);

        @Override
        protected String table() {
            return "product_level_prices";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }

        @Override
        protected boolean creating() {
            setAttribute("level_id", null);
            return true;
        }
    }

    private SqliteModelDb database;

    @BeforeEach
    void open() throws SQLException {
        database = SqliteModelDb.open();
        database.sql("create table product_level_prices (product_id integer, level_id integer, price integer,"
                + " created_at text, updated_at text)");
        ProductLevelPrice.CREATING.set(0);
        database.connection.events().enableQueryLog();
        database.connection.events().flushQueryLog();
    }

    @AfterEach
    void close() throws SQLException {
        database.close();
    }

    private ProductLevelPrice price() {
        return ProductLevelPrice.QUERY.on(database.db).newModel();
    }

    private static Map<String, Object> row(Object... pairs) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            row.put((String) pairs[i], pairs[i + 1]);
        }
        return row;
    }

    @Test
    void getKeyReturnsCompositeKeyWhenBothSet() {
        ProductLevelPrice model = price();
        model.setAttribute("product_id", 7);
        model.setAttribute("level_id", 3);

        assertEquals(CompositeKey.of(7, 3), model.getKey());
    }

    @Test
    void getKeyIsNullWhenEitherUnset() {
        ProductLevelPrice model = price();
        model.setAttribute("product_id", 7);

        assertNull(model.getKey());
        assertNull(price().getKey());
    }

    @Test
    void saveRunsOneInsertWithAllAttributes() {
        ProductLevelPrice model = price();
        model.setAttribute("product_id", 7);
        model.setAttribute("level_id", 3);
        model.setAttribute("price", 25);

        boolean saved = model.save();

        List<LoggedQuery> log = database.connection.events().getQueryLog();
        assertTrue(saved);
        assertTrue(model.exists());
        assertEquals(1, log.size());
        assertEquals("insert into \"product_level_prices\" (\"product_id\", \"level_id\", \"price\", \"updated_at\","
                + " \"created_at\") values (?, ?, ?, ?, ?)", log.get(0).sql());
        assertFalse(log.get(0).sql().contains("returning"));
        assertEquals(1L, ((Number) database.scalar("select count(*) from product_level_prices")).longValue());
        assertEquals(CompositeKey.of(7, 3), model.getKey());
    }

    @Test
    void saveWithNullKeyColumnThrowsBeforeSqlAfterCreatingHookRuns() {
        ProductLevelPrice model = price();
        model.setAttribute("product_id", 7);
        model.setAttribute("price", 25);

        IllegalStateException refused = assertThrows(IllegalStateException.class, model::save);

        assertEquals("Cannot insert model [" + ProductLevelPrice.class.getName()
                + "]: no value for key column(s) [level_id]", refused.getMessage());
        assertTrue(database.connection.events().getQueryLog().isEmpty());
        assertEquals(1, ProductLevelPrice.CREATING.get());
        assertFalse(model.exists());
    }

    @Test
    void creatingHookThatSetsMissingKeyColumnLetsInsertSucceed() {
        FillingPrice model = FillingPrice.QUERY.on(database.db).newModel();
        model.setAttribute("product_id", 7);
        model.setAttribute("price", 25);

        boolean saved = model.save();

        assertTrue(saved);
        assertTrue(model.exists());
        assertEquals(1L, ((Number) database.scalar("select count(*) from product_level_prices"
                + " where product_id = 7 and level_id = 3 and price = 25")).longValue());
    }

    @Test
    void creatingHookThatClearsKeyColumnThrowsBeforeSql() {
        ClearingPrice model = ClearingPrice.QUERY.on(database.db).newModel();
        model.setAttribute("product_id", 7);
        model.setAttribute("level_id", 3);

        IllegalStateException refused = assertThrows(IllegalStateException.class, model::save);

        assertEquals("Cannot insert model [" + ClearingPrice.class.getName()
                + "]: no value for key column(s) [level_id]", refused.getMessage());
        assertTrue(database.connection.events().getQueryLog().isEmpty());
        assertFalse(model.exists());
    }

    @Test
    void fillAndInsertGetIdReturnsCompositeKey() {
        Object key = ProductLevelPrice.QUERY.on(database.db).query()
                .fillAndInsertGetId(row("product_id", 7, "level_id", 3, "price", 25));

        assertEquals(CompositeKey.of(7, 3), key);
        assertEquals(1L, ((Number) database.scalar("select count(*) from product_level_prices")).longValue());
    }

    @Test
    void fillAndInsertGetIdReturnsNullWhenPartMissing() {
        Object key = ProductLevelPrice.QUERY.on(database.db).query()
                .fillAndInsertGetId(row("product_id", 7, "price", 25));

        assertNull(key);
        assertEquals(1L, ((Number) database.scalar("select count(*) from product_level_prices")).longValue());
    }
}
