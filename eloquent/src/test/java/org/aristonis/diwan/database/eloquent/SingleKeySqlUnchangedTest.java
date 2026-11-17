package org.aristonis.diwan.database.eloquent;

import static org.aristonis.diwan.database.eloquent.FakeDb.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.aristonis.diwan.database.query.Cursor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The SQL and bindings of a single-key model's paging and aggregate loads, written out in full. */
class SingleKeySqlUnchangedTest {

    private static final String PAGE_ONE = "select * from \"posts\" where \"id\" is not null"
            + " order by \"id\" asc limit 2";
    private static final String PAGE_TWO = "select * from \"posts\" where \"id\" > ? order by \"id\" asc limit 2";
    private static final int PAGE_SIZE = 2;

    /** A single-key model with one relation. */
    static final class Post extends Model {
        static final ModelQuery<Post> QUERY = ModelQuery.of(Post.class, Post::new);

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Post.class).add("comments", Post::comments);
        }

        public HasMany<Comment> comments() {
            return hasMany(Comment.class, "post_id", "id");
        }
    }

    /** A related single-key model. */
    static final class Comment extends Model {
        static final ModelQuery<Comment> QUERY = ModelQuery.of(Comment.class, Comment::new);
    }

    private FakeDb fake;

    @BeforeEach
    void open() {
        fake = new FakeDb();
        fake.returns(PAGE_ONE, row("id", 1L), row("id", 2L));
        fake.returns(PAGE_TWO, row("id", 3L));
    }

    private void assertTwoPages() {
        assertEquals(Arrays.asList(PAGE_ONE, PAGE_TWO), fake.sql());
        assertTrue(fake.calls.get(0).bindings().isEmpty());
        assertEquals(Collections.<Object>singletonList(2L), fake.calls.get(1).bindings());
    }

    @Test
    void chunkByIdWritesNotNullThenGreaterThanTheLastKey() {
        Post.QUERY.on(fake.db).query().chunkById(PAGE_SIZE, chunk -> true);

        assertTwoPages();
    }

    @Test
    void chunkByIdWithNamedKeyColumnEqualsTheNoColumnForm() {
        Post.QUERY.on(fake.db).query().chunkById(PAGE_SIZE, chunk -> true, "id", "id");

        assertTwoPages();
    }

    @Test
    void lazyByIdWritesNotNullThenGreaterThanTheLastKey() {
        int seen = 0;
        for (Post post : Post.QUERY.on(fake.db).query().lazyById(PAGE_SIZE)) {
            seen += post.getKey() == null ? 0 : 1;
        }

        assertEquals(3, seen);
        assertTwoPages();
    }

    @Test
    void cursorPaginateFirstPageAndCursorPageKeepTheSingleKeyForm() {
        Cursor cursor = new Cursor(Collections.singletonMap("posts.id", 2L), true);

        Post.QUERY.on(fake.db).query().cursorPaginate(PAGE_SIZE);
        Post.QUERY.on(fake.db).query().cursorPaginate(PAGE_SIZE, cursor);

        assertEquals(Arrays.asList(
                "select * from \"posts\" order by \"posts\".\"id\" asc limit 3",
                "select * from \"posts\" where (\"posts\".\"id\" > ?) order by \"posts\".\"id\" asc limit 3"),
                fake.sql());
        assertEquals(Collections.<Object>singletonList(2L), fake.last().bindings());
    }

    @Test
    void loadCountOfIntegerKeysFiltersWithInlineIntegers() {
        List<Post> posts = Arrays.asList(post(1L), post(2L));

        new ModelCollection<>(posts, Post.QUERY).loadCount("comments");

        assertEquals(1, fake.calls.size(), fake.calls.toString());
        String sql = fake.last().sql();
        assertTrue(sql.startsWith("select \"id\", (select count(*) from \"comments\" where"), sql);
        assertTrue(sql.endsWith(" from \"posts\" where \"posts\".\"id\" in (1, 2)"), sql);
        assertTrue(fake.last().bindings().isEmpty(), fake.last().bindings().toString());
    }

    private Post post(long id) {
        Post post = Post.QUERY.on(fake.db).newModel();
        post.forceFill(row("id", id));
        return post;
    }
}
