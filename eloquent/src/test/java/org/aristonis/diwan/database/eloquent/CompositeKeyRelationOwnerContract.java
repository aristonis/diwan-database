package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Map;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.PriceNote;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.Port;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.ProductLevel;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.Shipment;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.TouchingNote;
import org.aristonis.diwan.database.eloquent.relations.BelongsTo;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.junit.jupiter.api.Test;

/** Owner-side writes of list-keyed belongsTo relations: associate, dissociate, touch and touching saves. */
abstract class CompositeKeyRelationOwnerContract extends CompositeRelationContract {

    private static final String OLD_STAMP = "2000-01-01 00:00:00";

    /** A note on the price_notes table with two belongsTo relations to the same owner and keys. */
    static final class TwinNote extends Model {
        static final ModelQuery<TwinNote> QUERY = ModelQuery.of(TwinNote.class, TwinNote::new);

        @Override
        protected String table() {
            return "price_notes";
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(TwinNote.class).add("price", TwinNote::price)
                    .add("samePrice", TwinNote::samePrice);
        }

        /** The first relation to the product level. */
        public BelongsTo<ProductLevel> price() {
            return belongsTo(ProductLevel.class, Arrays.asList("product_id", "level_id"),
                    Arrays.asList("product_id", "level_id"));
        }

        /** The second relation to the same product level. */
        public BelongsTo<ProductLevel> samePrice() {
            return belongsTo(ProductLevel.class, Arrays.asList("product_id", "level_id"),
                    Arrays.asList("product_id", "level_id"));
        }
    }

    private ProductLevel savedLevel(int product, int level) {
        ProductLevel model = on(ProductLevel.QUERY).newModel();
        model.setAttribute("product_id", product);
        model.setAttribute("level_id", level);
        assertTrue(model.save());
        return model;
    }

    private void insertOldLevel(int product, int level) {
        insert("insert into product_levels (product_id, level_id, created_at, updated_at) values (?, ?, ?, ?)",
                product, level, OLD_STAMP, OLD_STAMP);
    }

    private String levelStamp(int product, int level) {
        Map<String, Object> row = connection.selectOne(
                "select updated_at from product_levels where product_id = ? and level_id = ?", product, level)
                .orElseThrow(() -> new AssertionError("level row missing")).toMap();
        return String.valueOf(row.get("updated_at"));
    }

    private Map<String, Object> noteRow(Object id) {
        return connection.selectOne("select * from price_notes where id = ?", id)
                .orElseThrow(() -> new AssertionError("note row missing")).toMap();
    }

    private Integer intOf(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }

    @Test
    void associateFillsEveryForeignColumnAndSetsRelation() {
        ProductLevel level = savedLevel(7, 3);
        PriceNote note = on(PriceNote.QUERY).newModel();
        note.setAttribute("note", "n");

        note.price().associate(level);

        assertEquals(7, intOf(note.getAttribute("product_id")));
        assertEquals(3, intOf(note.getAttribute("level_id")));
        assertSame(level, note.getRelation("price"));
        assertTrue(note.save());
        Map<String, Object> row = noteRow(note.getKey());
        assertEquals(7, intOf(row.get("product_id")));
        assertEquals(3, intOf(row.get("level_id")));
    }

    @Test
    void dissociateNullsEveryForeignColumn() {
        ProductLevel level = savedLevel(7, 3);
        PriceNote note = on(PriceNote.QUERY).newModel();
        note.setAttribute("note", "n");
        note.price().associate(level);

        note.price().dissociate();

        assertNull(note.getAttribute("product_id"));
        assertNull(note.getAttribute("level_id"));
        assertTrue(note.save());
        Map<String, Object> row = noteRow(note.getKey());
        assertNull(row.get("product_id"));
        assertNull(row.get("level_id"));
    }

    @Test
    void touchUpdatesOwnerTimestamp() {
        insertOldLevel(7, 3);
        String before = levelStamp(7, 3);
        TouchingNote note = on(TouchingNote.QUERY).newModel();
        note.setAttribute("product_id", 7);
        note.setAttribute("level_id", 3);
        note.setAttribute("note", "n");

        note.price().touch();

        assertNotEquals(before, levelStamp(7, 3));
    }

    @Test
    void savingTouchingNoteUpdatesOwnerTimestampButPlainNoteDoesNot() {
        insertOldLevel(7, 3);
        String before = levelStamp(7, 3);
        PriceNote plain = on(PriceNote.QUERY).newModel();
        plain.setAttribute("product_id", 7);
        plain.setAttribute("level_id", 3);
        plain.setAttribute("note", "plain");
        assertTrue(plain.save());
        assertEquals(before, levelStamp(7, 3));
        TouchingNote touching = on(TouchingNote.QUERY).newModel();
        touching.setAttribute("product_id", 7);
        touching.setAttribute("level_id", 3);
        touching.setAttribute("note", "touching");

        assertTrue(touching.save());

        assertNotEquals(before, levelStamp(7, 3));
    }

    @Test
    void touchWithNullPartDoesNothing() {
        insertOldLevel(7, 3);
        String before = levelStamp(7, 3);
        TouchingNote note = on(TouchingNote.QUERY).newModel();
        note.setAttribute("product_id", 7);
        note.setAttribute("note", "n");
        clearQueryLog();

        note.price().touch();

        assertEquals(0, queryCount());
        assertEquals(before, levelStamp(7, 3));
    }

    @Test
    void associateFindsRelationNameFromRegistry() {
        ProductLevel level = savedLevel(7, 3);
        PriceNote note = on(PriceNote.QUERY).newModel();

        note.price().associate(level);

        assertTrue(note.relationLoaded("price"));
        assertSame(level, note.getRelation("price"));
    }

    @Test
    void twoListFormBelongsToSameOwnerAreNotGuessed() {
        ProductLevel level = savedLevel(7, 3);
        TwinNote note = on(TwinNote.QUERY).newModel();

        assertDoesNotThrow(() -> note.samePrice().associate(level));

        assertEquals(7, intOf(note.getAttribute("product_id")));
        assertEquals(3, intOf(note.getAttribute("level_id")));
        assertFalse(note.relationLoaded("price"));
        assertFalse(note.relationLoaded("samePrice"));
        assertTrue(note.getRelations().isEmpty());
    }

    @Test
    void listFormOnSingleKeyOwner() {
        Port port = on(Port.QUERY).newModel();
        port.setAttribute("country", "FR");
        port.setAttribute("code", "PAR");
        port.setAttribute("name", "Paris");
        assertTrue(port.save());
        Shipment shipment = on(Shipment.QUERY).newModel();

        shipment.port().associate(port);

        assertEquals("FR", shipment.getAttribute("port_country"));
        assertEquals("PAR", shipment.getAttribute("port_code"));
        assertSame(port, shipment.getRelation("port"));

        shipment.port().dissociate();

        assertNull(shipment.getAttribute("port_country"));
        assertNull(shipment.getAttribute("port_code"));
    }
}
