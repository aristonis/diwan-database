package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.aristonis.diwan.database.LoggedQuery;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.PriceNote;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.ProductLevel;
import org.junit.jupiter.api.Test;

/**
 * Eager loading of a composite-key hasMany over more parents than one chunk holds; one subclass per
 * database supplies how many selects the chunks need.
 */
abstract class CompositeKeyRelationChunkContract extends CompositeRelationContract {

    private static final int PARENTS = 452;
    private static final int LEVELS_PER_PRODUCT = 2;
    private static final String NOTES_TABLE = "price_notes";
    private static final String LEVELS_TABLE = "product_levels";
    private static final String KEPT_NOTE = "keep";
    private static final String DROPPED_NOTE = "drop";
    /** SQLite allows 900 bindings; one binding goes to the constraint, so 449 parents fit one chunk. */
    private static final int CONSTRAINED_PARENTS = 449;
    /** One parent past the chunk boundary of {@link #CONSTRAINED_PARENTS}. */
    private static final int SPLIT_PARENTS = 450;

    /** Returns how many select queries the eager load of 452 parents runs on the notes table. */
    abstract int expectedEagerSelects();

    /** Returns how many select queries the constrained eager load of 449 parents runs on the notes table. */
    abstract int expectedConstrainedSelects();

    /** Returns how many select queries the constrained eager load of 450 parents runs on the notes table. */
    abstract int expectedConstrainedSplitSelects();

    @Test
    void eagerLoadOverMoreParentsThanOneChunkMatchesEveryChild() {
        for (int i = 0; i < PARENTS; i++) {
            int product = i / LEVELS_PER_PRODUCT + 1;
            int level = i % LEVELS_PER_PRODUCT + 1;
            insert("insert into product_levels (product_id, level_id) values (?, ?)", product, level);
            insert("insert into price_notes (product_id, level_id, note) values (?, ?, ?)", product, level,
                    "note " + product + "-" + level);
        }
        clearQueryLog();

        ModelCollection<ProductLevel> levels = ProductLevel.QUERY.on(factory).with("notes").get();

        assertEquals(PARENTS, levels.size());
        assertEquals(expectedEagerSelects(), countSelectsOn(NOTES_TABLE));
        for (ProductLevel level : levels) {
            ModelCollection<?> notes = (ModelCollection<?>) level.getRelation("notes");
            assertEquals(1, notes.size());
            Model note = notes.get(0);
            assertEquals(numberOf(level.getAttribute("product_id")), numberOf(note.getAttribute("product_id")));
            assertEquals(numberOf(level.getAttribute("level_id")), numberOf(note.getAttribute("level_id")));
        }
    }

    @Test
    void eagerBelongsToOverMoreChildrenThanOneChunkMatchesEveryOwner() {
        for (int i = 0; i < PARENTS; i++) {
            insertLevel(i);
            insertNote(i, "note " + i);
        }
        clearQueryLog();

        ModelCollection<PriceNote> notes = PriceNote.QUERY.on(factory).with("price").get();

        assertEquals(PARENTS, notes.size());
        assertEquals(expectedEagerSelects(), countSelectsOn(LEVELS_TABLE));
        for (PriceNote note : notes) {
            Model level = (Model) note.getRelation("price");
            assertEquals(numberOf(level.getAttribute("product_id")), numberOf(note.getAttribute("product_id")));
            assertEquals(numberOf(level.getAttribute("level_id")), numberOf(note.getAttribute("level_id")));
        }
    }

    @Test
    void eagerConstraintBindingsShrinkTheChunk() {
        assertConstrainedEagerLoad(CONSTRAINED_PARENTS, expectedConstrainedSelects());
    }

    @Test
    void eagerConstraintBindingsSplitOneKeyPastTheBoundary() {
        assertConstrainedEagerLoad(SPLIT_PARENTS, expectedConstrainedSplitSelects());
    }

    private void assertConstrainedEagerLoad(int parents, int expectedSelects) {
        seedConstrainedLevels(parents);
        clearQueryLog();

        ModelCollection<ProductLevel> levels = ProductLevel.QUERY.on(factory)
                .with("notes", q -> q.where("note", "=", KEPT_NOTE)).get();

        assertEquals(parents, levels.size());
        assertEquals(expectedSelects, countSelectsOn(NOTES_TABLE));
        for (ProductLevel level : levels) {
            ModelCollection<?> notes = (ModelCollection<?>) level.getRelation("notes");
            assertEquals(1, notes.size());
            assertEquals(KEPT_NOTE, notes.get(0).getAttribute("note"));
        }
    }

    /** Inserts one level per parent, each with a kept note; the first level also gets a dropped note. */
    private void seedConstrainedLevels(int parents) {
        for (int i = 0; i < parents; i++) {
            insertLevel(i);
            insertNote(i, KEPT_NOTE);
            if (i == 0) {
                insertNote(i, DROPPED_NOTE);
            }
        }
    }

    private void insertLevel(int index) {
        insert("insert into product_levels (product_id, level_id) values (?, ?)", productOf(index), levelOf(index));
    }

    private void insertNote(int index, String note) {
        insert("insert into price_notes (product_id, level_id, note) values (?, ?, ?)", productOf(index),
                levelOf(index), note);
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

    private static int productOf(int index) {
        return index / LEVELS_PER_PRODUCT + 1;
    }

    private static int levelOf(int index) {
        return index % LEVELS_PER_PRODUCT + 1;
    }

    private static long numberOf(Object value) {
        return ((Number) value).longValue();
    }
}
