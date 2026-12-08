package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.collection.EnumerableList;
import org.aristonis.diwan.collection.ItemNotFoundException;
import org.aristonis.diwan.database.eloquent.casts.Attribute;
import org.aristonis.diwan.database.eloquent.casts.AttributeEncrypter;
import org.aristonis.diwan.database.eloquent.casts.Cast;
import org.aristonis.diwan.database.eloquent.casts.Casts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Pluck and value return what the model reads: accessor first, then cast, else the raw value. */
class ModelPluckCastTest {

    /** A status stored by constant name. */
    enum Status {
        OPEN, PAID
    }

    static final AtomicInteger RETRIEVED = new AtomicInteger();

    /** An item with an enum cast on status and an int cast on price; counts retrieved calls. */
    static class Item extends Model {
        static final ModelQuery<Item> QUERY = ModelQuery.of(Item.class, Item::new);

        @Override
        protected String table() {
            return "items";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected Map<String, Cast<?>> casts() {
            return Map.of("status", Casts.enumOf(Status.class), "price", Casts.integer());
        }

        @Override
        protected void retrieved() {
            RETRIEVED.incrementAndGet();
        }
    }

    /** An item with no casts and no accessors. */
    static final class Plain extends Model {
        static final ModelQuery<Plain> QUERY = ModelQuery.of(Plain.class, Plain::new);

        @Override
        protected String table() {
            return "items";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected void retrieved() {
            RETRIEVED.incrementAndGet();
        }
    }

    /** An item whose name has an accessor and an int cast; the accessor wins. */
    static final class Named extends Model {
        static final ModelQuery<Named> QUERY = ModelQuery.of(Named.class, Named::new);

        @Override
        protected String table() {
            return "items";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected Map<String, Cast<?>> casts() {
            return Map.of("name", Casts.integer());
        }

        @Override
        protected Map<String, Attribute<?>> accessors() {
            return Map.of("name", Attribute.get((model, value, attributes) -> "n:" + value));
        }
    }

    /** An item that casts the alias s, not the column status. */
    static final class Aliased extends Model {
        static final ModelQuery<Aliased> QUERY = ModelQuery.of(Aliased.class, Aliased::new);

        @Override
        protected String table() {
            return "items";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected Map<String, Cast<?>> casts() {
            return Map.of("s", Casts.enumOf(Status.class));
        }
    }

    /** An item with an encrypted secret and an encrypter held in a static field. */
    static final class Vaulted extends Model {
        static final ModelQuery<Vaulted> QUERY = ModelQuery.of(Vaulted.class, Vaulted::new);
        static FakeEncrypter encrypter;

        @Override
        protected String table() {
            return "items";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected AttributeEncrypter attributeEncrypter() {
            return encrypter;
        }

        @Override
        protected Map<String, Cast<?>> casts() {
            return Map.of("secret", Casts.of("encrypted"));
        }
    }

    /** A cast that turns a null stored value into a fixed text. */
    static final class NullToText implements Cast<Object> {
        @Override
        public Object get(Model model, String key, Object raw, Map<String, Object> attributes) {
            return raw == null ? "none" : raw;
        }

        @Override
        public Object set(Model model, String key, Object value, Map<String, Object> attributes) {
            return value;
        }

        @Override
        public boolean handlesNull() {
            return true;
        }
    }

    /** An item whose price cast handles null. */
    static final class NullCasted extends Model {
        static final ModelQuery<NullCasted> QUERY = ModelQuery.of(NullCasted.class, NullCasted::new);

        @Override
        protected String table() {
            return "items";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected Map<String, Cast<?>> casts() {
            return Map.of("price", new NullToText());
        }
    }

    /** An item with only an accessor on name that lower-cases it. */
    static final class Lowered extends Model {
        static final ModelQuery<Lowered> QUERY = ModelQuery.of(Lowered.class, Lowered::new);

        @Override
        protected String table() {
            return "items";
        }

        @Override
        protected boolean timestamps() {
            return false;
        }

