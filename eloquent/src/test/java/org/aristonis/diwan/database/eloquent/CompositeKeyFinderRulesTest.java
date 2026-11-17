package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The finders accept a composite key only as a {@link CompositeKey} of the key size, and run no SQL otherwise. */
class CompositeKeyFinderRulesTest {

    private static final String SECRET = "a-value-that-must-not-leak";

    /** A model keyed by two columns. */
    static final class Price extends Model {
        static final ModelQuery<Price> QUERY = ModelQuery.of(Price.class, Price::new);

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", "b");
        }
    }

    /** A model with the default single key. */
    static final class Plain extends Model {
        static final ModelQuery<Plain> QUERY = ModelQuery.of(Plain.class, Plain::new);
    }

    /** A model without a primary key. */
    static final class Keyless extends Model {
        static final ModelQuery<Keyless> QUERY = ModelQuery.of(Keyless.class, Keyless::new);

        @Override
        protected String primaryKey() {
            return null;
        }
    }

    private FakeDb fake;

    @BeforeEach
    void open() {
        fake = new FakeDb();
    }

    private static String expected(String got) {
        return "Model [" + Price.class.getName() + "] has composite key [a, b]: expected CompositeKey.of(2 values), got "
                + got;
    }

    private void assertNoSql() {
        assertTrue(fake.calls.isEmpty(), fake.calls.toString());
    }

    @Test
    void scalarToCompositeModelThrows() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> Price.QUERY.on(fake.db).find(SECRET));

        assertEquals(expected("a plain String"), thrown.getMessage());
        assertFalse(thrown.getMessage().contains(SECRET));
        assertNoSql();
    }

    @Test
    void oneValueKeyForTwoColumnKeyThrows() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> Price.QUERY.on(fake.db).find(CompositeKey.of(SECRET)));

        assertEquals(expected("a CompositeKey of 1 value"), thrown.getMessage());
        assertFalse(thrown.getMessage().contains(SECRET));
        assertNoSql();
    }

    @Test
    void nullElementThrows() {
        List<Object> keys = Arrays.asList(CompositeKey.of(1, 2), null);

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> Price.QUERY.on(fake.db).findMany(keys));

        assertEquals(expected("null"), thrown.getMessage());
        assertNoSql();
    }

    @Test
    void plainListToFindThrows() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> Price.QUERY.on(fake.db).find(Arrays.asList(1, 2)));

        assertEquals(expected("a plain Integer"), thrown.getMessage());
        assertNoSql();
    }

    @Test
    void plainListToFindManyThrows() {
        for (List<Object> keys : Arrays.asList(Arrays.<Object>asList(1, 2), Arrays.<Object>asList(SECRET),
                Arrays.<Object>asList(CompositeKey.of(1, 2), 3))) {
            IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                    () -> Price.QUERY.on(fake.db).query().findMany(keys));

            assertTrue(thrown.getMessage().startsWith(expected("a plain ")), thrown.getMessage());
            assertFalse(thrown.getMessage().contains(SECRET));
        }
        assertNoSql();
    }

    @Test
    void compositeKeyToSingleKeyModelThrows() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> Plain.QUERY.on(fake.db).find(CompositeKey.of(SECRET, 2)));

        assertEquals("Model [" + Plain.class.getName() + "] has key columns [id]; "
                + "a CompositeKey is accepted only by a composite-key model", thrown.getMessage());
        assertFalse(thrown.getMessage().contains(SECRET));
        assertNoSql();
    }

    @Test
    void compositeKeyToNoKeyModelThrows() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> Keyless.QUERY.on(fake.db).find(CompositeKey.of(SECRET, 2)));

        assertEquals("Model [" + Keyless.class.getName() + "] has key columns []; "
                + "a CompositeKey is accepted only by a composite-key model", thrown.getMessage());
        assertFalse(thrown.getMessage().contains(SECRET));
        assertNoSql();
    }

    @Test
    void compositeKeyInCollectionToSingleKeyModelThrows() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> Plain.QUERY.on(fake.db).findMany(Collections.singletonList(CompositeKey.of(1, 2))));

        assertTrue(thrown.getMessage().contains(Plain.class.getName()), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("[id]"), thrown.getMessage());
        assertNoSql();
    }
}
