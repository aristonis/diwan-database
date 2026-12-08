package org.aristonis.diwan.database.eloquent;

import static org.aristonis.diwan.database.eloquent.FakeDb.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.aristonis.diwan.contracts.support.Arrayable;
import org.aristonis.diwan.database.eloquent.ModelSerializationTest.Invoice;
import org.aristonis.diwan.database.eloquent.page.CursorModelPage;
import org.aristonis.diwan.database.eloquent.page.ModelPage;
import org.aristonis.diwan.database.eloquent.page.SimpleModelPage;
import org.junit.jupiter.api.Test;

/** A model as an {@code Arrayable}: the map is a fresh copy and collections and pages stay out. */
class ModelArrayableTest {

    @Test
    void modelCanBeUsedAsAnArrayable() {
        Invoice invoice = new Invoice();
        invoice.setRawAttributes(row("first", "Ann", "last", "Lee"));

        Arrayable<String, Object> arrayable = invoice;

        assertEquals(row("first", "Ann", "last", "Lee"), arrayable.toMap());
    }

    @Test
    void toMapReturnsAFreshMapEachCall() {
        Invoice invoice = new Invoice();
        invoice.setRawAttributes(row("first", "Ann", "last", "Lee"));
        Map<String, Object> first = invoice.toMap();

        first.put("extra", 1L);
        first.remove("first");
        Map<String, Object> second = invoice.toMap();

        assertNotSame(first, second);
        assertEquals(row("first", "Ann", "last", "Lee"), second);
        assertEquals(row("first", "Ann", "last", "Lee"), invoice.getAttributes());
    }

    @Test
    void toMapKeepsNullAttributeValues() {
        Invoice invoice = new Invoice();
        invoice.setRawAttributes(row("first", null));

        Map<String, Object> map = invoice.toMap();

        assertTrue(map.containsKey("first"));
        assertNull(map.get("first"));
    }

    @Test
    void toMapWritesALoadedRelationAsItsOwnMap() {
        Invoice owner = new Invoice();
        owner.setRawAttributes(row("first", "Bob"));
        Invoice invoice = new Invoice();
        invoice.setRawAttributes(row("first", "Ann"));
        invoice.setRelation("owner", owner);

        Map<String, Object> map = invoice.toMap();

        assertEquals(row("first", "Bob"), map.get("owner"));
    }

    @Test
    void modelCollectionAndModelPagesAreNotArrayable() {
        assertFalse(Arrayable.class.isAssignableFrom(ModelCollection.class));
        assertFalse(Arrayable.class.isAssignableFrom(ModelPage.class));
        assertFalse(Arrayable.class.isAssignableFrom(SimpleModelPage.class));
        assertFalse(Arrayable.class.isAssignableFrom(CursorModelPage.class));
    }
}
