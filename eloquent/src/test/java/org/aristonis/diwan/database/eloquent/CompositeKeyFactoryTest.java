package org.aristonis.diwan.database.eloquent;

import static org.aristonis.diwan.database.eloquent.FakeDb.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.eloquent.factory.Factory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A factory makes and creates composite-key models: one insert naming every key column, no key lookup. */
class CompositeKeyFactoryTest {

    private static final String SECRET = "a-value-that-must-not-leak";

    /** A price keyed by product and level. */
    static final class ProductLevelPrice extends Model {
        static final ModelQuery<ProductLevelPrice> QUERY = ModelQuery.of(ProductLevelPrice.class,
                ProductLevelPrice::new);

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }
    }

    private FakeDb fake;

    @BeforeEach
    void open() {
        fake = new FakeDb();
    }

    private Factory<ProductLevelPrice> prices() {
        return Factory.of(ProductLevelPrice.QUERY.on(fake.db),
                () -> row("product_id", 7, "level_id", 3, "price", 10));
    }

    private List<FakeDb.Call> inserts() {
        List<FakeDb.Call> found = new ArrayList<>();
        for (FakeDb.Call call : fake.calls) {
            if (call.method().equals("insert")) {
                found.add(call);
            }
        }
        return found;
    }

    @Test
    void makeReturnsUnsavedModelWithAttributesAndRunsNoQuery() {
        ProductLevelPrice made = prices().make();

        assertFalse(made.exists());
        assertEquals(7, ((Number) made.getAttribute("product_id")).intValue());
        assertEquals(3, ((Number) made.getAttribute("level_id")).intValue());
        assertEquals(10, ((Number) made.getAttribute("price")).intValue());
        assertTrue(fake.calls.isEmpty());
    }

    @Test
    void makeThreeReturnsThree() {
        List<ProductLevelPrice> made = prices().makeMany(3);

        assertEquals(3, made.size());
        assertTrue(fake.calls.isEmpty());
    }

    @Test
    void createRunsOneInsertNamingBothKeyColumns() {
        prices().create();

        List<FakeDb.Call> inserts = inserts();
        assertEquals(1, inserts.size());
        String sql = inserts.get(0).sql();
        assertTrue(sql.contains("\"product_id\""), sql);
        assertTrue(sql.contains("\"level_id\""), sql);
        assertFalse(sql.toLowerCase().contains("returning"), sql);
    }

    @Test
    void createReturnsStoredModelWithCompositeKey() {
        ProductLevelPrice created = prices().create();

        assertTrue(created.exists());
        assertEquals(CompositeKey.of(7, 3), created.getKey());
    }

    @Test
    void createThreeInsertsThree() {
        List<ProductLevelPrice> created = prices().createMany(3);

        assertEquals(3, created.size());
        assertEquals(3, inserts().size());
    }

    @Test
    void createWithoutLevelIdThrowsNamingModelAndColumn() {
        Factory<ProductLevelPrice> partial = Factory.of(ProductLevelPrice.QUERY.on(fake.db),
                () -> row("product_id", 7, "price", SECRET));

        IllegalStateException thrown = assertThrows(IllegalStateException.class, partial::create);

        assertTrue(thrown.getMessage().contains(ProductLevelPrice.class.getName()), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("level_id"), thrown.getMessage());
        assertFalse(thrown.getMessage().contains(SECRET), thrown.getMessage());
        assertTrue(inserts().isEmpty());
    }

    @Test
    void rawReturnsTheRowAndRunsNoQuery() {
        Map<String, Object> raw = prices().raw();

        assertEquals(row("product_id", 7, "level_id", 3, "price", 10), raw);
        assertTrue(fake.calls.isEmpty());
    }

    @Test
    void afterMakingHookRunsOnCompositeModel() {
        List<Object> seen = new ArrayList<>();

        prices().afterMaking(m -> seen.add(m.getAttribute("level_id"))).make();

        assertEquals(1, seen.size());
        assertEquals(3, ((Number) seen.get(0)).intValue());
    }
}
