package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.aristonis.diwan.database.LoggedQuery;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.Port;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.PriceNote;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.ProductLevel;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.Shipment;
import org.junit.jupiter.api.Test;

/**
 * Lazy and eager loading of list-keyed relations against a real database; one subclass per
 * database supplies the connection, the query factory and the schema builder.
 */
abstract class CompositeKeyRelationLoadContract extends CompositeRelationContract {

    private static final long NO_COUNT = -1L;

    private void level(int product, int level) {
        insert("insert into product_levels (product_id, level_id) values (?, ?)", product, level);
    }

    private void note(Integer product, Integer level, String text) {
        insert("insert into price_notes (product_id, level_id, note) values (?, ?, ?)", product, level, text);
    }

    /** Stores levels (1,1), (1,2), (2,1) and notes: two for (1,1), one for (1,2), one for (2,2) without a level. */
    private void seedLevels() {
        level(1, 1);
        level(1, 2);
        level(2, 1);
        note(1, 1, "a");
        note(1, 1, "b");
        note(1, 2, "c");
        note(2, 2, "d");
    }

    private ModelCollection<ProductLevel> allLevels() {
        return on(ProductLevel.QUERY).query().orderBy("product_id").orderBy("level_id").get();
    }

    private ModelCollection<ProductLevel> allLevelsWith(String relation) {
        return on(ProductLevel.QUERY).with(relation).orderBy("product_id").orderBy("level_id").get();
    }

    private static int sizeOf(Model model, String relation) {
        return ((ModelCollection<?>) model.getRelation(relation)).size();
    }

    private static long number(Model model, String attribute) {
        Object value = model.getAttribute(attribute);
        return value == null ? NO_COUNT : ((Number) value).longValue();
    }

    private static void assertSameKey(Model child, Model parent) {
        assertEquals(number(parent, "product_id"), number(child, "product_id"));
        assertEquals(number(parent, "level_id"), number(child, "level_id"));
    }

    @Test
    void lazyHasManyLoadsOnlyTheParentsChildren() {
        seedLevels();
        ModelCollection<ProductLevel> levels = allLevels();

        assertEquals(2, levels.get(0).notes().getResults().size());
        assertEquals(1, levels.get(1).notes().getResults().size());
        assertEquals(0, levels.get(2).notes().getResults().size());
    }

    @Test
    void lazyHasOneAndBelongsTo() {
        seedLevels();
        ModelCollection<ProductLevel> levels = allLevels();
        ProductLevel second = levels.get(1);

        PriceNote first = second.firstNote().getResults();
        ProductLevel owner = first.price().getResults();

        assertEquals("c", first.getAttribute("note"));
        assertEquals(1L, number(owner, "product_id"));
        assertEquals(2L, number(owner, "level_id"));
    }

    @Test
    void lazyWithNullPartRunsNoQuery() {
        seedLevels();
        ProductLevel partial = on(ProductLevel.QUERY).newModel();
        partial.setAttribute("product_id", 1);
        partial.setAttribute("level_id", null);
        PriceNote orphan = on(PriceNote.QUERY).newModel();
        orphan.setAttribute("product_id", 1);
        orphan.setAttribute("level_id", null);
        clearQueryLog();

        ModelCollection<PriceNote> notes = partial.notes().getResults();
        PriceNote first = partial.firstNote().getResults();
        PriceNote fallback = partial.defaultNote().getResults();
        ProductLevel owner = orphan.price().getResults();

        assertEquals(0, notes.size());
        assertNull(first);
        assertNotNull(fallback);
        assertEquals(1, number(fallback, "product_id"));
        assertNull(fallback.getAttribute("level_id"));
        assertNull(owner);
        assertEquals(0, queryCount());
    }

    @Test
    void eagerHasManyMatchesEachParent() {
        seedLevels();

        ModelCollection<ProductLevel> levels = allLevelsWith("notes");

        assertEquals(2, sizeOf(levels.get(0), "notes"));
        assertEquals(1, sizeOf(levels.get(1), "notes"));
        assertEquals(0, sizeOf(levels.get(2), "notes"));
        for (int i = 0; i < levels.size(); i++) {
            ModelCollection<?> notes = (ModelCollection<?>) levels.get(i).getRelation("notes");
            for (int j = 0; j < notes.size(); j++) {
                assertSameKey(notes.get(j), levels.get(i));
            }
        }
    }

    @Test
    void eagerBelongsToMatchesEachChild() {
        seedLevels();
        note(null, null, "e");
        note(1, null, "f");

        ModelCollection<PriceNote> notes = on(PriceNote.QUERY).with("price").orderBy("id").get();

        assertEquals(6, notes.size());
        for (int i = 0; i < 3; i++) {
            assertSameKey(notes.get(i), (Model) notes.get(i).getRelation("price"));
        }
        assertNull(notes.get(4).getRelation("price"));
        assertNull(notes.get(5).getRelation("price"));
        assertTrue(notes.get(5).relationLoaded("price"));
    }

