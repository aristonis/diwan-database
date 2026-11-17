package org.aristonis.diwan.database.eloquent;

import static org.aristonis.diwan.database.eloquent.FakeDb.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A key column with no value in the last row of a page stops the keyset paging with a clear message. */
class CompositeKeyNullPartTest {

    private static final String PAGE_ONE = "select * from \"product_level_prices\""
            + " where \"product_id\" is not null and \"level_id\" is not null"
            + " order by \"product_id\" asc, \"level_id\" asc limit 2";
    private static final String SINGLE_PAGE_ONE = "select * from \"posts\" where \"id\" is not null"
            + " order by \"id\" asc limit 2";
    private static final int PAGE_SIZE = 2;

    /** A model whose key is the product and level columns. */
    static final class ProductLevelPrice extends Model {
        static final ModelQuery<ProductLevelPrice> QUERY =
                ModelQuery.of(ProductLevelPrice.class, ProductLevelPrice::new);

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }
    }

    /** A single-key model. */
    static final class Post extends Model {
        static final ModelQuery<Post> QUERY = ModelQuery.of(Post.class, Post::new);
    }

    private FakeDb fake;

    @BeforeEach
    void open() {
        fake = new FakeDb();
    }

    private static String levelMessage() {
        return "The chunkById operation on [product_level_prices] was aborted because the [level_id] column"
                + " is not present in the query result.";
    }

    @Test
    void chunkByIdThrowsWhenLastRowHasNullLevelId() {
        fake.returns(PAGE_ONE, row("product_id", 1, "level_id", 1), row("product_id", 1, "level_id", null));

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> ProductLevelPrice.QUERY.on(fake.db).query().chunkById(PAGE_SIZE, chunk -> true));

        assertEquals(levelMessage(), thrown.getMessage());
        assertEquals(1, fake.calls.size(), fake.calls.toString());
    }

    @Test
    void lazyByIdThrowsFromIteratorOnNextPage() {
        fake.returns(PAGE_ONE, row("product_id", 1, "level_id", 1), row("product_id", 1, "level_id", null));
        Iterable<ProductLevelPrice> rows = ProductLevelPrice.QUERY.on(fake.db).query().lazyById(PAGE_SIZE);
        List<ProductLevelPrice> seen = new ArrayList<>();

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
            for (ProductLevelPrice price : rows) {
                seen.add(price);
            }
        });

        assertEquals(levelMessage().replace("chunkById", "lazyById"), thrown.getMessage());
        assertEquals(PAGE_SIZE, seen.size());
        assertEquals(1, fake.calls.size(), fake.calls.toString());
    }

    @Test
    void nullFirstColumnNamesFirstColumn() {
        fake.returns(PAGE_ONE, row("product_id", 1, "level_id", 1), row("product_id", null, "level_id", null));

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> ProductLevelPrice.QUERY.on(fake.db).query().chunkById(PAGE_SIZE, chunk -> true));

        assertEquals(levelMessage().replace("level_id", "product_id"), thrown.getMessage());
    }

    @Test
    void messageHoldsNoRowValue() {
        fake.returns(PAGE_ONE, row("product_id", 424242, "level_id", 1), row("product_id", 737373, "level_id", null));

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> ProductLevelPrice.QUERY.on(fake.db).query().chunkById(PAGE_SIZE, chunk -> true));

        assertFalse(thrown.getMessage().contains("424242"));
        assertFalse(thrown.getMessage().contains("737373"));
    }

    @Test
    void singleKeyNullIdMessageIsUnchanged() {
        fake.returns(SINGLE_PAGE_ONE, row("id", 1L), row("id", null));

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> Post.QUERY.on(fake.db).query().chunkById(PAGE_SIZE, chunk -> true));

        assertEquals("The chunkById operation was aborted because the [id] column is not present in the query"
                + " result.", thrown.getMessage());
    }
}
