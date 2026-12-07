package org.aristonis.diwan.database.eloquent;

import static org.aristonis.diwan.database.eloquent.FakeDb.row;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.PriceNote;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.ProductLevel;
import org.aristonis.diwan.database.eloquent.relations.BelongsTo;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.HasOne;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** A relation declared with lists of key columns is unit tested on a fake connection, with no database. */
class CompositeKeyRelationTest {

    private static final String REFUSED = "matches several key columns";
    private static final String UNKNOWN_KEY = "level_id";

    /** A model with a single key whose relation pairs one column with one column. */
    static final class SingleKeyParent extends Model {
        static final ModelQuery<SingleKeyParent> QUERY = ModelQuery.of(SingleKeyParent.class, SingleKeyParent::new);

        /** The notes, declared with a one-element list. */
        public HasMany<PriceNote> notesByList() {
            return hasMany(PriceNote.class, Arrays.asList("product_id"), Arrays.asList("product_id"));
        }

        /** The notes, declared with the String form. */
        public HasMany<PriceNote> notesByName() {
            return hasMany(PriceNote.class, "product_id", "product_id");
        }
    }

    /** A model that declares relations with invalid key lists, so each call fails at declaration. */
    static final class BadDeclarations extends Model {
        static final ModelQuery<BadDeclarations> QUERY = ModelQuery.of(BadDeclarations.class, BadDeclarations::new);

        /** A foreign list longer than the local list. */
        public HasMany<PriceNote> sizeMismatch() {
            return hasMany(PriceNote.class, Arrays.asList("product_id", "level_id"), Arrays.asList("product_id"));
        }

        /** Two empty lists. */
        public HasMany<PriceNote> emptyLists() {
            return hasMany(PriceNote.class, Collections.<String>emptyList(), Collections.<String>emptyList());
        }

        /** A foreign list holding a null name. */
        public HasMany<PriceNote> nullName() {
            return hasMany(PriceNote.class, Arrays.asList("product_id", null), Arrays.asList("product_id", "level_id"));
        }

        /** A foreign list holding a blank name. */
        public HasMany<PriceNote> blankName() {
            return hasMany(PriceNote.class, Arrays.asList("product_id", " "), Arrays.asList("product_id", "level_id"));
        }

        /** A foreign list repeating a name. */
        public HasMany<PriceNote> repeatedName() {
            return hasMany(PriceNote.class, Arrays.asList("product_id", "product_id"),
                    Arrays.asList("product_id", "level_id"));
        }

        /** A null foreign list. */
        public HasMany<PriceNote> nullList() {
            return hasMany(PriceNote.class, null, Arrays.asList("product_id"));
        }
    }

    private FakeDb fake;

    @BeforeEach
    void open() {
        fake = new FakeDb();
    }

    private ProductLevel level(Object productId, Object levelId) {
        ProductLevel level = ProductLevel.QUERY.on(fake.db).newModel();
        level.forceFill(row("product_id", productId, "level_id", levelId));
        return level;
    }

    private PriceNote note() {
        return PriceNote.QUERY.on(fake.db).newModel();
    }

    private void assertRefused(Executable call) {
        IllegalStateException thrown = assertThrows(IllegalStateException.class, call);

        assertTrue(thrown.getMessage().contains(REFUSED), thrown.getMessage());
        assertTrue(fake.calls.isEmpty(), fake.calls.toString());
    }

    private void assertDeclarationRefused(Executable call, Class<?> declaring) {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, call);

