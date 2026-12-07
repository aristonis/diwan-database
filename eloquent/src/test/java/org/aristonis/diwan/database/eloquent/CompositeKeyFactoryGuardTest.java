package org.aristonis.diwan.database.eloquent;

import static org.aristonis.diwan.database.eloquent.FakeDb.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.aristonis.diwan.database.eloquent.exception.InvalidRelationException;
import org.aristonis.diwan.database.eloquent.factory.Factory;
import org.aristonis.diwan.database.eloquent.relations.BelongsTo;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** A factory refuses a composite-key model where it would bind one key value, before any insert. */
class CompositeKeyFactoryGuardTest {

    private static final long CREATED_AUTHOR_ID = 9L;
    private static final long GIVEN_AUTHOR_ID = 5L;

    /** A price keyed by product and level, with a has-many on the default key. */
    static final class ProductLevelPrice extends Model {
        static final ModelQuery<ProductLevelPrice> QUERY = ModelQuery.of(ProductLevelPrice.class,
                ProductLevelPrice::new);

        @Override
        protected String table() {
            return "product_level_prices";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }

        @Override
        protected List<String> guarded() {
            return Collections.emptyList();
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(ProductLevelPrice.class).add("notes", ProductLevelPrice::notes);
        }

        public HasMany<Note> notes() {
            return hasMany(Note.class);
        }
    }

    /** A single-key model with no timestamps. */
    abstract static class Plain extends Model {
        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected List<String> guarded() {
            return Collections.emptyList();
        }
    }

    /** A single-key note that belongs to a composite-key price on the default key. */
    static final class Note extends Plain {
        static final ModelQuery<Note> QUERY = ModelQuery.of(Note.class, Note::new);

        @Override
        protected String table() {
            return "notes";
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Note.class).add("price", Note::price);
        }

