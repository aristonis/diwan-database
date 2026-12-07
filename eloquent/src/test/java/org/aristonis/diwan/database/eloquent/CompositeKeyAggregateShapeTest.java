package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.eloquent.exception.InvalidRelationException;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.sqlite.SQLiteQuery;
import org.junit.jupiter.api.Test;

/** The SQL of relation aggregates on a composite-key parent, and the refusal of default-key relations. */
class CompositeKeyAggregateShapeTest {

    private static final String TABLE = "\"product_level_prices\"";
    private static final String PAIR = "(" + TABLE + ".\"product_id\" = ? and " + TABLE + ".\"level_id\" = ?)";
    private static final int SQLITE_LIMIT = 900;
    private static final int KEY_COUNT = 1_000;

    /** A model keyed by product and level, with one explicit-column relation. */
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
            return RelationMap.of(ProductLevelPrice.class).add("items", ProductLevelPrice::items);
        }

        public HasMany<Item> items() {
            return hasMany(Item.class, "product_id", "product_id");
        }
    }

    /** The same key with a relation on the default key, which a composite model cannot build. */
    static final class DefaultKeyPrice extends Model {
        static final ModelQuery<DefaultKeyPrice> QUERY = ModelQuery.of(DefaultKeyPrice.class, DefaultKeyPrice::new);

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
            return RelationMap.of(DefaultKeyPrice.class).add("defaults", DefaultKeyPrice::defaults);
        }

        public HasMany<Item> defaults() {
            return hasMany(Item.class);
        }
    }

    /** A single-key related model. */
    static final class Item extends Model {
        static final ModelQuery<Item> QUERY = ModelQuery.of(Item.class, Item::new);
    }

    private final FakeDb fake = new FakeDb();
    private final QueryFactory db = SQLiteQuery.of(fake.connection);

    private ModelCollection<ProductLevelPrice> parents(int count) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            rows.add(FakeDb.row("product_id", i, "level_id", 1));
        }
        return ProductLevelPrice.QUERY.on(db).hydrate(rows);
    }

    @Test
    void selectsEveryKeyColumnAndFiltersWithOrGroupAndNoWhereIn() {
        ModelCollection<ProductLevelPrice> all = parents(2);

        all.loadCount("items");

        assertEquals(1, fake.calls.size(), fake.calls.toString());
        String sql = fake.last().sql();
        assertTrue(sql.startsWith("select \"product_id\", \"level_id\", (select count(*) from \"items\""), sql);
        assertTrue(sql.contains(" as \"items_count\" from " + TABLE), sql);
        assertTrue(sql.endsWith(" where (" + PAIR + " or " + PAIR + ")"), sql);
        assertFalse(sql.contains(" in ("), sql);
        assertEquals(Arrays.<Object>asList(1, 1, 2, 1), fake.last().bindings());
    }

    @Test
    void defaultKeyRelationOnCompositeParentIsRefusedWithZeroQueries() {
        ModelCollection<DefaultKeyPrice> all = DefaultKeyPrice.QUERY.on(db).hydrate(Arrays.asList(
                FakeDb.row("product_id", 1, "level_id", 1), FakeDb.row("product_id", 2, "level_id", 1)));

        InvalidRelationException thrown = assertThrows(InvalidRelationException.class,
                () -> all.loadCount("defaults"));

        assertTrue(thrown.getMessage().contains("[defaults]"), thrown.getMessage());
        Throwable refusal = thrown;
        while (refusal instanceof InvalidRelationException) {
            refusal = refusal.getCause();
        }
        assertEquals("Model [" + DefaultKeyPrice.class.getName() + "] has a composite key; use getKeyNames()",
                refusal.getMessage());
        assertTrue(fake.calls.isEmpty(), fake.calls.toString());
    }

    @Test
    void keysOverTheChunkLimitSplitIntoSeveralStatements() {
        ModelCollection<ProductLevelPrice> all = parents(KEY_COUNT);

        all.loadCount("items");

        int bound = 0;
        for (FakeDb.Call call : fake.calls) {
            assertTrue(call.bindings().size() <= SQLITE_LIMIT, "bindings " + call.bindings().size());
            bound += call.bindings().size();
        }
        assertTrue(fake.calls.size() > 1, fake.calls.toString());
        assertEquals(KEY_COUNT * 2, bound);
    }
}