        @Override
        protected Map<String, Attribute<?>> accessors() {
            return Map.of("name", Attribute.get((model, value, attributes) -> "n:" + String.valueOf(value).toLowerCase()));
        }
    }

    private SqliteModelDb database;

    @BeforeEach
    void open() throws Exception {
        RETRIEVED.set(0);
        database = SqliteModelDb.open();
        database.sql("create table items (id integer primary key, name text, status text, price text,"
                + " secret text, owner_id integer)");
        database.sql("create table owners (id integer primary key, status text)");
        database.sql("insert into owners (id, status) values (1, 'PAID')");
        database.sql("insert into owners (id, status) values (2, 'OPEN')");
        database.sql("insert into items (id, name, status, price, owner_id) values (1, 'a', 'OPEN', '5', 1)");
        database.sql("insert into items (id, name, status, price, owner_id) values (2, 'b', 'PAID', '7', 2)");
    }

    @AfterEach
    void close() throws Exception {
        database.close();
    }

    @Test
    void pluckAppliesTheDeclaredEnumCast() {
        List<Object> values = Item.QUERY.on(database.db).query().orderBy("id").pluck("status");

        assertEquals(Arrays.<Object>asList(Status.OPEN, Status.PAID), values);
    }

    @Test
    void pluckResultIsReadOnlyAndKeepsOrder() {
        List<Object> cast = Item.QUERY.on(database.db).query().orderBy("id", "desc").pluck("status");
        List<Object> raw = Plain.QUERY.on(database.db).query().orderBy("id", "desc").pluck("status");

        assertEquals(Arrays.<Object>asList(Status.PAID, Status.OPEN), cast);
        assertThrows(UnsupportedOperationException.class, () -> cast.add(Status.OPEN));
        assertEquals(Arrays.<Object>asList("PAID", "OPEN"), raw);
        assertThrows(UnsupportedOperationException.class, () -> raw.add("x"));
    }

    @Test
    void pluckAppliesTheDeclaredIntCast() {
        List<Object> values = Item.QUERY.on(database.db).query().orderBy("id").pluck("price");

        assertEquals(Arrays.<Object>asList(5L, 7L), values);
    }

    @Test
    void pluckAccessorGetterWinsOverACastOnTheSameName() {
        List<Object> values = Named.QUERY.on(database.db).query().orderBy("id").pluck("name");

        assertEquals(Arrays.<Object>asList("n:a", "n:b"), values);
    }

    @Test
    void pluckAppliesACastAddedWithWithCasts() {
        List<Object> values = Plain.QUERY.on(database.db).query().orderBy("id")
                .withCasts(Map.of("status", Casts.enumOf(Status.class))).pluck("status");

        assertEquals(Arrays.<Object>asList(Status.OPEN, Status.PAID), values);
    }

    @Test
    void aliasedColumnUsesTheCastDeclaredForTheAlias() {
        List<Object> values = Aliased.QUERY.on(database.db).query().orderBy("id").pluck("status as s");

        assertEquals(Arrays.<Object>asList(Status.OPEN, Status.PAID), values);
    }

    @Test
    void aliasedColumnStaysRawWhenOnlyTheOriginalNameHasACast() {
        List<Object> values = Item.QUERY.on(database.db).query().orderBy("id").pluck("status as s");

        assertEquals(Arrays.<Object>asList("OPEN", "PAID"), values);
    }

    @Test
    void ownTableQualifiedColumnIsCast() {
        List<Object> values = Item.QUERY.on(database.db).query().orderBy("items.id").pluck("items.status");

        assertEquals(Arrays.<Object>asList(Status.OPEN, Status.PAID), values);
    }

    @Test
    void joinedTableColumnIsCastByItsBareName() {
        List<Object> values = Item.QUERY.on(database.db).query().join("owners", "owners.id", "=", "items.owner_id")
                .orderBy("items.id").pluck("owners.status");

        assertEquals(Arrays.<Object>asList(Status.PAID, Status.OPEN), values);
    }

