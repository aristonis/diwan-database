package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.LoggedQuery;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.ProductLevel;
import org.aristonis.diwan.database.pgsql.PostgresQuery;
import org.aristonis.diwan.database.pgsql.PostgresSchema;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.schema.Schema;
import org.junit.jupiter.api.Test;

/** Composite-key relation chunks on PostgreSQL, which loads 452 parents in one query; skipped without a server. */
class PostgresCompositeKeyRelationChunkTest extends CompositeKeyRelationChunkContract {

    private static final int EAGER_SELECTS = 1;
    private static final int CONSTRAINED_SELECTS = 1;
    private static final int CONSTRAINED_SPLIT_SELECTS = 1;
    /** The most key groups one statement carries when keys are split. */
    private static final int GROUP_CAP = 1000;
    private static final String NOTES_TABLE = "price_notes";

    @Override
    Connection openConnection() {
        return PostgresServer.newDatabase();
    }

    @Override
    QueryFactory factoryFor(Connection connection) {
        return PostgresQuery.of(connection);
    }

    @Override
    Schema schemaFor(Connection connection) {
        return PostgresSchema.of(connection);
    }

    @Override
    int expectedEagerSelects() {
        return EAGER_SELECTS;
    }

    @Override
    int expectedConstrainedSelects() {
        return CONSTRAINED_SELECTS;
    }

    @Override
    int expectedConstrainedSplitSelects() {
        return CONSTRAINED_SPLIT_SELECTS;
    }

    @Test
    void eagerLoadOfExactlyTheGroupCapRunsOneSelect() {
        assertEagerLoad(GROUP_CAP, 1);
    }

    @Test
    void eagerLoadOneParentPastTheGroupCapRunsTwoSelects() {
        assertEagerLoad(GROUP_CAP + 1, 2);
    }

    private void assertEagerLoad(int parents, int expectedSelects) {
        seedLevelsWithNotes(parents);
        clearQueryLog();

        ModelCollection<ProductLevel> levels = ProductLevel.QUERY.on(factory).with("notes").get();

        assertEquals(parents, levels.size());
        assertEquals(expectedSelects, countSelectsOn(NOTES_TABLE));
        for (ProductLevel level : levels) {
            ModelCollection<?> notes = (ModelCollection<?>) level.getRelation("notes");
            assertEquals(1, notes.size());
            Model note = notes.get(0);
            assertEquals(((Number) level.getAttribute("product_id")).longValue(),
                    ((Number) note.getAttribute("product_id")).longValue());
            assertEquals(((Number) level.getAttribute("level_id")).longValue(),
                    ((Number) note.getAttribute("level_id")).longValue());
        }
    }

    /** Inserts one level and one note per parent with two multi-row statements. */
    private void seedLevelsWithNotes(int parents) {
        StringBuilder levelRows = new StringBuilder();
        StringBuilder noteRows = new StringBuilder();
        List<Object> levelBindings = new ArrayList<>();
        List<Object> noteBindings = new ArrayList<>();
        for (int i = 1; i <= parents; i++) {
            String separator = i == 1 ? "" : ", ";
            levelRows.append(separator).append("(?, ?)");
            noteRows.append(separator).append("(?, ?, ?)");
            levelBindings.add(i);
            levelBindings.add(1);
            noteBindings.add(i);
            noteBindings.add(1);
            noteBindings.add("note " + i);
        }
        insert("insert into product_levels (product_id, level_id) values " + levelRows, levelBindings.toArray());
        insert("insert into price_notes (product_id, level_id, note) values " + noteRows, noteBindings.toArray());
    }

    private int countSelectsOn(String table) {
        int selects = 0;
        for (LoggedQuery query : connection.events().getQueryLog()) {
            if (query.sql().contains(table)) {
                selects++;
            }
        }
        return selects;
    }
}
