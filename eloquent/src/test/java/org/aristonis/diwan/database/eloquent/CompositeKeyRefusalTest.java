package org.aristonis.diwan.database.eloquent;

import static org.aristonis.diwan.database.eloquent.FakeDb.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.aristonis.diwan.database.eloquent.factory.Factory;
import org.aristonis.diwan.database.eloquent.relations.BelongsTo;
import org.aristonis.diwan.database.eloquent.relations.BelongsToMany;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.HasManyThrough;
import org.aristonis.diwan.database.eloquent.relations.HasOne;
import org.aristonis.diwan.database.eloquent.relations.HasOneThrough;
import org.aristonis.diwan.database.eloquent.relations.MorphMany;
import org.aristonis.diwan.database.eloquent.relations.MorphOne;
import org.aristonis.diwan.database.eloquent.relations.MorphMap;
import org.aristonis.diwan.database.eloquent.relations.MorphTo;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** A composite-key model refuses every path that needs one key column, before any SQL runs. */
class CompositeKeyRefusalTest {

    /** A model keyed by two columns, with a relation on every default-key path. */
    static final class Link extends Model {
        static final ModelQuery<Link> QUERY = ModelQuery.of(Link.class, Link::new);

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", "b");
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Link.class).add("items", Link::items);
        }

        public HasMany<Item> items() {
            return hasMany(Item.class, "link_a", "a");
        }

        public HasOne<Item> defaultHasOne() {
            return hasOne(Item.class);
        }

        public HasMany<Item> defaultHasMany() {
            return hasMany(Item.class);
        }

        public BelongsToMany<Item> parentBelongsToMany() {
            return belongsToMany(Item.class);
        }

        public HasOneThrough<Item> hasOneThroughMid() {
            return hasOneThrough(Item.class, Mid.class);
        }

        public HasManyThrough<Item> hasManyThroughMid() {
            return hasManyThrough(Item.class, Mid.class);
        }

        public MorphOne<Item> morphOneItem() {
            return morphOne(Item.class, "owner");
        }

        public MorphMany<Item> morphManyItems() {
            return morphMany(Item.class, "owner");
        }
    }

    /** A single-key model that points at a composite-key model. */
    static final class Holder extends Model {
        static final ModelQuery<Holder> QUERY = ModelQuery.of(Holder.class, Holder::new);

        public BelongsTo<Link> linkOwner() {
            return belongsTo(Link.class, "link_id");
        }

        public BelongsToMany<Link> relatedBelongsToMany() {
            return belongsToMany(Link.class, "holder_links", "holder_id", "link_id");
        }

        public HasOne<Link> latestLink() {
            return hasOne(Link.class, "holder_id").latestOfMany();
        }
    }

    /** A single-key model whose owner is a composite-key model. */
    static final class Note extends Model {
        static final ModelQuery<Note> QUERY = ModelQuery.of(Note.class, Note::new);

        public MorphTo<Model> owner() {
            return morphTo("owner");
        }
    }

    /** A single-key related model. */
    static final class Item extends Model {
        static final ModelQuery<Item> QUERY = ModelQuery.of(Item.class, Item::new);
    }

    /** A single-key through model. */
    static final class Mid extends Model {
        static final ModelQuery<Mid> QUERY = ModelQuery.of(Mid.class, Mid::new);
    }

    private FakeDb fake;

    @BeforeEach
    void open() {
        fake = new FakeDb();
    }

    private Link link() {
        return Link.QUERY.on(fake.db).newModel();
    }

    private Holder holder() {
        return Holder.QUERY.on(fake.db).newModel();
    }

    private void assertRefused(Executable call) {
        IllegalStateException thrown = assertThrows(IllegalStateException.class, call);

        assertEquals("Model [" + Link.class.getName() + "] has a composite key; use getKeyNames()",
                thrown.getMessage());
        assertTrue(fake.calls.isEmpty(), fake.calls.toString());
    }

    @Test
    void hasOne() {
        assertRefused(() -> link().defaultHasOne());
    }

    @Test
    void hasMany() {
        assertRefused(() -> link().defaultHasMany());
    }

    @Test
    void belongsTo() {
        assertRefused(() -> holder().linkOwner());
    }

    @Test
    void belongsToManyAsParent() {
        assertRefused(() -> link().parentBelongsToMany());
    }

    @Test
    void belongsToManyAsRelated() {
        assertRefused(() -> holder().relatedBelongsToMany());
    }

    @Test
    void hasOneThrough() {
        assertRefused(() -> link().hasOneThroughMid());
    }

    @Test
    void hasManyThrough() {
        assertRefused(() -> link().hasManyThroughMid());
    }

    @Test
    void morphOne() {
        assertRefused(() -> link().morphOneItem());
    }

    @Test
    void morphMany() {
        assertRefused(() -> link().morphManyItems());
    }

    @Test
    void morphToOwnerKey() {
        MorphMap.requireMorphMap(false);
        Note note = Note.QUERY.on(fake.db).newModel();
        note.forceFill(row("owner_type", Link.class.getName(), "owner_id", 1L));

        assertRefused(() -> note.owner().getResults());
    }

    @Test
    void latestOfMany() {
        assertRefused(() -> holder().latestLink());
    }

    @Test
    void chunkById() {
        assertRefused(() -> Link.QUERY.on(fake.db).query().chunkById(10, chunk -> true));
    }

    @Test
    void lazyById() {
        assertRefused(() -> Link.QUERY.on(fake.db).query().lazyById(10));
    }

    @Test
    void cursorPaginate() {
        assertRefused(() -> Link.QUERY.on(fake.db).query().cursorPaginate());
    }

    @Test
    void getKeyName() {
        assertRefused(() -> link().getKeyName());
    }

    @Test
    void getQualifiedKeyName() {
        assertRefused(() -> link().getQualifiedKeyName());
    }

    @Test
    void getForeignKey() {
        assertRefused(() -> link().getForeignKey());
    }

    @Test
    void modelKeysOfModel() {
        assertRefused(() -> ModelKeys.of(link()));
    }

    @Test
    void factoryCreate() {
        assertRefused(() -> factory().create());
    }

    @Test
    void factoryMakeOne() {
        assertRefused(() -> factory().make());
    }

    @Test
    void factoryRawReturnsTheRowWithoutReadingTheKey() {
        assertEquals(row("note", "x"), factory().raw());
        assertTrue(fake.calls.isEmpty());
    }

    private Factory<Link> factory() {
        return Factory.of(Link.QUERY.on(fake.db), () -> row("note", "x"));
    }

    @Test
    void hasManyWithExplicitColumnsBuildsAndRuns() {
        Link link = link();
        link.forceFill(row("a", 5L, "b", 6L));

        link.items().getResults();

        assertEquals(1, fake.calls.size());
        assertTrue(fake.last().sql().contains("\"items\""), fake.last().sql());
        assertEquals(Collections.singletonList(5L), fake.last().bindings());
    }

    @Test
    void eagerLoadOnCompositeParentBindsKeys() {
        fake.returns("select * from \"links\"", row("a", 1L, "b", 2L));

        Link.QUERY.on(fake.db).with("items").get();

        assertEquals(2, fake.calls.size(), fake.calls.toString());
        FakeDb.Call eager = fake.last();
        assertTrue(eager.sql().contains("\"items\".\"link_a\""), eager.sql());
        assertEquals(Collections.singletonList(1L), eager.bindings());
        assertFalse(eager.sql().matches(".*\\d.*"), eager.sql());
    }
}
