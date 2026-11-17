package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Composite-key finders, deletes and key clauses on SQLite: the cases that once returned or removed the wrong rows. */
class CompositeKeyRegressionTest {

    private static final int BIG_KEY_COUNT = 1000;
    private static final int FULL_BINDINGS = 900;

    /** A price keyed by product and level, without timestamps. */
    static final class Price extends Model {
        static final ModelQuery<Price> QUERY = ModelQuery.of(Price.class, Price::new);

        @Override
        protected String table() {
            return "prices";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }

        @Override
        protected boolean timestamps() {
            return false;
        }
    }

    /** The same table with a global scope that hides negative prices. */
    static final class ScopedPrice extends Model {
        static final ModelQuery<ScopedPrice> QUERY = ModelQuery.of(ScopedPrice.class, ScopedPrice::new);

        @Override
        protected String table() {
            return "prices";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }

        @Override
        protected boolean timestamps() {
            return false;
        }
    }

    private SqliteModelDb database;
    private ModelQuery<Price> prices;

    @BeforeEach
    void open() throws SQLException {
        database = SqliteModelDb.open();
        database.sql("create table prices (product_id integer, level_id integer, price integer,"
                + " primary key (product_id, level_id))");
        prices = Price.QUERY.on(database.db);
    }

    @AfterEach
    void close() throws SQLException {
        ScopedPrice.QUERY.clearGlobalScopes();
        database.close();
    }

    private void seed(int productId, int levelId, int price) {
        database.sql("insert into prices (product_id, level_id, price) values (" + productId + ", " + levelId
                + ", " + price + ")");
    }

    private long count() {
        return ((Number) database.scalar("select count(*) from prices")).longValue();
    }

    private static List<CompositeKey> manyKeys(int total) {
        List<CompositeKey> keys = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            keys.add(CompositeKey.of(i, i));
        }
        return keys;
    }

    @Test
    void destroyOfMissingKeyDeletesNothing() {
        seed(1, 1, 10);
        seed(1, 2, 20);
        seed(2, 1, 30);

        int deleted = prices.destroy(CompositeKey.of(9, 9));

        assertEquals(0, deleted);
        assertEquals(3L, count());
    }

    @Test
    void whereKeyDeleteRemovesExactlyThatRow() {
        seed(1, 1, 10);
        seed(1, 2, 20);
        seed(2, 1, 30);

        int deleted = prices.query().whereKey(CompositeKey.of(1, 2)).delete();

        assertEquals(1, deleted);
        assertEquals(2L, count());
        assertEquals(0L, ((Number) database.scalar(
                "select count(*) from prices where product_id = 1 and level_id = 2")).longValue());
    }

    @Test
    void whereKeyWithEmptyListMatchesNothingAndWhereKeyNotMatchesAll() {
        seed(1, 1, 10);
        seed(1, 2, 20);
        seed(2, 1, 30);

        ModelCollection<Price> matched = prices.query().whereKey(Collections.emptyList()).get();
        ModelCollection<Price> excluded = prices.query().whereKeyNot(Collections.emptyList()).get();

        assertEquals(0, matched.size());
        assertEquals(3, excluded.size());
    }

    @Test
    void findReturnsTheMatchingRowNotTheFirstOne() {
        seed(1, 1, 10);
        seed(1, 2, 20);
        seed(2, 1, 30);
        seed(3, 3, 40);

        Price found = prices.find(CompositeKey.of(3, 3)).get();

        assertEquals(CompositeKey.of(3L, 3L), found.getKey());
        assertEquals(Long.valueOf(40L), found.getLong("price"));
    }

    @Test
    void findOnModelWithGlobalScopeReturnsMatchingVisibleRow() {
        ScopedPrice.QUERY.addGlobalScope("positive", base -> base.where("price", ">=", 0));
        seed(1, 1, 10);
        seed(2, 2, -5);
        seed(3, 3, 40);
        ModelQuery<ScopedPrice> scoped = ScopedPrice.QUERY.on(database.db);

        ScopedPrice found = scoped.find(CompositeKey.of(3, 3)).get();

        assertEquals(CompositeKey.of(3L, 3L), found.getKey());
        assertFalse(scoped.find(CompositeKey.of(2, 2)).isPresent());
    }

    @Test
    void destroyOnModelWithGlobalScopeDeletesOnlyVisibleMatch() {
        ScopedPrice.QUERY.addGlobalScope("positive", base -> base.where("price", ">=", 0));
        seed(1, 1, 10);
        seed(2, 2, -5);
        seed(3, 3, 40);
        ModelQuery<ScopedPrice> scoped = ScopedPrice.QUERY.on(database.db);

        int hidden = scoped.destroy(CompositeKey.of(2, 2));
        int visible = scoped.destroy(CompositeKey.of(3, 3));

        assertEquals(0, hidden);
        assertEquals(1, visible);
        assertEquals(2L, count());
    }

    @Test
    void limitWithKeysNeedingSeveralQueriesThrows() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> prices.query().limit(10).findMany(manyKeys(BIG_KEY_COUNT)));

        assertEquals("A limit or offset cannot span 3 queries; the keys need more than one query",
                refused.getMessage());
    }

    @Test
    void limitWithKeysFittingOneQueryRunsNormally() {
        seed(1, 1, 10);
        seed(2, 2, 20);
        seed(3, 3, 30);

        ModelCollection<Price> found = prices.query().limit(10).findMany(
                Arrays.asList(CompositeKey.of(1, 1), CompositeKey.of(2, 2), CompositeKey.of(3, 3)));

        assertEquals(3, found.size());
    }

    @Test
    void findManyOnQueryThatLeavesNoRoomForAKeyThrows() {
        List<Object> filler = new ArrayList<>();
        for (int i = 0; i < FULL_BINDINGS; i++) {
            filler.add(i);
        }
        EloquentBuilder<Price> full = prices.query().whereIn("price", filler);

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> full.findMany(Collections.singletonList(CompositeKey.of(1, 1))));

        assertEquals("The query already holds 900 bindings of the limit of 900 per query;"
                + " no room for a key of 2 columns", refused.getMessage());
        assertEquals(0L, count());
    }
}
