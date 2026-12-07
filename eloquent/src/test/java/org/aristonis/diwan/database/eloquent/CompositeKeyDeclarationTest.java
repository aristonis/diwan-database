package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

/** How a model declares a composite key and what the key accessors answer for each declaration. */
class CompositeKeyDeclarationTest {

    /** A two-column composite key. */
    static final class Pair extends Model {
        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", "b");
        }
    }

    /** A single-key model. */
    static final class Single extends Model {
    }

    /** A model with no key column. */
    static final class Keyless extends Model {
        @Override
        protected String primaryKey() {
            return null;
        }
    }

    /** A composite key of one column. */
    static final class OneColumn extends Model {
        @Override
        protected List<String> compositeKey() {
            return Collections.singletonList("a");
        }
    }

    /** A composite key with a blank column name. */
    static final class BlankName extends Model {
        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", "  ");
        }
    }

    /** A composite key with a null column name. */
    static final class NullName extends Model {
        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", null);
        }
    }

    /** A composite key that repeats a column. */
    static final class DuplicateName extends Model {
        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", "a");
        }
    }

    /** A composite key next to a primaryKey() override. */
    static final class Conflicting extends Model {
        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", "b");
        }

        @Override
        protected String primaryKey() {
            return "code";
        }
    }

    /** A composite key next to a primaryKey() that returns null. */
    static final class ConflictingNull extends Model {
        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", "b");
        }

        @Override
        protected String primaryKey() {
            return null;
        }
    }

    /** A composite key whose primaryKey() override returns the default name. */
    static final class RedundantId extends Model {
        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", "b");
        }

        @Override
        protected String primaryKey() {
            return "id";
        }
    }

    /** A composite key on a model that also asks for unique ids and an incrementing key. */
    static final class UuidFlagged extends Model {
        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", "b");
        }

        @Override
        protected UniqueIdKind uniqueIdKind() {
            return UniqueIdKind.UUID;
        }

        @Override
        protected boolean incrementing() {
            return true;
        }
    }

    /** A composite key declaration that is invalid and used twice. */
    static final class Repeating extends Model {
        @Override
        protected List<String> compositeKey() {
            return Collections.singletonList("a");
        }
    }

    @Test
    void compositeKeyModelReturnsDeclaredColumns() {
        assertEquals(Arrays.asList("a", "b"), new Pair().getKeyNames());
    }

    @Test
    void singleKeyModelReturnsId() {
        assertEquals(Collections.singletonList("id"), new Single().getKeyNames());
    }

    @Test
    void noKeyModelReturnsEmptyList() {
        assertEquals(Collections.emptyList(), new Keyless().getKeyNames());
    }

    @Test
    void oneColumnListIsRefused() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new OneColumn().getKeyNames());

        assertEquals("Model [" + OneColumn.class.getName() + "] declares composite key [a]: compositeKey() needs"
                + " at least 2 distinct, non-blank column names", refused.getMessage());
    }

    @Test
    void blankNameIsRefused() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new BlankName().getKeyNames());

        assertTrue(refused.getMessage().contains(BlankName.class.getName()));
    }

    @Test
    void nullNameIsRefused() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new NullName().getKeyNames());

        assertTrue(refused.getMessage().contains(NullName.class.getName()));
    }

    @Test
    void duplicateNameIsRefused() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new DuplicateName().getKeyNames());

        assertTrue(refused.getMessage().contains(DuplicateName.class.getName()));
    }

    @Test
    void primaryKeyOverrideWithCompositeIsRefused() {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> new Conflicting().getKeyNames());

        assertEquals("Model [" + Conflicting.class.getName() + "] overrides primaryKey() and compositeKey();"
                + " declare only compositeKey() for a composite key", refused.getMessage());
    }

    @Test
    void primaryKeyOverrideReturningNullWithCompositeIsRefused() {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> new ConflictingNull().getKeyNames());

        assertTrue(refused.getMessage().contains("primaryKey()"));
        assertTrue(refused.getMessage().contains("compositeKey()"));
    }

    @Test
    void primaryKeyOverrideReturningIdIsAccepted() {
        assertEquals(Arrays.asList("a", "b"), new RedundantId().getKeyNames());
    }

    @Test
    void keyNamesListIsUnmodifiable() {
        List<String> names = new Pair().getKeyNames();

        assertThrows(UnsupportedOperationException.class, () -> names.add("c"));
    }

    @Test
    void isCompositeKeyTrueWhenNonEmpty() {
        assertTrue(new Pair().isCompositeKey());
        assertFalse(new Single().isCompositeKey());
        assertFalse(new Keyless().isCompositeKey());
    }

    @Test
    void isCompositeKeyDoesNotValidate() {
        assertTrue(new OneColumn().isCompositeKey());
        assertTrue(new Conflicting().isCompositeKey());
    }

    @Test
    void getKeyNameThrowsOnCompositeModel() {
        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> new Pair().getKeyName());

        assertEquals("Model [" + Pair.class.getName() + "] has a composite key; use getKeyNames()",
                refused.getMessage());
    }

    @Test
    void getQualifiedKeyNameThrowsOnCompositeModel() {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> new Pair().getQualifiedKeyName());

        assertTrue(refused.getMessage().contains(Pair.class.getName()));
        assertTrue(refused.getMessage().contains("getKeyNames()"));
    }

    @Test
    void getForeignKeyThrowsOnCompositeModel() {
        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> new Pair().getForeignKey());

        assertTrue(refused.getMessage().contains(Pair.class.getName()));
        assertTrue(refused.getMessage().contains("getKeyNames()"));
    }

    @Test
    void failedDeclarationThrowsAgainOnSecondUse() {
        Repeating model = new Repeating();

        assertThrows(IllegalArgumentException.class, model::getKeyNames);
        assertThrows(IllegalArgumentException.class, model::getKeyNames);
        assertThrows(IllegalArgumentException.class, () -> new Repeating().getKeyNames());
    }

    @Test
    void getIncrementingFalseAndUniqueIdKindNoneForCompositeModel() {
        UuidFlagged model = new UuidFlagged();

        assertFalse(model.getIncrementing());
        assertEquals(UniqueIdKind.NONE, model.getUniqueIdKind());
    }
}
