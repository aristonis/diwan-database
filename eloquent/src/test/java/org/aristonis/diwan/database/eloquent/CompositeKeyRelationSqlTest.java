package org.aristonis.diwan.database.eloquent;

import static org.aristonis.diwan.database.eloquent.FakeDb.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.PriceNote;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.ProductLevel;
import org.aristonis.diwan.database.eloquent.CompositeRelationModels.TreeNode;
import org.aristonis.diwan.database.eloquent.relations.BelongsTo;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The SQL and bindings of composite-key and single-key relation loads on the SQLite grammar. */
class CompositeKeyRelationSqlTest {

    private static final String BOUND = " = ?";
    private static final String AND = " and ";
    private static final String NOT_NULL = " is not null";
    private static final String SELECT_ALL = "select * from ";

    private static final String NOTES = "\"price_notes\"";
    private static final String NOTE_PRODUCT = NOTES + ".\"product_id\"";
    private static final String NOTE_LEVEL = NOTES + ".\"level_id\"";
    private static final String LEVELS = "\"product_levels\"";
    private static final String LEVEL_PRODUCT = LEVELS + ".\"product_id\"";
    private static final String LEVEL_LEVEL = LEVELS + ".\"level_id\"";
    private static final String NOTE_PAIR = "(" + NOTE_PRODUCT + BOUND + AND + NOTE_LEVEL + BOUND + ")";
    private static final String LEVEL_PAIR = "(" + LEVEL_PRODUCT + BOUND + AND + LEVEL_LEVEL + BOUND + ")";
    private static final String NOTE_LAZY_WHERE = NOTE_PRODUCT + BOUND + AND + NOTE_LEVEL + BOUND + AND
            + NOTE_PRODUCT + NOT_NULL + AND + NOTE_LEVEL + NOT_NULL;
    private static final String LEVEL_LAZY_WHERE = LEVEL_PRODUCT + BOUND + AND + LEVEL_LEVEL + BOUND + AND
            + LEVEL_PRODUCT + NOT_NULL + AND + LEVEL_LEVEL + NOT_NULL;

    private static final String TREE = "\"tree_nodes\"";
    private static final String TREE_ALIAS = "\"laravel_reserved_0\"";

    private static final String BOOKS = "\"books\"";
    private static final String BOOK_AUTHOR = BOOKS + ".\"author_id\"";
    private static final String AUTHORS = "\"authors\"";
    private static final String AUTHOR_ID = AUTHORS + ".\"id\"";