    @Test
    void eagerWithNarrowedSelect() {
        seedLevels();

        ModelCollection<ProductLevel> levels = on(ProductLevel.QUERY)
                .with("notes", q -> q.select("id", "note")).orderBy("product_id").orderBy("level_id").get();

        assertEquals(2, sizeOf(levels.get(0), "notes"));
        assertEquals(1, sizeOf(levels.get(1), "notes"));
        assertEquals(0, sizeOf(levels.get(2), "notes"));
        ModelCollection<?> notes = (ModelCollection<?>) levels.get(0).getRelation("notes");
        for (int i = 0; i < notes.size(); i++) {
            assertSameKey(notes.get(i), levels.get(0));
        }
    }

    @Test
    void loadAndLoadMissingAndLoadCount() {
        seedLevels();
        ModelCollection<ProductLevel> loaded = allLevels();
        ModelCollection<ProductLevel> missing = allLevels();
        ModelCollection<ProductLevel> counted = allLevels();

        loaded.load("notes");
        missing.loadMissing("notes");
        clearQueryLog();
        missing.loadMissing("notes");
        counted.loadCount("notes");

        assertEquals(2, sizeOf(loaded.get(0), "notes"));
        assertEquals(1, sizeOf(loaded.get(1), "notes"));
        assertEquals(0, sizeOf(loaded.get(2), "notes"));
        assertEquals(2, sizeOf(missing.get(0), "notes"));
        assertEquals(1, sizeOf(missing.get(1), "notes"));
        assertEquals(0, sizeOf(missing.get(2), "notes"));
        assertEquals(1, queryCount());
        assertEquals(2L, number(counted.get(0), "notes_count"));
        assertEquals(1L, number(counted.get(1), "notes_count"));
        assertEquals(0L, number(counted.get(2), "notes_count"));
    }

    @Test
    void nestedEagerLoad() {
        seedLevels();

        ModelCollection<PriceNote> notes = on(PriceNote.QUERY).with("price.notes").orderBy("id").get();

        Model owner = (Model) notes.get(0).getRelation("price");
        assertEquals(2, sizeOf(owner, "notes"));
        Model second = (Model) notes.get(2).getRelation("price");
        assertEquals(1, sizeOf(second, "notes"));
    }

    @Test
    void listFormOnSingleKeyOwner() {
        insert("insert into ports (country, code, name) values (?, ?, ?)", "FR", "PAR", "Paris");
        insert("insert into ports (country, code, name) values (?, ?, ?)", "US", "NYC", "New York");
        insert("insert into shipments (port_country, port_code) values (?, ?)", "FR", "PAR");
        insert("insert into shipments (port_country, port_code) values (?, ?)", "US", "NYC");
        insert("insert into shipments (port_country, port_code) values (?, ?)", "FR", "PAR");
        insert("insert into shipments (port_country, port_code) values (?, ?)", "FR", null);
        ModelCollection<Shipment> lazy = on(Shipment.QUERY).query().orderBy("id").get();

        ModelCollection<Shipment> eager = on(Shipment.QUERY).with("port").orderBy("id").get();
        ModelCollection<Port> ports = on(Port.QUERY).with("shipments").orderBy("id").get();

        assertEquals("Paris", lazy.get(0).port().getResults().getAttribute("name"));
        assertEquals("New York", lazy.get(1).port().getResults().getAttribute("name"));
        assertNull(lazy.get(3).port().getResults());
        assertEquals("Paris", ((Model) eager.get(2).getRelation("port")).getAttribute("name"));
        assertEquals("New York", ((Model) eager.get(1).getRelation("port")).getAttribute("name"));
        assertNull(eager.get(3).getRelation("port"));
        assertEquals(2, sizeOf(ports.get(0), "shipments"));
        assertEquals(1, sizeOf(ports.get(1), "shipments"));
    }

    @Test
    void eagerHasOneMatchesEachParent() {
        level(1, 1);
        level(1, 2);
        level(2, 1);
        note(1, 1, "a");
        note(1, 2, "b");

        ModelCollection<ProductLevel> levels = allLevelsWith("firstNote");

        PriceNote first = (PriceNote) levels.get(0).getRelation("firstNote");
        PriceNote second = (PriceNote) levels.get(1).getRelation("firstNote");
        assertEquals("a", first.getAttribute("note"));
        assertEquals("b", second.getAttribute("note"));
        assertNull(levels.get(2).getRelation("firstNote"));
        assertSameKey(first, levels.get(0));
        assertSameKey(second, levels.get(1));
    }

    @Test
    void eagerHasManySkipsParentWithNullKeyPart() {
        level(1, 1);
        note(1, 1, "a");
        note(1, 1, "b");
        ProductLevel saved = allLevels().get(0);
        ProductLevel partial = new ProductLevel();
        partial.setAttribute("product_id", 1);
        partial.setAttribute("level_id", null);
        ModelCollection<ProductLevel> mixed =
                new ModelCollection<>(Arrays.asList(saved, partial), on(ProductLevel.QUERY));
        clearQueryLog();

        mixed.load("notes");

        assertEquals(2, sizeOf(saved, "notes"));
        assertEquals(0, sizeOf(partial, "notes"));
        List<LoggedQuery> log = connection.events().getQueryLog();
        assertEquals(1, log.size());
        List<Object> bindings = log.get(0).bindings();
        assertEquals(2, bindings.size());
    }
}
