package org.aristonis.diwan.database.eloquent;

import static org.aristonis.diwan.database.eloquent.FakeDb.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.eloquent.page.CursorModelPage;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.aristonis.diwan.database.pgsql.PostgresQuery;
import org.aristonis.diwan.database.query.Cursor;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.sqlite.SQLiteQuery;
import org.junit.jupiter.api.Test;

/** Cursor pages of a composite-key model: the qualified key orders and the nested keyset chain. */
class CompositeKeyCursorTest {

    private static final String LINKS = "select * from \"links\"";
    private static final String ASC_ORDER = " order by \"links\".\"a\" asc, \"links\".\"b\" asc limit 3";
    private static final String DESC_ORDER = " order by \"links\".\"a\" desc, \"links\".\"b\" desc limit 3";
    private static final String NEXT_WHERE =
            " where \"links\".\"a\" >= ? and (\"links\".\"a\" > ? or (\"links\".\"a\" = ? and (\"links\".\"b\" > ?)))";
    private static final String PREVIOUS_WHERE =
            " where \"links\".\"a\" <= ? and (\"links\".\"a\" < ? or (\"links\".\"a\" = ? and (\"links\".\"b\" < ?)))";
    private static final int PER_PAGE = 2;

    /** A model keyed by two columns, with a relation on an explicit column. */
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
    }

    /** A related single-key model. */
    static final class Item extends Model {
        static final ModelQuery<Item> QUERY = ModelQuery.of(Item.class, Item::new);
    }

    /** A single-key model. */
    static final class Post extends Model {
        static final ModelQuery<Post> QUERY = ModelQuery.of(Post.class, Post::new);
    }

    private static QueryFactory grammar(FakeDb fake, boolean isPostgres) {
        return isPostgres ? PostgresQuery.of(fake.connection) : SQLiteQuery.of(fake.connection);
    }

    private static Map<String, Object> parameters(Object a, Object b) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("links.a", a);
        parameters.put("links.b", b);
        return parameters;
    }

    @Test
    void firstPageOrdersByEveryQualifiedKeyColumn() {
        for (boolean isPostgres : new boolean[] {false, true}) {
            FakeDb fake = new FakeDb();

            Link.QUERY.on(grammar(fake, isPostgres)).query().cursorPaginate(PER_PAGE);

            assertEquals(1, fake.calls.size());
            assertEquals(LINKS + ASC_ORDER, fake.last().sql());
            assertTrue(fake.last().bindings().isEmpty());
        }
    }

    @Test
    void nextCursorHoldsOneParameterPerKeyColumn() {
        FakeDb fake = new FakeDb();
        fake.returns(LINKS + ASC_ORDER, row("a", 1L, "b", 1L), row("a", 1L, "b", 2L), row("a", 2L, "b", 1L));

        CursorModelPage<Link> page = Link.QUERY.on(fake.db).query().cursorPaginate(PER_PAGE);

        Cursor next = page.nextCursor().get();
        assertEquals(2, page.items().size());
        assertEquals(parameters(1L, 2L), next.parameters());
        assertEquals(Arrays.asList("links.a", "links.b"), Arrays.asList(next.parameters().keySet().toArray()));
        assertTrue(next.pointsToNextItems());
    }

    @Test
    void secondPageWritesNestedChainWithBindingsAAB() {
        for (boolean isPostgres : new boolean[] {false, true}) {
            FakeDb fake = new FakeDb();
            Cursor cursor = new Cursor(parameters(1L, 2L), true);

            Link.QUERY.on(grammar(fake, isPostgres)).query().cursorPaginate(PER_PAGE, cursor);

            assertEquals(LINKS + NEXT_WHERE + ASC_ORDER, fake.last().sql());
            assertEquals(Arrays.<Object>asList(1L, 1L, 1L, 2L), fake.last().bindings());
        }
    }

    @Test
    void previousCursorReadsTheReverseWithLessThan() {
        for (boolean isPostgres : new boolean[] {false, true}) {
            FakeDb fake = new FakeDb();
            fake.returns(LINKS + PREVIOUS_WHERE + DESC_ORDER, row("a", 1L, "b", 2L), row("a", 1L, "b", 1L));
            Cursor cursor = new Cursor(parameters(2L, 1L), false);

            CursorModelPage<Link> page = Link.QUERY.on(grammar(fake, isPostgres)).query()
                    .cursorPaginate(PER_PAGE, cursor);

            assertEquals(LINKS + PREVIOUS_WHERE + DESC_ORDER, fake.last().sql());
            assertEquals(Arrays.<Object>asList(2L, 2L, 2L, 1L), fake.last().bindings());
            assertEquals(Arrays.<Object>asList(1L, 2L), Arrays.<Object>asList(
                    page.items().get(0).getAttribute("b"), page.items().get(1).getAttribute("b")));
        }
    }

    @Test
    void ownOrderByIsKept() {
        for (boolean isPostgres : new boolean[] {false, true}) {
            FakeDb fake = new FakeDb();

            Link.QUERY.on(grammar(fake, isPostgres)).query().orderBy("b").cursorPaginate(PER_PAGE);

            assertEquals(LINKS + " order by \"b\" asc limit 3", fake.last().sql());
        }
    }

    @Test
    void ownOrderByWithACursorGetsNoLeadingBound() {
        FakeDb fake = new FakeDb();
        Cursor cursor = new Cursor(Collections.singletonMap("b", 2L), true);

        Link.QUERY.on(fake.db).query().orderBy("b").cursorPaginate(PER_PAGE, cursor);

        assertEquals(LINKS + " where (\"b\" > ?) order by \"b\" asc limit 3", fake.last().sql());
        assertEquals(Collections.<Object>singletonList(2L), fake.last().bindings());
    }

    @Test
    void eagerLoadsRunPerPage() {
        FakeDb fake = new FakeDb();
        fake.returns(LINKS + ASC_ORDER, row("a", 1L, "b", 1L), row("a", 2L, "b", 1L), row("a", 3L, "b", 1L));
        fake.returns(LINKS + NEXT_WHERE + ASC_ORDER, row("a", 3L, "b", 1L));

        CursorModelPage<Link> first = Link.QUERY.on(fake.db).with("items").cursorPaginate(PER_PAGE);
        Link.QUERY.on(fake.db).with("items").cursorPaginate(PER_PAGE, first.nextCursor().get());

        assertEquals(4, fake.calls.size(), fake.calls.toString());
        assertTrue(fake.calls.get(1).sql().contains("\"items\".\"link_a\""), fake.calls.get(1).sql());
        assertTrue(fake.calls.get(3).sql().contains("\"items\".\"link_a\""), fake.calls.get(3).sql());
    }

    @Test
    void singleKeyModelSqlIsUnchanged() {
        FakeDb fake = new FakeDb();
        Cursor cursor = new Cursor(Collections.singletonMap("posts.id", 2L), true);

        Post.QUERY.on(fake.db).query().cursorPaginate(PER_PAGE);
        Post.QUERY.on(fake.db).query().cursorPaginate(PER_PAGE, cursor);

        assertEquals(Arrays.asList(
                "select * from \"posts\" order by \"posts\".\"id\" asc limit 3",
                "select * from \"posts\" where (\"posts\".\"id\" > ?) order by \"posts\".\"id\" asc limit 3"),
                fake.sql());
        assertEquals(Collections.<Object>singletonList(2L), fake.last().bindings());
    }
}
