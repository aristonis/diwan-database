package org.aristonis.diwan.database.eloquent;

import static org.aristonis.diwan.database.eloquent.FakeDb.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.PriceNote;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.ProductLevel;
import org.junit.jupiter.api.Test;

/** Writes through list-keyed relations on a real database: every foreign column is filled, no other row changes. */
abstract class CompositeKeyRelationWriteContract extends CompositeRelationContract {

    private static final long PRODUCT = 7L;
    private static final long LEVEL = 3L;
    private static final long OTHER_LEVEL = 4L;

    private void insertLevel(long product, long level) {
        insert("insert into product_levels (product_id, level_id) values (?, ?)", product, level);
    }

    private void insertNote(long product, long level, String note) {
        insert("insert into price_notes (product_id, level_id, note) values (?, ?, ?)", product, level, note);
    }

    private ProductLevel loadLevel(long level) {
        return on(ProductLevel.QUERY).where("product_id", PRODUCT).where("level_id", level).first().get();
    }

    private int noteRows(long product, long level) {
        return connection.select("select id from price_notes where product_id = ? and level_id = ?",
                product, level).size();
    }

    private int allNoteRows() {
        return connection.select("select id from price_notes").size();
    }

    private static Map<String, Object> noteRow(String note) {
        return row("note", note);
    }

    private static void assertPair(Model model, long product, long level) {
        assertEquals(product, ((Number) model.getAttribute("product_id")).longValue());
        assertEquals(level, ((Number) model.getAttribute("level_id")).longValue());
    }

    private void insertTwoLevels() {
        insertLevel(PRODUCT, LEVEL);
        insertLevel(PRODUCT, OTHER_LEVEL);
    }

    @Test
    void makeFillsEveryForeignColumnWithoutSaving() {
        insertTwoLevels();
        ProductLevel parent = loadLevel(LEVEL);

        PriceNote note = Model.unguarded(() -> parent.notes().make(noteRow("x")));

        assertPair(note, PRODUCT, LEVEL);
        assertEquals("x", note.getAttribute("note"));
        assertFalse(note.exists());
        assertEquals(0, allNoteRows());
    }

    @Test
    void saveFillsEveryForeignColumn() {
        insertTwoLevels();
        ProductLevel parent = loadLevel(LEVEL);
        PriceNote note = Model.unguarded(() -> on(PriceNote.QUERY).make(noteRow("saved")));

        parent.notes().save(note);

        assertTrue(note.exists());
        assertEquals(1, noteRows(PRODUCT, LEVEL));
        assertEquals(0, noteRows(PRODUCT, OTHER_LEVEL));
    }

    @Test
    void saveManyAndCreateManyWriteRowsOfTheParentOnly() {
        insertTwoLevels();
        ProductLevel parent = loadLevel(LEVEL);
        List<PriceNote> unsaved = Model.unguarded(() -> Arrays.asList(on(PriceNote.QUERY).make(noteRow("a")),
                on(PriceNote.QUERY).make(noteRow("b"))));

        parent.notes().saveMany(unsaved);
        List<PriceNote> created = Model.unguarded(
                () -> parent.notes().createMany(Arrays.asList(noteRow("c"), noteRow("d"))));

        assertEquals(2, created.size());
        assertEquals(4, noteRows(PRODUCT, LEVEL));
        assertEquals(0, noteRows(PRODUCT, OTHER_LEVEL));
        assertEquals(4, allNoteRows());
    }

    @Test
    void createWritesRowAndReturnsSavedModel() {
        insertTwoLevels();
        ProductLevel parent = loadLevel(LEVEL);

        PriceNote note = Model.unguarded(() -> parent.notes().create(noteRow("made")));

        assertTrue(note.exists());
        assertPair(note, PRODUCT, LEVEL);
        assertEquals(1, noteRows(PRODUCT, LEVEL));
    }

    @Test
    void hasOneCreateWritesBothColumns() {
        insertTwoLevels();
        ProductLevel parent = loadLevel(LEVEL);

        PriceNote note = Model.unguarded(() -> parent.firstNote().create(noteRow("first")));

        assertTrue(note.exists());
        assertEquals(1, noteRows(PRODUCT, LEVEL));
        assertEquals(0, noteRows(PRODUCT, OTHER_LEVEL));
    }

    @Test
    void withDefaultFillsEveryForeignColumn() {
        insertTwoLevels();
        insertNote(PRODUCT, LEVEL, "other");
        ProductLevel parent = loadLevel(OTHER_LEVEL);

        PriceNote blank = parent.defaultNote().getResults();

        assertPair(blank, PRODUCT, OTHER_LEVEL);
        assertFalse(blank.exists());
    }

    @Test
    void hasManyOneKeepsBothColumns() {
        insertTwoLevels();
        insertNote(PRODUCT, OTHER_LEVEL, "elsewhere");
        insertNote(PRODUCT, LEVEL, "mine");
        ProductLevel parent = loadLevel(LEVEL);

        PriceNote note = parent.notes().one().getResults();

        assertEquals("mine", note.getAttribute("note"));
        assertPair(note, PRODUCT, LEVEL);
    }

    @Test
    void updateThroughRelationTouchesOnlyItsRows() {
        insertTwoLevels();
        insertNote(PRODUCT, LEVEL, "a");
        insertNote(PRODUCT, LEVEL, "b");
        insertNote(PRODUCT, OTHER_LEVEL, "c");
        ProductLevel parent = loadLevel(LEVEL);

        int changed = parent.notes().rawUpdate(row("note", "z"));

        assertEquals(2, changed);
        assertEquals(2, connection.select("select id from price_notes where note = ?", "z").size());
        assertEquals(1, connection.select("select id from price_notes where note = ?", "c").size());
    }

    @Test
    void updateAndDeleteWithNullPartTouchZeroRows() {
        insertTwoLevels();
        insertNote(PRODUCT, LEVEL, "keep");
        ProductLevel half = Model.unguarded(() -> on(ProductLevel.QUERY).make(row("product_id", PRODUCT)));
        half.setAttribute("level_id", null);

        int updated = half.notes().rawUpdate(row("note", "z"));
        int deleted = half.notes().getQuery().delete();

        assertEquals(0, updated);
        assertEquals(0, deleted);
        assertEquals(1, connection.select("select id from price_notes where note = ?", "keep").size());
    }

    @Test
    void belongsToUpdateWithNullPartTouchesZeroRows() {
        insertTwoLevels();
        PriceNote half = Model.unguarded(() -> on(PriceNote.QUERY).make(row("product_id", PRODUCT)));
        half.setAttribute("level_id", null);

        int updated = half.price().rawUpdate(row("product_id", 99L));

        assertEquals(0, updated);
        assertEquals(2, connection.select("select product_id from product_levels where product_id = ?",
                PRODUCT).size());
    }
}
