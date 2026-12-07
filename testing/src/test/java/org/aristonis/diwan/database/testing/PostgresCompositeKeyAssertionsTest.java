package org.aristonis.diwan.database.testing;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.pgsql.PostgresQuery;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.testing.CompositeKeyAssertionsTest.ProductLevelPrice;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The composite-key model assertions against a throwaway PostgreSQL; skipped when the server is missing. */
class PostgresCompositeKeyAssertionsTest {

    private QueryFactory db;
    private DatabaseAssertions assertions;

    @BeforeEach
    void createTable() {
        Connection connection = Fixtures.postgres("pgsql-composite-assert");
        connection.statement(CompositeKeyAssertionsTest.CREATE_TABLE);
        db = PostgresQuery.of(connection);
        assertions = DatabaseAssertions.of(db);
    }

    private ProductLevelPrice price(int a, int b) {
        return ProductLevelPrice.QUERY.on(db).make(Map.of("a", a, "b", b));
    }

    @Test
    void existsPassesForStoredCompositeModelAndFailsForOtherKey() {
        CompositeKeyAssertionsTest.insertRow(db, 1, 2, null);

        assertDoesNotThrow(() -> assertions.assertModelExists(price(1, 2)));
        String message = CompositeKeyAssertionsTest.failure(() -> assertions.assertModelExists(price(1, 3)));
        assertTrue(message.contains("has a = 1, b = 3"), message);
    }

    @Test
    void missingPassesForAbsentRowAndFailsForStoredRow() {
        CompositeKeyAssertionsTest.insertRow(db, 1, 2, null);

        assertDoesNotThrow(() -> assertions.assertModelMissing(price(1, 3)));
        String message = CompositeKeyAssertionsTest.failure(() -> assertions.assertModelMissing(price(1, 2)));
        assertTrue(message.contains("with a = 1, b = 2, expected none."), message);
    }

    @Test
    void softDeletedPassesForSoftDeletedRowAndFailsForLiveRow() {
        CompositeKeyAssertionsTest.insertRow(db, 1, 2, "2026-01-01 00:00:00");
        CompositeKeyAssertionsTest.insertRow(db, 2, 2, null);

        assertDoesNotThrow(() -> assertions.assertSoftDeleted(price(1, 2)));
        assertDoesNotThrow(() -> assertions.assertNotSoftDeleted(price(2, 2)));
        String message = CompositeKeyAssertionsTest.failure(() -> assertions.assertSoftDeleted(price(2, 2)));
        assertTrue(message.contains("is not soft deleted"), message);
    }
}
