package org.aristonis.diwan.database.testing;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.eloquent.Model;
import org.aristonis.diwan.database.eloquent.ModelQuery;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.sqlite.SQLiteQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** The model assertions on a model keyed by two columns, standalone on a SQLite file. */
class CompositeKeyAssertionsTest {

    private static final AtomicInteger DATABASES = new AtomicInteger();

    static final String CREATE_TABLE = "create table product_level_prices (a integer not null, b integer not null,"
            + " price integer, deleted_at text, primary key (a, b))";

    /** A soft-deleting model keyed by the columns {@code a} and {@code b}. */
    static final class ProductLevelPrice extends Model {
        static final ModelQuery<ProductLevelPrice> QUERY = ModelQuery.of(ProductLevelPrice.class,
                ProductLevelPrice::new);

        @Override
        protected String table() {
            return "product_level_prices";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", "b");
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected boolean softDeletes() {
            return true;
        }

        @Override
        protected List<String> guarded() {
            return Collections.emptyList();
        }
    }

    /** The same table, with the first key column hidden. */
    static final class HiddenKeyPrice extends Model {
        static final ModelQuery<HiddenKeyPrice> QUERY = ModelQuery.of(HiddenKeyPrice.class, HiddenKeyPrice::new);

        @Override
        protected String table() {
            return "product_level_prices";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", "b");
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected List<String> hidden() {
            return Collections.singletonList("a");
        }

        @Override
        protected List<String> guarded() {
            return Collections.emptyList();
        }
    }

    private QueryFactory db;
    private DatabaseAssertions assertions;

    @BeforeEach
    void createTable() {
        Connection connection = Fixtures.sqlite("sqlite-composite-assert-" + DATABASES.incrementAndGet());
        connection.statement(CREATE_TABLE);
        db = SQLiteQuery.of(connection);
        assertions = DatabaseAssertions.of(db);
    }

    static void insertRow(QueryFactory db, int a, int b, String deletedAt) {
        Map<String, Object> row = new HashMap<>();
        row.put("a", a);
        row.put("b", b);
        row.put("price", 10);
        row.put("deleted_at", deletedAt);
        db.table("product_level_prices").insert(row);
    }

    static String failure(Executable executable) {
        return assertThrows(AssertionError.class, executable).getMessage();
    }

    private ProductLevelPrice price(int a, int b) {
        return ProductLevelPrice.QUERY.on(db).make(Map.of("a", a, "b", b));
    }

    @Test
    void existsPassesForStoredCompositeModel() {
        insertRow(db, 1, 2, null);

        assertDoesNotThrow(() -> assertions.assertModelExists(price(1, 2)));
    }

    @Test
    void existsFailsListingBothKeyValuesAndSimilarRows() {
        insertRow(db, 1, 1, null);

        String message = failure(() -> assertions.assertModelExists(price(1, 2)));

        assertTrue(message.contains("No row in [product_level_prices] has a = 1, b = 2"), message);
        assertTrue(message.contains("Similar rows (first 1 of 1)"), message);
    }

    @Test
    void missingPassesForAbsentRow() {
        insertRow(db, 1, 1, null);

        assertDoesNotThrow(() -> assertions.assertModelMissing(price(1, 2)));
    }

    @Test
    void missingFailsForStoredRow() {
        insertRow(db, 1, 2, null);

        String message = failure(() -> assertions.assertModelMissing(price(1, 2)));

        assertTrue(message.contains("with a = 1, b = 2, expected none."), message);
    }

    @Test
    void softDeletedPassesForSoftDeletedCompositeRow() {
        insertRow(db, 1, 2, "2026-01-01 00:00:00");

        assertDoesNotThrow(() -> assertions.assertSoftDeleted(price(1, 2)));
        assertTrue(failure(() -> assertions.assertNotSoftDeleted(price(1, 2))).contains("is soft deleted"));
    }

    @Test
    void softDeletedFailsForLiveRow() {
        insertRow(db, 1, 2, null);

        String message = failure(() -> assertions.assertSoftDeleted(price(1, 2)));

        assertTrue(message.contains("with a = 1, b = 2 is not soft deleted"), message);
        assertDoesNotThrow(() -> assertions.assertNotSoftDeleted(price(1, 2)));
    }

    @Test
    void hiddenKeyColumnPrintsHiddenMarkerNotValue() {
        insertRow(db, 7, 1, null);
        HiddenKeyPrice ghost = HiddenKeyPrice.QUERY.on(db).make(Map.of("a", 777, "b", 3));

        String message = failure(() -> assertions.assertModelExists(ghost));

        assertTrue(message.contains("a = [hidden], b = 3"), message);
        assertFalse(message.contains("777"), message);
        assertTrue(message.contains("Similar rows are not listed because a key column is hidden."), message);
    }

    @Test
    void unsetKeyColumnFailsAsNoValueForItsKey() {
        ProductLevelPrice partial = ProductLevelPrice.QUERY.on(db).make(Map.of("a", 1));

        String message = failure(() -> assertions.assertModelExists(partial));

        assertTrue(message.contains("has no value for its key [a, b]"), message);
    }
}
