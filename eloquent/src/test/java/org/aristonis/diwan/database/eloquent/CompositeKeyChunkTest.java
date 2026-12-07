package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.ArrayList;
import java.util.Set;
import org.aristonis.diwan.database.query.QueryFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Finding many composite keys over a real in-memory SQLite database, split over several queries. */
class CompositeKeyChunkTest {

    private static final int ROWS = 1000;

    /** A model whose key is the product and level columns. */
    static final class ProductLevelPrice extends Model {
        static final ModelQuery<ProductLevelPrice> QUERY =
                ModelQuery.of(ProductLevelPrice.class, ProductLevelPrice::new);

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
    private QueryFactory db;

    @BeforeEach
    void open() throws SQLException {
        database = SqliteModelDb.open();
        db = database.db;
        database.sql("create table product_level_prices (product_id integer not null, level_id integer not null,"
                + " price integer, primary key (product_id, level_id))");
    }

    @AfterEach
    void close() throws SQLException {
        database.close();
    }

    @Test
    void thousandKeysRoundTripReturnsEveryRowOnce() {
        List<CompositeKey> keys = new ArrayList<>();
        for (int i = 1; i <= ROWS; i++) {
            database.connection.insert("insert into product_level_prices (product_id, level_id, price)"
                    + " values (?, ?, ?)", Arrays.<Object>asList(i, 1, i * 10));
            keys.add(CompositeKey.of(i, 1));
        }

        ModelCollection<ProductLevelPrice> found = ProductLevelPrice.QUERY.on(db).findMany(keys);

        Set<Object> distinct = new HashSet<>();
        for (ProductLevelPrice model : found) {
            distinct.add(model.getKey());
        }
        assertEquals(ROWS, found.size());
        assertEquals(ROWS, distinct.size());
        assertEquals(new HashSet<Object>(keys), distinct);
    }
}
