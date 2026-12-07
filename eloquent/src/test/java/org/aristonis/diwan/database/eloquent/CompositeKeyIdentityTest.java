package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** is(), isNot() and replicate() on a composite-key model. */
class CompositeKeyIdentityTest {

    /** A price keyed by product and level. */
    static final class ProductLevelPrice extends Model {
        static final ModelQuery<ProductLevelPrice> QUERY =
                ModelQuery.of(ProductLevelPrice.class, ProductLevelPrice::new);

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }

        @Override
        protected List<String> guarded() {
            return Collections.emptyList();
        }
    }

    /** The same key columns on another table. */
    static final class ArchivedPrice extends Model {
        static final ModelQuery<ArchivedPrice> QUERY = ModelQuery.of(ArchivedPrice.class, ArchivedPrice::new);

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }

        @Override
        protected List<String> guarded() {
            return Collections.emptyList();
        }
    }

    /** The same table and key columns on another connection name. */
    static final class OtherConnectionPrice extends Model {
        static final ModelQuery<OtherConnectionPrice> QUERY =
                ModelQuery.of(OtherConnectionPrice.class, OtherConnectionPrice::new);

        @Override
        protected String table() {
            return "product_level_prices";
        }

        @Override
        protected String connectionName() {
            return "other";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }
    }

    /** A single-key model on the same table. */
    static final class SinglePrice extends Model {
        static final ModelQuery<SinglePrice> QUERY = ModelQuery.of(SinglePrice.class, SinglePrice::new);

        @Override
        protected String table() {
            return "product_level_prices";
        }

        @Override
        protected List<String> guarded() {
            return Collections.emptyList();
        }
    }

    private final FakeDb fake = new FakeDb();

    private ProductLevelPrice price(Object product, Object level) {
        ProductLevelPrice model = ProductLevelPrice.QUERY.on(fake.db).newModel();
        if (product != null) {
            model.setAttribute("product_id", product);
        }
        if (level != null) {
            model.setAttribute("level_id", level);
        }
        return model;
    }

    @Test
    void isTrueForEqualKeysOfDifferentWidth() {
        assertTrue(price(1, 2).is(price(1L, 2L)));
    }

    @Test
    void isNotIsFalseForEqualKeys() {
        assertFalse(price(1, 2).isNot(price(1L, 2L)));
        assertTrue(price(1, 2).isNot(price(1, 3)));
    }

    @Test
    void isFalseForDifferentKeyTableOrConnection() {
        ArchivedPrice archived = ArchivedPrice.QUERY.on(fake.db).newModel();
        archived.setAttribute("product_id", 1);
        archived.setAttribute("level_id", 2);
        OtherConnectionPrice other = OtherConnectionPrice.QUERY.on(fake.db).newModel();
        other.setAttribute("product_id", 1);
        other.setAttribute("level_id", 2);

        assertFalse(price(1, 2).is(price(1, 3)));
        assertFalse(price(1, 2).is(archived));
        assertFalse(price(1, 2).is(other));
    }

    @Test
    void isFalseWhenEitherKeyNull() {
        assertFalse(price(1, null).is(price(1, 2)));
        assertFalse(price(1, 2).is(price(null, 2)));
        assertFalse(price(1, null).is(price(1, null)));
        assertFalse(price(1, 2).is(null));
    }

    @Test
    void isFalseCompositeVsSingleKey() {
        SinglePrice single = SinglePrice.QUERY.on(fake.db).newModel();
        single.setAttribute("id", 1);

        assertFalse(price(1, 2).is(single));
        assertFalse(single.is(price(1, 2)));
    }

    @Test
    void replicateDropsKeysAndTimestampsKeepsRest() {
        ProductLevelPrice model = price(1, 2);
        model.setAttribute("price", 25);
        model.setAttribute("created_at", "2026-01-01 00:00:00");
        model.setAttribute("updated_at", "2026-01-02 00:00:00");

        ProductLevelPrice copy = model.replicate();

        assertEquals(new HashSet<>(Collections.singletonList("price")), copy.getAttributes().keySet());
        assertEquals(25, copy.getAttribute("price"));
        assertEquals(CompositeKey.of(1, 2), model.getKey());
    }

    @Test
    void replicateReturnsNonExistingModel() {
        Map<String, Object> stored = FakeDb.row("product_id", 1, "level_id", 2, "price", 25);
        ProductLevelPrice model = ProductLevelPrice.QUERY.on(fake.db).hydrate(Collections.singletonList(stored))
                .get(0);

        ProductLevelPrice copy = model.replicate();

        assertTrue(model.exists());
        assertFalse(copy.exists());
        assertEquals(null, copy.getKey());
    }

    @Test
    void replicatedModelSaveThrowsInsertRefusalUntilKeysSet() {
        ProductLevelPrice copy = price(1, 2).replicate();
        copy.setAttribute("price", 30);

        IllegalStateException refused = assertThrows(IllegalStateException.class, copy::save);

        assertEquals("Cannot insert model [" + ProductLevelPrice.class.getName()
                + "]: no value for key column(s) [product_id, level_id]", refused.getMessage());
        assertTrue(fake.calls.isEmpty());

        copy.setAttribute("product_id", 1);
        copy.setAttribute("level_id", 5);

        assertTrue(copy.save());
        assertEquals(1, fake.calls.size());
        assertEquals("insert", fake.calls.get(0).method());
    }
}