    @Test
    void keyedPluckCastsValueAndKey() {
        Map<Object, Object> map = Item.QUERY.on(database.db).query().orderBy("id").pluck("price", "status");

        assertEquals(Arrays.<Object>asList(Status.OPEN, Status.PAID), List.copyOf(map.keySet()));
        assertEquals(5L, map.get(Status.OPEN));
        assertEquals(7L, map.get(Status.PAID));
    }

    @Test
    void keyedPluckKeepsTheLastValueOfARepeatedKey() {
        database.sql("insert into items (id, name, status, price) values (3, 'c', 'OPEN', '9')");

        Map<Object, Object> map = Item.QUERY.on(database.db).query().orderBy("id").pluck("price", "status");

        assertEquals(2, map.size());
        assertEquals(9L, map.get(Status.OPEN));
    }

    @Test
    void nullRawValueStaysNullForACastThatDoesNotHandleNull() {
        database.sql("insert into items (id, name, status, price) values (3, 'c', null, null)");

        List<Object> values = Item.QUERY.on(database.db).query().where("id", 3).pluck("price");

        assertEquals(Arrays.asList((Object) null), values);
    }

    @Test
    void pluckWithoutCastOrAccessorReturnsRawValuesAndBuildsNoModel() {
        List<Object> values = Plain.QUERY.on(database.db).query().orderBy("id").pluck("status");

        assertEquals(Arrays.<Object>asList("OPEN", "PAID"), values);
        assertEquals(0, RETRIEVED.get());
    }

    @Test
    void pluckWithACastFiresRetrievedOncePerRow() {
        Item.QUERY.on(database.db).query().orderBy("id").pluck("status");

        assertEquals(2, RETRIEVED.get());
    }

    @Test
    void pluckOfAnEncryptedCastReturnsPlaintext() {
        FakeEncrypter fake = new FakeEncrypter();
        Vaulted.encrypter = fake;
        try {
            database.sql("update items set secret = '" + fake.encrypt("hello") + "' where id = 1");

            List<Object> values = Vaulted.QUERY.on(database.db).query().where("id", 1).pluck("secret");

            assertEquals(Arrays.<Object>asList("hello"), values);
        } finally {
            Vaulted.encrypter = null;
        }
    }

    @Test
    void toBasePluckStaysRaw() {
        List<Object> values = Item.QUERY.on(database.db).query().toBase().orderBy("id").pluck("status");

        assertEquals(Arrays.<Object>asList("OPEN", "PAID"), values);
        assertEquals(0, RETRIEVED.get());
    }

    @Test
    void valueAppliesTheCast() {
        Optional<Object> value = Item.QUERY.on(database.db).query().where("id", 2).value("status");

        assertEquals(Optional.of(Status.PAID), value);
    }

    @Test
    void valueIsEmptyWhenNoRowMatches() {
        Optional<Object> value = Item.QUERY.on(database.db).query().where("id", 99).value("status");

        assertTrue(value.isEmpty());
    }

    @Test
    void toBaseValueStaysRaw() {
        Optional<Object> value = Item.QUERY.on(database.db).query().toBase().where("id", 2).value("status");

        assertEquals(Optional.of("PAID"), value);
    }

    @Test
    void returnedListAndMapAreUnmodifiable() {
        List<Object> list = Item.QUERY.on(database.db).query().pluck("status");
        Map<Object, Object> map = Item.QUERY.on(database.db).query().pluck("price", "status");

        assertThrows(UnsupportedOperationException.class, () -> list.add("x"));
        assertThrows(UnsupportedOperationException.class, () -> map.put("x", "y"));
    }

    @Test
    void pluckCastThatHandlesNullTurnsNullIntoTheCastValue() {
        database.sql("insert into items (id, name, status, price) values (3, 'c', 'OPEN', null)");

        List<Object> values = NullCasted.QUERY.on(database.db).query().where("id", 3).pluck("price");

        assertEquals(Arrays.<Object>asList("none"), values);
    }

