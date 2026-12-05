package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.ProductLevel;
import org.aristonis.diwan.database.eloquent.TestModels.User;
import org.junit.jupiter.api.Test;

/** The row comparison forwarders of the model query builder, on the SQLite grammar. */
class WhereRowValuesTest {

    private static final String SELECT_USERS = "select * from \"users\"";
    private static final String YEAR_SEQ = "(\"year\", \"seq\") > (?, ?)";
    private static final List<String> YEAR_AND_SEQ = Arrays.asList("year", "seq");

    private final FakeDb fake = new FakeDb();
    private final ModelQuery<User> users = User.QUERY.on(fake.db);

    @Test
    void whereRowValuesComparesTheRowWithTheValuesAndBindsThem() {
        EloquentBuilder<User> query = users.query().whereRowValues(YEAR_AND_SEQ, ">", Arrays.asList(2026, 41));

        assertEquals(SELECT_USERS + " where " + YEAR_SEQ, query.toSql());
        assertEquals(Arrays.asList(2026, 41), query.getBindings());
    }

    @Test
    void orWhereRowValuesJoinsTheRowComparisonWithOr() {
        EloquentBuilder<User> query = users.query()
                .whereRowValues(YEAR_AND_SEQ, ">", Arrays.asList(2026, 41))
                .orWhereRowValues(Arrays.asList("a", "b"), "=", Arrays.asList(3, 4));

        assertEquals(SELECT_USERS + " where " + YEAR_SEQ + " or (\"a\", \"b\") = (?, ?)", query.toSql());
        assertEquals(Arrays.asList(2026, 41, 3, 4), query.getBindings());
    }

    @Test
    void whereHasConstraintPutsTheRowComparisonInsideTheExistsSubquery() {
        EloquentBuilder<ProductLevel> query = ProductLevel.QUERY.on(fake.db).query()
                .whereHas("notes", q -> q.whereRowValues(YEAR_AND_SEQ, ">", Arrays.asList(2026, 41)));

        String sql = query.toSql();
        assertTrue(sql.contains(" where exists (select * from \"price_notes\" where "), sql);
        assertTrue(sql.contains(YEAR_SEQ + ")"), sql);
        assertEquals(Arrays.asList(2026, 41), query.getBindings());
    }

    @Test
    void rowValuesWithMismatchedCountsThrowsIllegalArgumentException() {
        EloquentBuilder<User> query = users.query();

        assertThrows(IllegalArgumentException.class,
                () -> query.whereRowValues(YEAR_AND_SEQ, ">", Collections.singletonList(2026)));
        assertThrows(IllegalArgumentException.class,
                () -> query.orWhereRowValues(YEAR_AND_SEQ, ">", Collections.singletonList(2026)));
    }
}
