package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.aristonis.diwan.collection.Enumerable;
import org.aristonis.diwan.collection.EnumerableList;
import org.aristonis.diwan.database.eloquent.casts.Cast;
import org.aristonis.diwan.database.eloquent.casts.Casts;
import org.aristonis.diwan.database.query.QueryCursor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Every model result is an Enumerable: the collection, key lists, lazy reads, cursors and pluck. */
class ModelResultContractTest {

    /** An item with no casts. */
    static final class Thing extends Model {
        static final ModelQuery<Thing> QUERY = ModelQuery.of(Thing.class, Thing::new);

        @Override
        protected String table() {
            return "things";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }
    }

    /** An item whose price is cast to an integer. */
    static final class Priced extends Model {
        static final ModelQuery<Priced> QUERY = ModelQuery.of(Priced.class, Priced::new);

        @Override
        protected String table() {
            return "things";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected Map<String, Cast<?>> casts() {
            return Map.of("price", Casts.integer());
        }
    }

    private SqliteModelDb database;
    private ModelQuery<Thing> things;

    @BeforeEach
    void open() throws Exception {
        database = SqliteModelDb.open();
        database.sql("create table things (id integer primary key, name text, price text)");
        database.sql("insert into things (id, name, price) values (1, 'a', '5')");
        database.sql("insert into things (id, name, price) values (2, 'b', '7')");
        database.sql("insert into things (id, name, price) values (3, 'a', '9')");
        things = Thing.QUERY.on(database.db);
    }

    @AfterEach
    void close() throws Exception {
        database.close();
    }

    private ModelCollection<Thing> all() {
        return things.query().orderBy("id").get();
    }

    private ModelCollection<Thing> none() {
        return things.query().where("id", 99).get();
    }

    @Test
    void getReturnsAnEnumerableList() {
        ModelCollection<Thing> models = all();

        assertInstanceOf(EnumerableList.class, models);
        assertInstanceOf(Enumerable.class, models);
        assertEquals(3, models.size());
    }

    @Test
    void toMapKeysTheModelsInOrder() {
        ModelCollection<Thing> models = all();

        Map<Object, Thing> byKey = models.toMap(Model::getKey);

        assertEquals(3, byKey.size());
        assertEquals(List.of(models.get(0).getKey(), models.get(1).getKey(), models.get(2).getKey()),
                new ArrayList<>(byKey.keySet()));
        assertSame(models.get(1), byKey.get(models.get(1).getKey()));
    }

    @Test
    void groupByGroupsByAnAttribute() {
        ModelCollection<Thing> models = all();

        Map<Object, List<Thing>> groups = models.groupBy(m -> m.getAttribute("name"));

        assertEquals(2, groups.size());
        assertEquals(Arrays.asList(models.get(0), models.get(2)), groups.get("a"));
        assertEquals(List.of(models.get(1)), groups.get("b"));
    }

    @Test
    void toSetHoldsEveryModel() {
        assertEquals(3, all().toSet().size());
    }

    @Test
    void firstIsTheFirstModelOrEmpty() {
        ModelCollection<Thing> models = all();

        assertSame(models.get(0), models.findFirst().get());
        assertFalse(none().findFirst().isPresent());
    }

    @Test
    void countEqualsSize() {
        ModelCollection<Thing> models = all();

        assertEquals(models.size(), models.count());
        assertEquals(0, none().count());
    }

    @Test
    void theCollectionRefusesChanges() {
        ModelCollection<Thing> models = all();
        ModelCollection<Thing> empty = none();

        assertThrows(UnsupportedOperationException.class, () -> models.add(things.newModel()));
        assertThrows(UnsupportedOperationException.class, () -> models.remove(things.newModel()));
        assertThrows(UnsupportedOperationException.class, empty::clear);
        assertThrows(UnsupportedOperationException.class, () -> models.sort(null));
        assertThrows(UnsupportedOperationException.class, () -> models.subList(0, 1).clear());
    }

    @Test
    void containsStillMatchesByPrimaryKey() {
        ModelCollection<Thing> models = all();

        assertTrue(models.contains(2L));
        assertFalse(models.contains(99));
    }

    @Test
    void modelKeysIsAnEnumerableList() {
        List<Object> keys = all().modelKeys();

        assertInstanceOf(EnumerableList.class, keys);
        assertEquals(3, keys.size());
    }

    @Test
    void lazyReturnsAnEnumerableThatReadsAgain() {
        Enumerable<Thing> lazy = things.query().orderBy("id").lazy(2);

        List<Thing> first = lazy.toList();
        List<Thing> second = lazy.toList();

        assertEquals(3, first.size());
        assertEquals(List.of(1L, 2L, 3L), keysOf(first));
        assertEquals(keysOf(first), keysOf(second));
    }

    @Test
    void cursorToListReadsAllAndCloses() {
        QueryCursor<Thing> cursor = things.query().orderBy("id").cursor();

        List<Thing> models = cursor.toList();

        assertEquals(3, models.size());
        assertTrue(cursor.isClosed());
    }

    @Test
    void cursorFirstReadsOneAndCloses() {
        QueryCursor<Thing> cursor = things.query().orderBy("id").cursor();

        Optional<Thing> first = cursor.findFirst();

        assertTrue(first.isPresent());
        assertEquals(1L, Long.valueOf(String.valueOf(first.get().getKey())));
        assertTrue(cursor.isClosed());
    }

    @Test
    void pluckIsAnEnumerableListOnTheRawPath() {
        List<Object> names = things.query().orderBy("id").pluck("name");

        assertInstanceOf(EnumerableList.class, names);
        assertEquals(Arrays.<Object>asList("a", "b", "a"), names);
    }

    @Test
    void pluckIsAnEnumerableListOnTheCastPath() {
        List<Object> prices = Priced.QUERY.on(database.db).query().orderBy("id").pluck("price");

        assertInstanceOf(EnumerableList.class, prices);
        assertEquals(Arrays.<Object>asList(5L, 7L, 9L), prices);
    }

    // The driver decides the key's integer class, so compare the numbers.
    private static List<Long> keysOf(List<Thing> models) {
        List<Long> keys = new ArrayList<>();
        for (Thing model : models) {
            keys.add(((Number) model.getKey()).longValue());
        }
        return keys;
    }

    @Test
    void clearOnEmptyResultThrows() {
        assertThrows(UnsupportedOperationException.class, () -> none().clear());
    }

    @Test
    void addAllOfNothingThrows() {
        assertThrows(UnsupportedOperationException.class, () -> none().addAll(List.of()));
    }

    @Test
    void removeIfThatMatchesNothingThrows() {
        assertThrows(UnsupportedOperationException.class, () -> all().removeIf(m -> false));
    }

    @Test
    void sortNullOnEmptyResultThrows() {
        assertThrows(UnsupportedOperationException.class, () -> none().sort(null));
    }

    @Test
    void replaceAllOnEmptyResultThrows() {
        assertThrows(UnsupportedOperationException.class, () -> none().replaceAll(m -> m));
    }

    @Test
    void cursorFindFirstThenSecondReadThrows() {
        QueryCursor<Thing> cursor = things.query().orderBy("id").cursor();
        cursor.findFirst();

        assertThrows(IllegalStateException.class, cursor::toList);
    }
}
