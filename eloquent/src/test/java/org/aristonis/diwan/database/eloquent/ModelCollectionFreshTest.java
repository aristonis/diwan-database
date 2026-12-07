package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.aristonis.diwan.database.eloquent.ScopeFixtures.Post;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** ModelCollection.fresh(): reloads every model unscoped, so trashed and out-of-scope rows stay. */
class ModelCollectionFreshTest {

    private ScopeFixtures fixtures;

    @BeforeEach
    void open() throws SQLException {
        fixtures = ScopeFixtures.open();
        fixtures.seed();
    }

    @AfterEach
    void close() throws SQLException {
        ScopeFixtures.clearScopes();
        fixtures.close();
    }

    private static List<Long> keysOf(Iterable<Post> posts) {
        List<Long> keys = new ArrayList<>();
        for (Post post : posts) {
            keys.add(Long.parseLong(String.valueOf(post.getKey())));
        }
        return keys;
    }

    @Test
    void freshKeepsTrashedModels() {
        ModelCollection<Post> loaded = fixtures.posts().query().withTrashed().whereKey(Arrays.asList(1, 4)).get();

        ModelCollection<Post> fresh = loaded.fresh();

        assertEquals(Arrays.asList(1L, 4L), keysOf(fresh));
        assertTrue(fresh.get(1).trashed());
    }

    @Test
    void freshKeepsModelsOutsideTheTenantScope() {
        ModelCollection<Post> loaded = fixtures.posts().query().withoutGlobalScopes()
                .whereKey(Arrays.asList(1, 5)).get();

        ModelCollection<Post> fresh = loaded.fresh();

        assertEquals(Arrays.asList(1L, 5L), keysOf(fresh));
        assertEquals("Post 5", fresh.get(1).getAttribute("title"));
    }

    @Test
    void freshReloadsEachRowFromTheDatabase() {
        ModelCollection<Post> loaded = fixtures.posts().query().whereKey(1).get();
        fixtures.real.statement("update posts set title = 'Changed' where id = 1");

        ModelCollection<Post> fresh = loaded.fresh();

        assertEquals("Changed", fresh.get(0).getAttribute("title"));
        assertEquals("Post 1", loaded.get(0).getAttribute("title"));
    }

    @Test
    void freshDropsRowsDeletedSinceTheLoad() {
        ModelCollection<Post> loaded = fixtures.posts().query().withoutGlobalScopes()
                .whereKey(Arrays.asList(1, 5)).get();
        fixtures.real.statement("delete from posts where id = 5");

        ModelCollection<Post> fresh = loaded.fresh();

        assertEquals(Collections.singletonList(1L), keysOf(fresh));
        assertFalse(fresh.contains(loaded.get(1)));
    }

    @Test
    void freshOfAnEmptyCollectionIsTheSameCollection() {
        ModelCollection<Post> none = fixtures.posts().query().whereKey(999).get();

        assertSame(none, none.fresh());
    }

    @Test
    void freshKeepsTheCollectionOrderWhenItDiffersFromTheDatabaseOrder() {
        ModelCollection<Post> loaded = fixtures.posts().query().withTrashed().whereKey(Arrays.asList(1, 3, 4)).get();
        ModelCollection<Post> reversed = new ModelCollection<>(reversedModels(loaded), fixtures.posts());

        ModelCollection<Post> fresh = reversed.fresh();

        assertEquals(Arrays.asList(4L, 3L, 1L), keysOf(fresh));
    }

    @Test
    void freshMatchesAKeyHeldAsNumericTextToTheReloadedRow() {
        ModelCollection<Post> loaded = fixtures.posts().query().whereKey(2).get();
        loaded.get(0).setAttribute("id", "2");

        ModelCollection<Post> fresh = loaded.fresh();

        assertEquals(Collections.singletonList(2L), keysOf(fresh));
        assertEquals("Post 2", fresh.get(0).getAttribute("title"));
    }

    @Test
    void freshDropsAModelThatWasNeverSaved() {
        ModelCollection<Post> loaded = fixtures.posts().query().whereKey(1).get();
        Post unsaved = fixtures.posts().newModel();
        unsaved.setAttribute("id", 5);
        ModelCollection<Post> mixed = new ModelCollection<>(Arrays.asList(loaded.get(0), unsaved), fixtures.posts());

        ModelCollection<Post> fresh = mixed.fresh();

        assertEquals(Collections.singletonList(1L), keysOf(fresh));
    }

    private static List<Post> reversedModels(Iterable<Post> posts) {
        List<Post> reversed = new ArrayList<>();
        for (Post post : posts) {
            reversed.add(0, post);
        }
        return reversed;
    }

    @Nested
    class FreshOnCompositeKeys {

        private SqliteModelDb database;
        private ModelQuery<CompositeKeyLooseMatchTest.Price> prices;

        @BeforeEach
        void openPrices() throws SQLException {
            database = SqliteModelDb.open();
            database.sql("create table prices (product_id integer, level_id integer, price integer,"
                    + " primary key (product_id, level_id))");
            database.sql("insert into prices (product_id, level_id, price) values (7, 3, 25)");
            database.sql("insert into prices (product_id, level_id, price) values (7, 1, 10)");
            database.sql("insert into prices (product_id, level_id, price) values (8, 3, 40)");
            prices = CompositeKeyLooseMatchTest.Price.QUERY.on(database.db);
        }

        @AfterEach
        void closePrices() throws SQLException {
            database.close();
        }

        private ModelCollection<CompositeKeyLooseMatchTest.Price> inOrder(Object... keys) {
            ModelCollection<CompositeKeyLooseMatchTest.Price> all = prices.query().get();
            List<CompositeKeyLooseMatchTest.Price> models = new ArrayList<>();
            for (int i = 0; i < keys.length; i += 2) {
                models.add(all.find(CompositeKey.of(keys[i], keys[i + 1])).get());
            }
            return new ModelCollection<>(models, prices);
        }

        @Test
        void freshKeepsTheCollectionOrderOfCompositeKeys() {
            ModelCollection<CompositeKeyLooseMatchTest.Price> ordered = inOrder(8, 3, 7, 3, 7, 1);

            ModelCollection<CompositeKeyLooseMatchTest.Price> fresh = ordered.fresh();

            assertEquals(Arrays.asList(CompositeKey.of(8L, 3L), CompositeKey.of(7L, 3L), CompositeKey.of(7L, 1L)),
                    fresh.modelKeys());
        }

        @Test
        void freshReloadsChangedCompositeKeyValues() throws SQLException {
            ModelCollection<CompositeKeyLooseMatchTest.Price> ordered = inOrder(7, 3, 8, 3);
            database.sql("update prices set price = 99 where product_id = 8 and level_id = 3");

            ModelCollection<CompositeKeyLooseMatchTest.Price> fresh = ordered.fresh();

            assertEquals("99", String.valueOf(fresh.get(1).getAttribute("price")));
            assertEquals("25", String.valueOf(fresh.get(0).getAttribute("price")));
        }

        @Test
        void freshDropsCompositeKeyRowsDeletedSinceTheLoad() throws SQLException {
            ModelCollection<CompositeKeyLooseMatchTest.Price> ordered = inOrder(8, 3, 7, 1);
            database.sql("delete from prices where product_id = 7 and level_id = 1");

            ModelCollection<CompositeKeyLooseMatchTest.Price> fresh = ordered.fresh();

            assertEquals(Collections.singletonList(CompositeKey.of(8L, 3L)), fresh.modelKeys());
        }
    }
}