    @Test
    void pluckAppliesAnAccessorWithoutACast() {
        List<Object> values = Lowered.QUERY.on(database.db).query().orderBy("id").pluck("name");

        assertEquals(Arrays.<Object>asList("n:a", "n:b"), values);
    }

    @Test
    void valueAppliesAnAccessor() {
        Optional<Object> value = Lowered.QUERY.on(database.db).query().where("id", 1).value("name");

        assertEquals(Optional.of("n:a"), value);
    }

    @Test
    void valueAppliesACastAddedWithWithCasts() {
        Optional<Object> value = Plain.QUERY.on(database.db).query().where("id", 2)
                .withCasts(Map.of("status", Casts.enumOf(Status.class))).value("status");

        assertEquals(Optional.of(Status.PAID), value);
    }

    @Test
    void valueFiresRetrievedExactlyOnce() {
        Item.QUERY.on(database.db).query().orderBy("id").value("status");

        assertEquals(1, RETRIEVED.get());
    }

    @Test
    void valueOfNullWithANullHandlingCastIsTheCastValue() {
        database.sql("insert into items (id, name, status, price) values (3, 'c', 'OPEN', null)");

        Optional<Object> value = NullCasted.QUERY.on(database.db).query().where("id", 3).value("price");

        assertEquals(Optional.of("none"), value);
    }

    @Test
    void valueOfNullWithAPlainCastIsEmpty() {
        database.sql("insert into items (id, name, status, price) values (3, 'c', 'OPEN', null)");

        Optional<Object> value = Item.QUERY.on(database.db).query().where("id", 3).value("price");

        assertTrue(value.isEmpty());
    }

    @Test
    void valueOfNullWithNoCastIsEmpty() {
        database.sql("insert into items (id, name, status, price) values (3, 'c', 'OPEN', null)");

        Optional<Object> value = Plain.QUERY.on(database.db).query().where("id", 3).value("price");

        assertTrue(value.isEmpty());
    }

    @Test
    void keyedPluckAppliesAnAccessorOnTheValueColumn() {
        Map<Object, Object> map = Lowered.QUERY.on(database.db).query().orderBy("id").pluck("name", "status");

        assertEquals("n:a", map.get("OPEN"));
        assertEquals("n:b", map.get("PAID"));
    }

    @Test
    void keyedPluckAppliesAWithCastsCastOnTheKeyColumn() {
        Map<Object, Object> map = Plain.QUERY.on(database.db).query().orderBy("id")
                .withCasts(Map.of("status", Casts.enumOf(Status.class))).pluck("price", "status");

        assertEquals("5", map.get(Status.OPEN));
        assertEquals("7", map.get(Status.PAID));
    }

    @Test
    void keyedPluckKeepsTheLaterValueWhenTwoRawKeysReadToTheSameKey() {
        database.sql("insert into items (id, name, status, price) values (3, 'A', 'OPEN', '9')");

        Map<Object, Object> map = Lowered.QUERY.on(database.db).query().where("id", "!=", 2).orderBy("id")
                .pluck("price", "name");

        assertEquals(1, map.size());
        assertEquals("9", map.get("n:a"));
    }

    @Test
    void pluckResultFirstOrFailThrowsOnEmpty() {
        EnumerableList<Object> values = Item.QUERY.on(database.db).query().where("id", 99).pluck("status");

        assertThrows(ItemNotFoundException.class, values::firstOrFail);
    }

    @Test
    void pluckResultFindFirstOnNullFirstValueIsEmpty() {
        database.sql("insert into items (id, name, status, price) values (3, 'c', 'OPEN', null)");

        EnumerableList<Object> values = Item.QUERY.on(database.db).query().where("id", 3).pluck("price");

        assertEquals(1, values.size());
        assertTrue(values.findFirst().isEmpty());
    }

    @Test
    void pluckResultSoleReturnsTheOnlyValue() {
        EnumerableList<Object> values = Item.QUERY.on(database.db).query().where("id", 1).pluck("status");

        assertEquals(Status.OPEN, values.sole());
    }
}