    /** An author with a single integer key and a books relation on one column. */
    static final class Author extends Model {
        static final ModelQuery<Author> QUERY = ModelQuery.of(Author.class, Author::new);

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Author.class).add("books", Author::books);
        }

        /** The books written by this author. */
        public HasMany<Book> books() {
            return hasMany(Book.class, "author_id");
        }
    }

    /** A book with a single integer key and one column pointing at its author. */
    static final class Book extends Model {
        static final ModelQuery<Book> QUERY = ModelQuery.of(Book.class, Book::new);

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Book.class).add("author", Book::author);
        }

        /** The author of this book. */
        public BelongsTo<Author> author() {
            return belongsTo(Author.class, "author_id");
        }
    }

    private FakeDb fake;

    @BeforeEach
    void open() {
        fake = new FakeDb();
    }

    private ProductLevel level(int product, int level) {
        ProductLevel model = ProductLevel.QUERY.on(fake.db).newModel();
        model.forceFill(row("product_id", product, "level_id", level));
        return model;
    }

    private PriceNote note(int product, int level) {
        PriceNote model = PriceNote.QUERY.on(fake.db).newModel();
        model.forceFill(row("product_id", product, "level_id", level));
        return model;
    }

    private Author author(long id) {
        Author model = Author.QUERY.on(fake.db).newModel();
        model.forceFill(row("id", id));
        return model;
    }

    private Book book(long authorId) {
        Book model = Book.QUERY.on(fake.db).newModel();
        model.forceFill(row("author_id", authorId));
        return model;
    }

    @Test
    void lazyHasManyFiltersOnBothKeyColumnsAndSkipsNullParts() {
        ProductLevel level = level(7, 3);

        level.notes().getResults();

        assertEquals(Collections.singletonList(SELECT_ALL + NOTES + " where " + NOTE_LAZY_WHERE), fake.sql());
        assertEquals(Arrays.<Object>asList(7, 3), fake.last().bindings());
    }

    @Test
    void lazyBelongsToFiltersOnBothOwnerColumnsWithLimitOne() {
        PriceNote note = note(7, 3);

        note.price().getResults();

        assertEquals(Collections.singletonList(SELECT_ALL + LEVELS + " where " + LEVEL_LAZY_WHERE + " limit 1"),
                fake.sql());
        assertEquals(Arrays.<Object>asList(7, 3), fake.last().bindings());
    }

    @Test
    void eagerHasManyOrsOneKeyPairPerParentAndBindsEveryKey() {
        fake.returns(SELECT_ALL + LEVELS, row("product_id", 7, "level_id", 3),
                row("product_id", 8, "level_id", 4));

        ProductLevel.QUERY.on(fake.db).with("notes").get();

        assertEquals(2, fake.calls.size(), fake.calls.toString());
        assertEquals(SELECT_ALL + NOTES + " where (" + NOTE_PAIR + " or " + NOTE_PAIR + ")", fake.sql().get(1));
        assertEquals(Arrays.<Object>asList(7, 3, 8, 4), fake.last().bindings());
    }

    @Test
    void eagerBelongsToOrsOneKeyPairPerNoteAndBindsEveryKey() {
        fake.returns(SELECT_ALL + NOTES, row("id", 1L, "product_id", 7, "level_id", 3, "note", "a"),
                row("id", 2L, "product_id", 8, "level_id", 4, "note", "b"));

        PriceNote.QUERY.on(fake.db).with("price").get();

        assertEquals(2, fake.calls.size(), fake.calls.toString());
        assertEquals(SELECT_ALL + LEVELS + " where (" + LEVEL_PAIR + " or " + LEVEL_PAIR + ")", fake.sql().get(1));
        assertEquals(Arrays.<Object>asList(7, 3, 8, 4), fake.last().bindings());
    }

    @Test
    void hasExistenceComparesEachKeyColumnPairWithoutBindings() {
        String sql = ProductLevel.QUERY.on(fake.db).query().has("notes").toSql();

        assertEquals(SELECT_ALL + LEVELS + " where exists (select * from " + NOTES + " where " + LEVEL_PRODUCT
                + " = " + NOTE_PRODUCT + AND + LEVEL_LEVEL + " = " + NOTE_LEVEL + ")", sql);
        assertTrue(ProductLevel.QUERY.on(fake.db).query().has("notes").getBindings().isEmpty());
    }

    @Test
    void whereHasWithEmptyConstraintMatchesHasExistence() {
        String sql = ProductLevel.QUERY.on(fake.db).query().whereHas("notes", q -> { }).toSql();

        assertEquals(SELECT_ALL + LEVELS + " where exists (select * from " + NOTES + " where " + LEVEL_PRODUCT
                + " = " + NOTE_PRODUCT + AND + LEVEL_LEVEL + " = " + NOTE_LEVEL + ")", sql);
    }

    @Test
    void withCountUsesACountSubqueryOnEveryKeyColumn() {
        String sql = ProductLevel.QUERY.on(fake.db).query().withCount("notes").toSql();

        assertEquals("select " + LEVELS + ".*, (select count(*) from " + NOTES + " where " + LEVEL_PRODUCT + " = "
                + NOTE_PRODUCT + AND + LEVEL_LEVEL + " = " + NOTE_LEVEL + ") as \"notes_count\" from " + LEVELS,
                sql);
    }

    @Test
    void selfRelationExistenceAliasesTheSubqueryTableAndUsesTheAliasInEveryPair() {
        String sql = TreeNode.QUERY.on(fake.db).query().whereHas("children", q -> { }).toSql();

        assertEquals(SELECT_ALL + TREE + " where exists (select * from " + TREE + " as " + TREE_ALIAS + " where "
                + TREE + ".\"tree_id\" = " + TREE_ALIAS + ".\"tree_id\" and " + TREE + ".\"node_id\" = "
                + TREE_ALIAS + ".\"parent_id\")", sql);
    }

    @Test
    void selfBelongsToExistenceAliasesTheOwnerTableInEveryPair() {
        String sql = TreeNode.QUERY.on(fake.db).query().has("parent").toSql();

        assertEquals(SELECT_ALL + TREE + " where exists (select * from " + TREE + " as " + TREE_ALIAS + " where "
                + TREE_ALIAS + ".\"tree_id\" = " + TREE + ".\"tree_id\" and " + TREE_ALIAS + ".\"node_id\" = "
                + TREE + ".\"parent_id\")", sql);
        assertTrue(TreeNode.QUERY.on(fake.db).query().has("parent").getBindings().isEmpty());
    }

    @Test
    void singleKeyLazyHasManyKeepsTheSingleColumnForm() {
        author(1L).books().getResults();

        assertEquals(Collections.singletonList(SELECT_ALL + BOOKS + " where " + BOOK_AUTHOR + BOUND + AND
                + BOOK_AUTHOR + NOT_NULL), fake.sql());
        assertEquals(Collections.singletonList(1L), fake.last().bindings());
    }

    @Test
    void singleKeyLazyBelongsToKeepsTheSingleColumnFormWithLimitOne() {
        book(1L).author().getResults();

        assertEquals(Collections.singletonList(SELECT_ALL + AUTHORS + " where " + AUTHOR_ID + BOUND + " limit 1"),
                fake.sql());
        assertEquals(Collections.singletonList(1L), fake.last().bindings());
    }

    @Test
    void singleKeyEagerHasManyInlinesIntegerKeys() {
        fake.returns(SELECT_ALL + AUTHORS, row("id", 1L), row("id", 2L));

        Author.QUERY.on(fake.db).with("books").get();

        assertEquals(2, fake.calls.size(), fake.calls.toString());
        assertEquals(SELECT_ALL + BOOKS + " where " + BOOK_AUTHOR + " in (1, 2)", fake.sql().get(1));
        assertTrue(fake.last().bindings().isEmpty(), fake.last().bindings().toString());
    }

    @Test
    void singleKeyEagerBelongsToInlinesIntegerKeys() {
        fake.returns(SELECT_ALL + BOOKS, row("id", 1L, "author_id", 1L), row("id", 2L, "author_id", 2L));

        Book.QUERY.on(fake.db).with("author").get();

        assertEquals(2, fake.calls.size(), fake.calls.toString());
        assertEquals(SELECT_ALL + AUTHORS + " where " + AUTHOR_ID + " in (1, 2)", fake.sql().get(1));
        assertTrue(fake.last().bindings().isEmpty(), fake.last().bindings().toString());
    }

    @Test
    void singleKeyHasExistenceComparesOneColumnPair() {
        String sql = Author.QUERY.on(fake.db).query().has("books").toSql();

        assertEquals(SELECT_ALL + AUTHORS + " where exists (select * from " + BOOKS + " where " + AUTHOR_ID + " = "
                + BOOK_AUTHOR + ")", sql);
        assertEquals(Collections.emptyList(), fake.calls);
    }

    @Test
    void lazyHasManyFromAFreshParentWithNoKeysReturnsAnEmptyListWithoutQuery() {
        ProductLevel unsaved = ProductLevel.QUERY.on(fake.db).newModel();

        assertTrue(unsaved.notes().getResults().isEmpty());
        assertTrue(fake.calls.isEmpty(), fake.calls.toString());
    }
}