        public BelongsTo<ProductLevelPrice> price() {
            return belongsTo(ProductLevelPrice.class, "price_id");
        }
    }

    /** A single-key author. */
    static final class Author extends Plain {
        static final ModelQuery<Author> QUERY = ModelQuery.of(Author.class, Author::new);

        @Override
        protected String table() {
            return "authors";
        }
    }

    /** A single-key book with an author column and a belongs-to on it. */
    static final class Book extends Plain {
        static final ModelQuery<Book> QUERY = ModelQuery.of(Book.class, Book::new);

        @Override
        protected String table() {
            return "books";
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Book.class).add("author", Book::author);
        }

        public BelongsTo<Author> author() {
            return belongsTo(Author.class, "author_id");
        }
    }

    private FakeDb fake;

    @BeforeEach
    void open() {
        fake = new FakeDb();
    }

    private Factory<ProductLevelPrice> prices() {
        return Factory.of(ProductLevelPrice.QUERY.on(fake.db),
                () -> row("product_id", 7, "level_id", 3, "price", 10));
    }

    private Factory<Note> notes() {
        return Factory.of(Note.QUERY.on(fake.db), () -> row("body", "text"));
    }

    private Factory<Book> books(Object author) {
        return Factory.of(Book.QUERY.on(fake.db), () -> row("author_id", author, "title", "t"));
    }

    private Factory<Author> authors() {
        return Factory.of(Author.QUERY.on(fake.db), () -> row("name", "n"));
    }

    private Factory<Book> booksWith(Object... pairs) {
        return Factory.of(Book.QUERY.on(fake.db), () -> row(pairs));
    }

    private Author savedAuthor() {
        return Author.QUERY.on(fake.db).hydrate(Collections.singletonList(row("id", GIVEN_AUTHOR_ID))).get(0);
    }

    private static List<Long> boundLongs(FakeDb.Call call) {
        List<Long> found = new ArrayList<>();
        for (Object value : call.bindings()) {
            if (value instanceof Number) {
                found.add(((Number) value).longValue());
            }
        }
        return found;
    }

    private List<FakeDb.Call> inserts() {
        List<FakeDb.Call> found = new ArrayList<>();
        for (FakeDb.Call call : fake.calls) {
            if (call.method().equals("insert")) {
                found.add(call);
            }
        }
        return found;
    }

    // A relation refusal arrives wrapped by the relation check, with the composite refusal as cause.
    private void assertRefused(Executable call) {
        Throwable refusal = assertThrows(IllegalStateException.class, call);
        while (refusal instanceof InvalidRelationException) {
            refusal = refusal.getCause();
        }

        assertTrue(refusal.getMessage().contains(ProductLevelPrice.class.getName()), refusal.getMessage());
        assertTrue(refusal.getMessage().contains("use getKeyNames()"), refusal.getMessage());
    }

    @Test
    void compositeModelAttributeIsRefused() {
        ProductLevelPrice price = ProductLevelPrice.QUERY.on(fake.db).newModel();

        assertRefused(() -> books(price).create());

        assertTrue(inserts().isEmpty());
    }

    @Test
    void recycledCompositeModelIsRefused() {
        ProductLevelPrice price = ProductLevelPrice.QUERY.on(fake.db)
                .hydrate(Collections.singletonList(row("product_id", 7, "level_id", 3))).get(0);
        Factory<Book> book = books(prices()).recycle(price);

        assertRefused(book::create);

        assertTrue(inserts().isEmpty());
    }

    @Test
    void nestedCompositeFactoryIsRefusedBeforeAnInsert() {
        assertRefused(() -> books(prices()).create());

        assertTrue(inserts().isEmpty());
    }

    @Test
    void forAcrossDefaultKeyRelationIsRefusedWithZeroQueries() {
        assertRefused(() -> notes().forParent(prices(), "price").create());

        assertTrue(fake.calls.isEmpty(), fake.calls.toString());
    }

    @Test
    void hasAcrossDefaultKeyRelationIsRefusedWithZeroQueries() {
        assertRefused(() -> prices().has(notes(), "notes").create());

        assertTrue(fake.calls.isEmpty(), fake.calls.toString());
    }

    @Test
    void singleKeyFactoryStillBindsModelAndFactoryAttributes() {
        Author given = Author.QUERY.on(fake.db).newModel();
        given.setAttribute("id", GIVEN_AUTHOR_ID);
        books(given).create();
        // The book insert above takes the next id too, so the created author's id is set after it.
        fake.nextId(CREATED_AUTHOR_ID);
        books(Factory.of(Author.QUERY.on(fake.db), () -> row("name", "n"))).create();

        List<FakeDb.Call> inserts = inserts();
        assertEquals(3, inserts.size());
        assertTrue(inserts.get(0).sql().contains("\"books\""), inserts.get(0).sql());
        assertTrue(boundLongs(inserts.get(0)).contains(GIVEN_AUTHOR_ID), inserts.get(0).bindings().toString());
        assertTrue(inserts.get(1).sql().contains("\"authors\""), inserts.get(1).sql());
        assertTrue(inserts.get(2).sql().contains("\"books\""), inserts.get(2).sql());
        assertTrue(boundLongs(inserts.get(2)).contains(CREATED_AUTHOR_ID), inserts.get(2).bindings().toString());
        assertFalse(inserts.get(2).bindings().isEmpty());
    }

    @Test
    void compositeNestedFactoryAfterSingleKeyNestedFactoryIsRefusedBeforeAnInsert() {
        Factory<Book> book = booksWith("author_id", authors(), "price_id", prices());

        assertRefused(book::create);

        assertTrue(inserts().isEmpty(), inserts().toString());
    }

    @Test
    void compositeModelAfterSingleKeyNestedFactoryIsRefusedBeforeAnInsert() {
        ProductLevelPrice price = ProductLevelPrice.QUERY.on(fake.db).newModel();
        Factory<Book> book = booksWith("author_id", authors(), "price_id", price);

        assertRefused(book::create);

        assertTrue(inserts().isEmpty(), inserts().toString());
    }

    @Test
    void stateAddingCompositeNestedFactoryAfterSingleKeyNestedFactoryIsRefusedBeforeAnInsert() {
        Factory<Book> book = booksWith("author_id", authors()).state(row("price_id", prices()));

        assertRefused(book::create);

        assertTrue(inserts().isEmpty(), inserts().toString());
    }

    @Test
    void compositeNestedFactoryOverwrittenByForParentModelIsNotRefused() {
        Book created = booksWith("author_id", prices()).forParent(savedAuthor(), "author").create();

        List<FakeDb.Call> inserts = inserts();
        assertEquals(1, inserts.size());
        assertTrue(inserts.get(0).sql().contains("\"books\""), inserts.get(0).sql());
        assertTrue(boundLongs(inserts.get(0)).contains(GIVEN_AUTHOR_ID), inserts.get(0).bindings().toString());
        assertEquals(GIVEN_AUTHOR_ID, ((Number) created.getAttribute("author_id")).longValue());
    }

    @Test
    void compositeNestedFactoryOverwrittenByStateIsNotRefused() {
        books(prices()).set("author_id", GIVEN_AUTHOR_ID).create();

        List<FakeDb.Call> inserts = inserts();
        assertEquals(1, inserts.size());
        assertTrue(inserts.get(0).sql().contains("\"books\""), inserts.get(0).sql());
        assertTrue(boundLongs(inserts.get(0)).contains(GIVEN_AUTHOR_ID), inserts.get(0).bindings().toString());
    }

    // The forParent parent is created while the attributes are built, before the nested values are
    // checked, so its row stays.
    @Test
    void parentFactoryRowIsInsertedWhenAnotherKeyHoldsACompositeNestedFactory() {
        Factory<Book> book = booksWith("author_id", 0, "price_id", prices()).forParent(authors(), "author");

        assertRefused(book::create);

        List<FakeDb.Call> inserts = inserts();
        assertEquals(1, inserts.size());
        assertTrue(inserts.get(0).sql().contains("\"authors\""), inserts.get(0).sql());
    }

    // The check looks one level down only: a composite factory two levels down is refused when its
    // parent factory is built, after an earlier sibling's row was inserted.
    @Test
    void compositeFactoryOneLevelDeeperKeepsTheEarlierSiblingRow() {
        Factory<Book> inner = booksWith("author_id", prices());
        Factory<Book> book = booksWith("author_id", authors(), "editor_id", inner);

        assertRefused(book::create);

        List<FakeDb.Call> inserts = inserts();
        assertEquals(1, inserts.size());
        assertTrue(inserts.get(0).sql().contains("\"authors\""), inserts.get(0).sql());
    }

    @Test
    void excludedCompositeNestedFactoryBecomesNullWithoutRefusal() {
        Book created = books(prices()).withoutParents().create();

        List<FakeDb.Call> inserts = inserts();
        assertEquals(1, inserts.size());
        assertTrue(inserts.get(0).sql().contains("\"books\""), inserts.get(0).sql());
        assertNull(created.getAttribute("author_id"));
    }

    // No transaction: rows built before the refused one stay.
    @Test
    void compositeNestedFactoryAtALaterPositionKeepsTheEarlierRows() {
        Factory<Book> book = booksWith("author_id", 1, "title", "t").count(3)
                .sequence(row("author_id", 1), row("author_id", 2), row("author_id", prices()));

        assertRefused(book::createMany);

        List<FakeDb.Call> inserts = inserts();
        assertEquals(2, inserts.size());
        assertTrue(inserts.get(0).sql().contains("\"books\""), inserts.get(0).sql());
        assertTrue(inserts.get(1).sql().contains("\"books\""), inserts.get(1).sql());
    }

    @Test
    void insertRefusesCompositeNestedFactoryAfterSingleKeyNestedFactoryBeforeAnInsert() {
        Factory<Book> book = booksWith("author_id", authors(), "price_id", prices());

        assertRefused(book::insert);

        assertTrue(inserts().isEmpty(), inserts().toString());
    }

    @Test
    void rawKeepsTheDatabaseFreeErrorForTwoNestedFactories() {
        Factory<Book> book = booksWith("author_id", authors(), "price_id", prices());

        IllegalStateException error = assertThrows(IllegalStateException.class, book::raw);

        assertTrue(error.getMessage().contains("use make() or create()"), error.getMessage());
        assertTrue(fake.calls.isEmpty(), fake.calls.toString());
    }

    // The up-front check meets the composite model before the loop reaches the nested factory, so the
    // composite refusal comes before the database-free error.
    @Test
    void rawRefusesCompositeModelAfterNestedFactoryWithTheCompositeError() {
        ProductLevelPrice price = ProductLevelPrice.QUERY.on(fake.db).newModel();
        Factory<Book> book = booksWith("author_id", authors(), "price_id", price);

        assertRefused(book::raw);

        assertTrue(fake.calls.isEmpty(), fake.calls.toString());
    }
}
