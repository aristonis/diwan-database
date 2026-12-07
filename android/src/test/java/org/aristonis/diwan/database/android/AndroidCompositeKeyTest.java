package org.aristonis.diwan.database.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.eloquent.CompositeKey;
import org.aristonis.diwan.database.eloquent.Model;
import org.aristonis.diwan.database.eloquent.ModelCollection;
import org.aristonis.diwan.database.eloquent.ModelQuery;
import org.aristonis.diwan.database.eloquent.page.CursorModelPage;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.aristonis.diwan.database.query.Cursor;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.sqlite.SQLiteQuery;
import org.aristonis.diwan.database.sqlite.SQLiteSchema;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Composite-key models over Android's SQLiteDatabase, under Robolectric. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AndroidCompositeKeyTest {

    /** A price keyed by product and level, without timestamps. */
    public static final class LevelPrice extends Model {
        static final ModelQuery<LevelPrice> QUERY = ModelQuery.of(LevelPrice.class, LevelPrice::new);

        @Override
        protected String table() {
            return "level_prices";
        }

        @Override
        protected List<String> compositeKey() {
            return List.of("product_id", "level_id");
        }

        @Override
        protected List<String> fillable() {
            return List.of("product_id", "level_id", "price");
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(LevelPrice.class).add("notes", LevelPrice::notes);
        }

        public HasMany<LevelNote> notes() {
            return hasMany(LevelNote.class, Arrays.asList("product_id", "level_id"),
                    Arrays.asList("product_id", "level_id"));
        }
    }

    /** A note attached to a level price by its product and level columns, without timestamps. */
    public static final class LevelNote extends Model {
        static final ModelQuery<LevelNote> QUERY = ModelQuery.of(LevelNote.class, LevelNote::new);

        @Override
        protected String table() {
            return "level_notes";
        }

        @Override
        protected List<String> fillable() {
            return List.of("product_id", "level_id", "note");
        }

        @Override
        protected boolean timestamps() {
            return false;
        }
    }

    /** A row keyed by three columns, without timestamps. */
    public static final class TriplePrice extends Model {
        static final ModelQuery<TriplePrice> QUERY = ModelQuery.of(TriplePrice.class, TriplePrice::new);

        @Override
        protected String table() {
            return "triple_prices";
        }

        @Override
        protected List<String> compositeKey() {
            return List.of("a_id", "b_id", "c_id");
        }

        @Override
        protected List<String> fillable() {
            return List.of("a_id", "b_id", "c_id", "price");
        }

        @Override
        protected boolean timestamps() {
            return false;
        }
    }

    private static final int TWO_COLUMN_KEYS = 450;
    private static final int THREE_COLUMN_KEYS = 300;

    private SQLiteDatabase database;
    private QueryFactory db;
    private ModelQuery<LevelPrice> prices;

    @Before
    public void open() {
        database = SQLiteDatabase.create(null);
        Connection connection = Connection.builder().name("android").driver(AndroidSqliteDriver.of(database)).build();
        db = SQLiteQuery.of(connection);
        SQLiteSchema.of(connection).create("level_prices", t -> {
            t.integer("product_id");
            t.integer("level_id");
            t.integer("price");
        });
        SQLiteSchema.of(connection).create("level_notes", t -> {
            t.id();
            t.integer("product_id");
            t.integer("level_id");
            t.string("note");
        });
        SQLiteSchema.of(connection).create("triple_prices", t -> {
            t.integer("a_id");
            t.integer("b_id");
            t.integer("c_id");
            t.integer("price");
        });
        prices = LevelPrice.QUERY.on(db);
    }

    @After
    public void closeDatabase() {
        database.close();
    }

    private static Map<String, Object> row(Object... pairs) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            row.put((String) pairs[i], pairs[i + 1]);
        }
        return row;
    }

    private void insertPrice(long productId, long levelId, long price) {
        prices.create(row("product_id", productId, "level_id", levelId, "price", price));
    }

    private void insertNote(long productId, long levelId, String note) {
        LevelNote.QUERY.on(db).create(row("product_id", productId, "level_id", levelId, "note", note));
    }

    @Test
    public void insertFindAndUpdateWithChangedKeyColumn() {
        insertPrice(1L, 2L, 10L);
        LevelPrice found = prices.findOrFail(CompositeKey.of(1L, 2L));
        assertEquals(Long.valueOf(10L), found.getLong("price"));

        found.setAttribute("level_id", 5L);

        assertTrue(found.save());
        assertFalse(prices.find(CompositeKey.of(1L, 2L)).isPresent());
        assertEquals(Long.valueOf(10L), prices.findOrFail(CompositeKey.of(1L, 5L)).getLong("price"));
    }

    @Test
    public void findManyOfThreeKeysRunsOrOfAnds() {
        insertPrice(1L, 1L, 10L);
        insertPrice(1L, 2L, 20L);
        insertPrice(2L, 2L, 30L);

        ModelCollection<LevelPrice> found = prices.findMany(
                List.of(CompositeKey.of(1L, 1L), CompositeKey.of(2L, 2L), CompositeKey.of(3L, 3L)));

        assertEquals(2, found.size());
        List<Object> keys = new ArrayList<>();
        for (LevelPrice price : found) {
            keys.add(price.getKey());
        }
        assertTrue(keys.contains(CompositeKey.of(1L, 1L)));
        assertTrue(keys.contains(CompositeKey.of(2L, 2L)));
        assertFalse(keys.contains(CompositeKey.of(1L, 2L)));
    }

    @Test
    public void deleteRemovesRow() {
        insertPrice(1L, 1L, 10L);
        insertPrice(1L, 2L, 20L);
        LevelPrice first = prices.findOrFail(CompositeKey.of(1L, 1L));

        assertTrue(first.delete());

        assertFalse(prices.find(CompositeKey.of(1L, 1L)).isPresent());
        assertTrue(prices.find(CompositeKey.of(1L, 2L)).isPresent());
    }

    @Test
    public void compositeKeyRoundTrip() {
        insertPrice(4L, 6L, 40L);

        CompositeKey key = (CompositeKey) prices.findOrFail(CompositeKey.of(4L, 6L)).getKey();

        assertEquals(CompositeKey.of(4L, 6L), key);
        assertEquals(CompositeKey.of(4L, 6L).hashCode(), key.hashCode());
        assertEquals(2, key.size());
        assertEquals(4L, key.get(0));
        assertEquals(6L, key.get(1));
        assertTrue(prices.find(key).isPresent());
    }

    @Test
    public void findManyOfFourHundredFiftyTwoColumnKeysReturnsEveryRowOnce() {
        List<CompositeKey> keys = new ArrayList<>();
        for (long i = 0; i < TWO_COLUMN_KEYS; i++) {
            insertPrice(i, i + 1, i);
            keys.add(CompositeKey.of(i, i + 1));
        }

        ModelCollection<LevelPrice> found = prices.findMany(keys);

        assertEquals(TWO_COLUMN_KEYS, found.size());
        Set<Object> distinct = new HashSet<>();
        for (LevelPrice price : found) {
            distinct.add(price.getKey());
        }
        assertEquals(TWO_COLUMN_KEYS, distinct.size());
    }

    @Test
    public void findManyOfThreeHundredThreeColumnKeysReturnsEveryRowOnce() {
        ModelQuery<TriplePrice> triples = TriplePrice.QUERY.on(db);
        List<CompositeKey> keys = new ArrayList<>();
        for (long i = 0; i < THREE_COLUMN_KEYS; i++) {
            triples.create(row("a_id", i, "b_id", i + 1, "c_id", i + 2, "price", i));
            keys.add(CompositeKey.of(i, i + 1, i + 2));
        }

        ModelCollection<TriplePrice> found = triples.findMany(keys);

        assertEquals(THREE_COLUMN_KEYS, found.size());
        Set<Object> distinct = new HashSet<>();
        for (TriplePrice row : found) {
            distinct.add(row.getKey());
        }
        assertEquals(THREE_COLUMN_KEYS, distinct.size());
    }

    @Test
    public void keysetPagingVisitsEveryRowOnceAndCursorWalksBack() {
        insertPrice(1L, 1L, 10L);
        insertPrice(1L, 2L, 20L);
        insertPrice(2L, 1L, 30L);
        insertPrice(2L, 2L, 40L);
        insertPrice(3L, 1L, 50L);
        List<Object> everyKey = List.of(
                CompositeKey.of(1L, 1L), CompositeKey.of(1L, 2L), CompositeKey.of(2L, 1L),
                CompositeKey.of(2L, 2L), CompositeKey.of(3L, 1L));

        List<List<Object>> chunks = new ArrayList<>();
        prices.query().chunkById(2, page -> {
            chunks.add(keysOf(page));
            return true;
        });
        List<Object> lazy = keysOf(prices.query().lazyById(2));
        List<CursorModelPage<LevelPrice>> pages = new ArrayList<>();
        List<Object> forward = walkForward(pages);
        List<List<Object>> backward = walkBack(pages.get(pages.size() - 1));

        assertEquals(List.of(
                List.of(CompositeKey.of(1L, 1L), CompositeKey.of(1L, 2L)),
                List.of(CompositeKey.of(2L, 1L), CompositeKey.of(2L, 2L)),
                List.of(CompositeKey.of(3L, 1L))), chunks);
        assertEquals(everyKey, lazy);
        assertEquals(everyKey, forward);
        assertEquals(3, pages.size());
        assertEquals(List.of(keysOf(pages.get(1).items()), keysOf(pages.get(0).items())), backward);
    }

    @Test
    public void eagerLoadOverKeyListsMatchesEachParent() {
        insertPrice(1L, 1L, 10L);
        insertPrice(1L, 2L, 20L);
        insertPrice(2L, 1L, 30L);
        insertNote(1L, 1L, "first");
        insertNote(1L, 1L, "second");
        insertNote(1L, 2L, "third");
        insertNote(2L, 2L, "orphan");
        Map<CompositeKey, Integer> expectedNotes = Map.of(
                CompositeKey.of(1L, 1L), 2, CompositeKey.of(1L, 2L), 1, CompositeKey.of(2L, 1L), 0);

        ModelCollection<LevelPrice> loaded = prices.query().with("notes").get();

        assertEquals(expectedNotes.size(), loaded.size());
        for (LevelPrice price : loaded) {
            ModelCollection<LevelNote> notes = price.relatedMany("notes");
            assertEquals(expectedNotes.get(price.getKey()), Integer.valueOf(notes.size()));
            for (LevelNote note : notes) {
                assertEquals(price.getLong("product_id"), note.getLong("product_id"));
                assertEquals(price.getLong("level_id"), note.getLong("level_id"));
            }
        }
    }

    /** More pages than the five seeded rows can fill; a walk past it is not ending. */
    private static final int MAX_PAGES = 10;

    private List<Object> walkForward(List<CursorModelPage<LevelPrice>> pages) {
        List<Object> keys = new ArrayList<>();
        CursorModelPage<LevelPrice> page = prices.query().cursorPaginate(2);
        pages.add(page);
        keys.addAll(keysOf(page.items()));
        while (page.nextCursor().isPresent()) {
            assertTrue("forward walk did not end", pages.size() < MAX_PAGES);
            page = prices.query().cursorPaginate(2, page.nextCursor().get());
            pages.add(page);
            keys.addAll(keysOf(page.items()));
        }
        return keys;
    }

    private List<List<Object>> walkBack(CursorModelPage<LevelPrice> last) {
        List<List<Object>> pages = new ArrayList<>();
        Optional<Cursor> cursor = last.previousCursor();
        while (cursor.isPresent()) {
            assertTrue("backward walk did not end", pages.size() < MAX_PAGES);
            CursorModelPage<LevelPrice> page = prices.query().cursorPaginate(2, cursor.get());
            pages.add(keysOf(page.items()));
            cursor = page.previousCursor();
        }
        return pages;
    }

    private static List<Object> keysOf(Iterable<? extends Model> models) {
        List<Object> keys = new ArrayList<>();
        for (Model model : models) {
            keys.add(model.getKey());
        }
        return keys;
    }
}
