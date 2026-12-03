package org.aristonis.diwan.database.eloquent;

import static org.aristonis.diwan.database.eloquent.FakeDb.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.eloquent.factory.Factory;
import org.aristonis.diwan.database.eloquent.relations.BelongsTo;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What a factory does on a composite-key model, whatever the database. Each test runs on a fresh,
 * empty table; a subclass supplies the database.
 */
abstract class CompositeKeyFactoryContract {

    /** A composite-key model with timestamps. */
    static final class ProductLevelPrice extends Model {
        static final ModelQuery<ProductLevelPrice> QUERY = ModelQuery.of(ProductLevelPrice.class,
                ProductLevelPrice::new);

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(ProductLevelPrice.class).add("levelNotes", ProductLevelPrice::levelNotes);
        }

        /** The notes of the same product and level, matched on both key parts. */
        public HasMany<LevelNote> levelNotes() {
            return hasMany(LevelNote.class, Arrays.asList("product_id", "level_id"),
                    Arrays.asList("product_id", "level_id"));
        }
    }

    /** A note on a composite-key price, with a single auto-increment key. */
    static final class LevelNote extends Model {
        static final ModelQuery<LevelNote> QUERY = ModelQuery.of(LevelNote.class, LevelNote::new);

        @Override
        protected String table() {
            return "level_notes";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(LevelNote.class).add("price", LevelNote::price);
        }

        /** The price the note belongs to, matched on both key parts. */
        public BelongsTo<ProductLevelPrice> price() {
            return belongsTo(ProductLevelPrice.class, Arrays.asList("product_id", "level_id"),
                    Arrays.asList("product_id", "level_id"));
        }
    }

    private QueryFactory db;
    private Connection connection;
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
        connection = db.connection();
        schema(connection).create("product_level_prices", t -> {
            t.integer("product_id");
            t.integer("level_id");
            t.integer("price");
            t.timestamps();
            t.primary("product_id", "level_id");
        });
        schema(connection).create("level_notes", t -> {
            t.id();
            t.integer("product_id");
            t.integer("level_id");
            t.string("note");
        });
        prices = ProductLevelPrice.QUERY.on(db);
    }

    @AfterEach
    void tearDown() throws Exception {
        close();
    }

    private Factory<ProductLevelPrice> factory(Object... pairs) {
        return Factory.of(prices, () -> row(pairs));
    }

    private long count() {
        return ((Number) connection.select("select count(*) as c from product_level_prices").get(0).get("c"))
                .longValue();
    }

    private long storedPrice(int productId, int levelId) {
        List<Map<String, Object>> rows = connection.select(
                "select price from product_level_prices where product_id = ? and level_id = ?", productId, levelId);
        assertEquals(1, rows.size());
        return ((Number) rows.get(0).get("price")).longValue();
    }

    @Test
    void createThenFindByCompositeKeyReadsTheRowBack() {
        ProductLevelPrice created = factory("product_id", 7, "level_id", 3, "price", 10).create();

        Optional<ProductLevelPrice> found = prices.find(CompositeKey.of(7, 3));

        assertTrue(created.exists());
        assertTrue(found.isPresent());
        assertEquals(CompositeKey.of(7, 3), found.get().getKey());
        assertEquals(10L, ((Number) found.get().getAttribute("price")).longValue());
    }

    @Test
    void createManyStoresEveryRow() {
        Factory<ProductLevelPrice> base = factory("price", 5).sequence(
                row("product_id", 1, "level_id", 1),
                row("product_id", 1, "level_id", 2),
                row("product_id", 2, "level_id", 1));

        List<ProductLevelPrice> created = base.createMany(3);

        assertEquals(3, created.size());
        assertEquals(3L, count());
        assertEquals(5L, storedPrice(1, 1));
        assertEquals(5L, storedPrice(1, 2));
        assertEquals(5L, storedPrice(2, 1));
    }

    @Test
    void createWithExplicitStateOverridesAttribute() {
        Factory<ProductLevelPrice> base = factory("product_id", 7, "level_id", 3, "price", 10);

        base.state(row("price", 99)).create();

        assertEquals(1L, count());
        assertEquals(99L, storedPrice(7, 3));
        assertTrue(prices.find(CompositeKey.of(7, 3)).isPresent());
    }

    private Factory<LevelNote> notes() {
        return Factory.of(LevelNote.QUERY.on(db), () -> row("note", "n"));
    }

    private List<Map<String, Object>> noteKeys() {
        return connection.select("select product_id, level_id from level_notes order by id");
    }

    @Test
    void forParentAcrossListKeyBelongsToFillsEveryColumn() {
        ProductLevelPrice parent = factory("product_id", 7, "level_id", 3, "price", 10).create();

        notes().forParent(parent, "price").create();

        List<Map<String, Object>> rows = noteKeys();
        assertEquals(1, rows.size());
        assertEquals(7L, ((Number) rows.get(0).get("product_id")).longValue());
        assertEquals(3L, ((Number) rows.get(0).get("level_id")).longValue());
    }

    @Test
    void forParentWithParentFactoryAcrossListKeyBelongsToFillsEveryColumn() {
        Factory<ProductLevelPrice> parent = factory("product_id", 7, "level_id", 3, "price", 10);

        notes().forParent(parent, "price").create();

        List<Map<String, Object>> rows = noteKeys();
        assertEquals(1, rows.size());
        assertEquals(7L, ((Number) rows.get(0).get("product_id")).longValue());
        assertEquals(3L, ((Number) rows.get(0).get("level_id")).longValue());
    }

    @Test
    void hasAcrossListKeyHasManyFillsEveryColumn() {
        factory("product_id", 7, "level_id", 3, "price", 10).has(notes().count(2), "levelNotes").create();

        List<Map<String, Object>> rows = noteKeys();
        assertEquals(2, rows.size());
        for (Map<String, Object> row : rows) {
            assertEquals(7L, ((Number) row.get("product_id")).longValue());
            assertEquals(3L, ((Number) row.get("level_id")).longValue());
        }
    }
}
