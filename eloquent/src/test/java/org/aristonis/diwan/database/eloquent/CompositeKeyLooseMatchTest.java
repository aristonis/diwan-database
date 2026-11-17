package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Loose key matching on composite keys: collection lookups and fresh() compare part by part. */
class CompositeKeyLooseMatchTest {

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

    private SqliteModelDb database;
    private ModelQuery<Price> prices;

    @BeforeEach
    void open() throws SQLException {
        database = SqliteModelDb.open();
        database.sql("create table prices (product_id integer, level_id integer, price integer,"
                + " primary key (product_id, level_id))");
        database.sql("insert into prices (product_id, level_id, price) values (7, 3, 25)");
        prices = Price.QUERY.on(database.db);
    }

    @AfterEach
    void close() throws SQLException {
        database.close();
    }

    private ModelCollection<Price> loaded() {
        return prices.query().get();
    }

    @Test
    void collectionFindMatchesKeyPartsLoosely() {
        ModelCollection<Price> models = loaded();

        Price found = models.find(CompositeKey.of("7", 3)).get();

        assertEquals(CompositeKey.of(7L, 3L), found.getKey());
    }

    @Test
    void collectionFindWithDifferentSizeKeyReturnsEmpty() {
        ModelCollection<Price> models = loaded();

        assertFalse(models.find(CompositeKey.of(7, 3, 1)).isPresent());
    }

    @Test
    void freshKeepsModelWhoseInMemoryKeyPartIsText() {
        ModelCollection<Price> models = loaded();
        models.get(0).setAttribute("product_id", "7");

        ModelCollection<Price> reloaded = models.fresh();

        assertEquals(1, reloaded.size());
        assertEquals(CompositeKey.of(7L, 3L), reloaded.get(0).getKey());
    }

    @Test
    void strictEqualityStillDistinguishesTextFromNumber() {
        assertNotEquals(CompositeKey.of("7", 3), CompositeKey.of(7L, 3L));
        assertFalse(CompositeKey.of("7", 3).equals(CompositeKey.of(7L, 3L)));
        assertTrue(CompositeKey.of(7L, 3L).equals(CompositeKey.of(7L, 3L)));
    }
}