        assertTrue(thrown.getMessage().contains(declaring.getName()), thrown.getMessage());
    }

    private BadDeclarations declaring() {
        return BadDeclarations.QUERY.on(fake.db).newModel();
    }

    @Test
    void declaringListsOfDifferentSizeNamesTheModel() {
        BadDeclarations bad = declaring();

        assertDeclarationRefused(bad::sizeMismatch, BadDeclarations.class);
    }

    @Test
    void declaringEmptyListsNamesTheModel() {
        BadDeclarations bad = declaring();

        assertDeclarationRefused(bad::emptyLists, BadDeclarations.class);
    }

    @Test
    void declaringNullNameNamesTheModel() {
        BadDeclarations bad = declaring();

        assertDeclarationRefused(bad::nullName, BadDeclarations.class);
    }

    @Test
    void declaringBlankNameNamesTheModel() {
        BadDeclarations bad = declaring();

        assertDeclarationRefused(bad::blankName, BadDeclarations.class);
    }

    @Test
    void declaringRepeatedNameNamesTheModel() {
        BadDeclarations bad = declaring();

        assertDeclarationRefused(bad::repeatedName, BadDeclarations.class);
    }

    @Test
    void declaringNullListThrowsNullPointerException() {
        BadDeclarations bad = declaring();

        assertThrows(NullPointerException.class, bad::nullList);
    }

    @Test
    void oneElementListRunsTheSameSqlAndBindingsAsTheStringForm() {
        FakeDb byName = new FakeDb();
        FakeDb byList = new FakeDb();
        SingleKeyParent named = SingleKeyParent.QUERY.on(byName.db).newModel();
        SingleKeyParent listed = SingleKeyParent.QUERY.on(byList.db).newModel();
        named.forceFill(row("product_id", 7));
        listed.forceFill(row("product_id", 7));

        named.notesByName().getResults();
        listed.notesByList().getResults();

        assertEquals(1, byName.calls.size());
        assertEquals(1, byList.calls.size());
        assertEquals(byName.last().sql(), byList.last().sql());
        assertEquals(byName.last().bindings(), byList.last().bindings());
    }

    @Test
    void getForeignKeyNameRefusesOnCompositeHasMany() {
        ProductLevel level = level(7, 3);

        assertRefused(() -> level.notes().getForeignKeyName());
    }

    @Test
    void getQualifiedForeignKeyNameRefusesOnCompositeHasMany() {
        ProductLevel level = level(7, 3);

        assertRefused(() -> level.notes().getQualifiedForeignKeyName());
    }

    @Test
    void getLocalKeyNameRefusesOnCompositeHasMany() {
        ProductLevel level = level(7, 3);

        assertRefused(() -> level.notes().getLocalKeyName());
    }

    @Test
    void getForeignKeyNameRefusesOnCompositeBelongsTo() {
        PriceNote note = note();

        assertRefused(() -> note.price().getForeignKeyName());
    }

    @Test
    void getQualifiedForeignKeyNameRefusesOnCompositeBelongsTo() {
        PriceNote note = note();

        assertRefused(() -> note.price().getQualifiedForeignKeyName());
    }

    @Test
    void getOwnerKeyNameRefusesOnCompositeBelongsTo() {
        PriceNote note = note();

        assertRefused(() -> note.price().getOwnerKeyName());
    }

    @Test
    void getQualifiedOwnerKeyNameRefusesOnCompositeBelongsTo() {
        PriceNote note = note();

        assertRefused(() -> note.price().getQualifiedOwnerKeyName());
    }

    @Test
    void getParentKeyReturnsCompositeKeyOfBothParts() {
        ProductLevel level = level(7, 3);

        assertEquals(CompositeKey.of(7, 3), level.notes().getParentKey());
    }

    @Test
    void getParentKeyIsNullWhenAPartIsNull() {
        ProductLevel level = level(7, null);

        assertNull(level.notes().getParentKey());
    }

    @Test
    void latestOfManyRefuses() {
        ProductLevel level = level(7, 3);

        assertRefused(() -> level.firstNote().latestOfMany());
    }

    @Test
    void oldestOfManyRefuses() {
        ProductLevel level = level(7, 3);

        assertRefused(() -> level.firstNote().oldestOfMany());
    }

    @Test
    void ofManyRefusesOnHasOne() {
        ProductLevel level = level(7, 3);

        assertRefused(() -> level.firstNote().ofMany("note", "max"));
    }

    @Test
    void ofManyAsRefusesOnHasOne() {
        ProductLevel level = level(7, 3);

        assertRefused(() -> level.firstNote().ofManyAs("latest_note"));
    }

    @Test
    void chaperoneWithoutNameRefuses() {
        ProductLevel level = level(7, 3);

        assertRefused(() -> level.notes().chaperone());
    }

    @Test
    void chaperoneWithNameDoesNotThrow() {
        ProductLevel level = level(7, 3);

        assertDoesNotThrow(() -> level.notes().chaperone("price"));
    }

    @Test
    void associateWithKeyObjectRefuses() {
        PriceNote note = note();

        assertRefused(() -> note.price().associate(5));
    }

    @Test
    void whereBelongsToRefusesOnCompositeRelation() {
        ProductLevel owner = level(7, 3);

        assertRefused(() -> PriceNote.QUERY.on(fake.db).query().whereBelongsTo(owner, "price"));
    }

    @Test
    void createWithNullParentPartNamesThePartAndRunsNoQuery() {
        ProductLevel level = level(7, null);
        Map<String, String> attributes = Map.of("note", "x");

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> level.notes().create(attributes));

        assertTrue(thrown.getMessage().contains(UNKNOWN_KEY), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("save the parent first"), thrown.getMessage());
        assertTrue(fake.calls.isEmpty(), fake.calls.toString());
    }

    @Test
    void associateWithNullOwnerPartNamesThePart() {
        ProductLevel owner = level(7, null);
        PriceNote child = note();

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> child.price().associate(owner));

        assertTrue(thrown.getMessage().contains(UNKNOWN_KEY), thrown.getMessage());
    }

    @Test
    void hasManyLazyLoadWithNullParentPartIsEmptyAndRunsNoQuery() {
        ProductLevel level = level(7, null);

        List<PriceNote> notes = level.notes().getResults();

        assertTrue(notes.isEmpty());
        assertTrue(fake.calls.isEmpty(), fake.calls.toString());
    }

    @Test
    void hasOneLazyLoadWithNullParentPartIsNullAndRunsNoQuery() {
        ProductLevel level = level(7, null);

        HasOne<PriceNote> first = level.firstNote();

        assertNull(first.getResults());
        assertTrue(fake.calls.isEmpty(), fake.calls.toString());
    }

    @Test
    void belongsToLazyLoadWithNullChildPartIsNullAndRunsNoQuery() {
        PriceNote child = note();

        BelongsTo<ProductLevel> owner = child.price();

        assertNull(owner.getResults());
        assertTrue(fake.calls.isEmpty(), fake.calls.toString());
    }
}
