package org.aristonis.diwan.database.eloquent;

import org.aristonis.diwan.database.Rows;
import static org.aristonis.diwan.database.eloquent.FakeDb.row;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.LoggedQuery;
import org.aristonis.diwan.database.eloquent.exception.ModelNotFoundException;
import org.aristonis.diwan.database.query.QueryFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Writes of a composite-key model against a real database. A subclass supplies the connection;
 * every test runs on the same four rows, (1, 1), (1, 2), (2, 1), (2, 2), and checks that the
 * target row changes and its sibling with the same first key column never does.
 */
abstract class CompositeKeyPersistenceContract {

    private static final Instant NOW = Instant.parse("2026-11-02T10:15:30Z");
    private static final String KEY_CLAUSE = "where \"a\" = ? and \"b\" = ?";
    private static final String[] TABLES = {"levels", "trash_levels"};

    /** A composite-key model on {@code levels}, with timestamps. */
    static final class Level extends Model {
        static final ModelQuery<Level> QUERY = ModelQuery.of(Level.class, Level::new);

        @Override
        protected String table() {
            return "levels";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", "b");
        }

        @Override
        protected List<String> guarded() {
            return Collections.emptyList();
        }
    }

    /** A soft-deleting composite-key model on {@code trash_levels}. */
    static final class TrashLevel extends Model {
        static final ModelQuery<TrashLevel> QUERY = ModelQuery.of(TrashLevel.class, TrashLevel::new);

        @Override
        protected String table() {
            return "trash_levels";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("a", "b");
        }

        @Override
        protected boolean softDeletes() {
            return true;
        }

        @Override
        protected List<String> guarded() {
            return Collections.emptyList();
        }
    }

    private Connection connection;
    private ModelQuery<Level> levels;
    private ModelQuery<TrashLevel> trashLevels;

    /**
     * Opens the database of the run, or skips the test when it is not available.
     *
     * @return a connection to an empty database, never {@code null}
     * @throws Exception if the database cannot be opened
     */
    abstract Connection openConnection() throws Exception;

    /**
     * Wraps the connection of the run in its query builder.
     *
     * @param opened the connection from {@link #openConnection()}, never {@code null}
     * @return the query factory, never {@code null}
     */
    abstract QueryFactory factoryOf(Connection opened);

    /**
     * Releases what {@link #openConnection()} opened.
     *
     * @throws Exception if closing fails
     */
    abstract void closeConnection() throws Exception;

    @BeforeEach
    void open() throws Exception {
        connection = openConnection();
        QueryFactory db = factoryOf(connection);
        for (String table : TABLES) {
            connection.statement("create table \"" + table + "\" (\"a\" integer not null, \"b\" integer not null, "
                    + "\"price\" integer not null, \"created_at\" varchar(32) null, \"updated_at\" varchar(32) null"
                    + ("trash_levels".equals(table) ? ", \"deleted_at\" varchar(32) null" : "")
                    + ", primary key (\"a\", \"b\"))");
            connection.statement("insert into \"" + table + "\" (\"a\", \"b\", \"price\") values "
                    + "(1, 1, 10), (1, 2, 20), (2, 1, 30), (2, 2, 40)");
        }
        levels = Level.QUERY.on(db).withClock(ModelClock.fixed(NOW));
        trashLevels = TrashLevel.QUERY.on(db).withClock(ModelClock.fixed(NOW));
        connection.events().enableQueryLog();
        connection.events().flushQueryLog();
    }

    @AfterEach
    void close() throws Exception {
        Level.QUERY.events().forget();
        TrashLevel.QUERY.events().forget();
        closeConnection();
    }

    private Object value(String table, int a, int b, String column) {
        Rows rows = connection.select("select \"" + column + "\" as v from \"" + table
                + "\" where \"a\" = ? and \"b\" = ?", a, b);
        return rows.isEmpty() ? "<missing>" : rows.get(0).get("v");
    }

    private long price(String table, int a, int b) {
        return ((Number) value(table, a, b, "price")).longValue();
    }

    private long count(String table) {
        return ((Number) connection.select("select count(*) as c from \"" + table + "\"").get(0).get("c"))
                .longValue();
    }

    // The query log replaces binding values with "?" unless the connection shows bindings in
    // errors, so the update bindings are read from the executed-query events instead.
    private final List<List<Object>> updateBindings = new ArrayList<>();

    private void captureUpdateBindings() {
        connection.events().listen(event -> {
            if (event.sql().startsWith("update")) {
                updateBindings.add(event.bindings());
            }
        });
    }

    private List<LoggedQuery> logged(String verb) {
        List<LoggedQuery> found = new ArrayList<>();
        for (LoggedQuery query : connection.events().getQueryLog()) {
            if (query.sql().startsWith(verb)) {
                found.add(query);
            }
        }
        return found;
    }

    private Level loadLevel(int a, int b) {
        Optional<Level> found = levels.find(CompositeKey.of(a, b));
        assertTrue(found.isPresent());
        return found.get();
    }

    private TrashLevel loadTrash(int a, int b) {
        Optional<TrashLevel> found = trashLevels.query().withTrashed().find(CompositeKey.of(a, b));
        assertTrue(found.isPresent());
        return found.get();
    }

    private void assertSiblingsUntouched(String table, int a, int b) {
        int[][] all = {{1, 1}, {1, 2}, {2, 1}, {2, 2}};
        long[] original = {10, 20, 30, 40};
        for (int i = 0; i < all.length; i++) {
            if (all[i][0] == a && all[i][1] == b) {
                continue;
            }
            assertEquals(original[i], price(table, all[i][0], all[i][1]));
        }
    }

    @Test
    void insertThenLoadRoundTrip() {
        connection.events().flushQueryLog();

        Level created = levels.create(row("a", 3, "b", 1, "price", 50));

        assertTrue(created.exists());
        assertEquals(1, logged("insert").size());
        assertFalse(logged("insert").get(0).sql().contains("returning"));
        Level loaded = loadLevel(3, 1);
        assertEquals(50L, ((Number) loaded.getAttribute("price")).longValue());
        assertEquals(5L, count("levels"));
        assertNull(levels.find(CompositeKey.of(3, 2)).orElse(null));
    }

    @Test
    void updateOfNonKeyColumnLogsWhereAAndB() {
        Level model = loadLevel(1, 2);
        connection.events().flushQueryLog();
        captureUpdateBindings();

        model.setAttribute("price", 99);
        assertTrue(model.save());

        List<LoggedQuery> updates = logged("update");
        assertEquals(1, updates.size());
        assertTrue(updates.get(0).sql().endsWith(KEY_CLAUSE), updates.get(0).sql());
        List<Object> bindings = updateBindings.get(0);
        assertEquals("[1, 2]", String.valueOf(bindings.subList(bindings.size() - 2, bindings.size())));
        assertEquals(99L, price("levels", 1, 2));
        assertSiblingsUntouched("levels", 1, 2);
    }

    @Test
    void changedKeyColumnBindsOriginalAndEndsWithNewValue() {
        Level model = loadLevel(1, 2);
        connection.events().flushQueryLog();
        captureUpdateBindings();

        model.setAttribute("b", 5);
        assertTrue(model.save());

        List<LoggedQuery> updates = logged("update");
        assertEquals(1, updates.size());
        List<Object> bindings = updateBindings.get(0);
        assertEquals("[1, 2]", String.valueOf(bindings.subList(bindings.size() - 2, bindings.size())));
        assertEquals(20L, price("levels", 1, 5));
        assertEquals("<missing>", value("levels", 1, 2, "price"));
        assertSiblingsUntouched("levels", 1, 2);
        assertEquals(5L, ((Number) model.getAttribute("b")).longValue());
        assertEquals(4L, count("levels"));
    }

    @Test
    void deleteRemovesOnlyThatRow() {
        Level model = loadLevel(1, 1);

        assertTrue(model.delete());

        assertEquals("<missing>", value("levels", 1, 1, "price"));
        assertEquals(3L, count("levels"));
        assertSiblingsUntouched("levels", 1, 1);
        assertFalse(model.exists());
    }

    @Test
    void deleteOfNonExistingCompositeModelReturnsFalseWithoutSql() {
        Level model = levels.make(row("a", 9, "b", 9));
        AtomicInteger deleting = new AtomicInteger();
        Level.QUERY.events().deleting(m -> {
            deleting.incrementAndGet();
            return true;
        });
        connection.events().flushQueryLog();

        boolean deleted = model.delete();

        assertFalse(deleted);
        assertTrue(connection.events().getQueryLog().isEmpty());
        assertEquals(0, deleting.get());
        assertEquals(4L, count("levels"));
    }

    @Test
    void deleteOfExistingModelWithMissingKeyColumnThrowsBeforeSql() {
        Level partial = levels.hydrate(Collections.singletonList(row("a", 1, "price", 10))).get(0);
        AtomicInteger deleting = new AtomicInteger();
        Level.QUERY.events().deleting(m -> {
            deleting.incrementAndGet();
            return true;
        });
        connection.events().flushQueryLog();

        IllegalStateException thrown = assertThrows(IllegalStateException.class, partial::delete);

        assertTrue(thrown.getMessage().contains(Level.class.getName()));
        assertTrue(thrown.getMessage().contains("[b]"));
        assertTrue(connection.events().getQueryLog().isEmpty());
        assertEquals(0, deleting.get());
        assertEquals(4L, count("levels"));
    }

    @Test
    void softDeleteSetsDeletedAtOnThatRowOnly() {
        TrashLevel model = loadTrash(1, 1);
        connection.events().flushQueryLog();

        assertTrue(model.delete());

        List<LoggedQuery> updates = logged("update");
        assertEquals(1, updates.size());
        assertTrue(updates.get(0).sql().endsWith(KEY_CLAUSE), updates.get(0).sql());
        assertNotNull(value("trash_levels", 1, 1, "deleted_at"));
        assertNull(value("trash_levels", 1, 2, "deleted_at"));
        assertNull(value("trash_levels", 2, 1, "deleted_at"));
        assertNull(value("trash_levels", 2, 2, "deleted_at"));
        assertEquals(4L, count("trash_levels"));
        assertTrue(model.trashed());
    }

    @Test
    void forceDeleteRemovesRow() {
        TrashLevel model = loadTrash(1, 2);

        assertTrue(model.forceDelete());

        assertEquals("<missing>", value("trash_levels", 1, 2, "price"));
        assertEquals(3L, count("trash_levels"));
        assertSiblingsUntouched("trash_levels", 1, 2);
    }

    @Test
    void restoreClearsDeletedAt() {
        TrashLevel model = loadTrash(2, 1);
        assertTrue(model.delete());
        assertNotNull(value("trash_levels", 2, 1, "deleted_at"));

        assertTrue(model.restore());

        assertNull(value("trash_levels", 2, 1, "deleted_at"));
        assertFalse(model.trashed());
        assertEquals(4L, count("trash_levels"));
    }

    @Test
    void refreshReloadsRow() {
        Level model = loadLevel(2, 2);
        connection.statement("update \"levels\" set \"price\" = 77 where \"a\" = 2 and \"b\" = 2");

        model.refresh();

        assertEquals(77L, ((Number) model.getAttribute("price")).longValue());
        assertEquals(10L, price("levels", 1, 1));
    }

    @Test
    void refreshThrowsModelNotFoundAfterRowDeleted() {
        Level model = loadLevel(2, 2);
        connection.statement("delete from \"levels\" where \"a\" = 2 and \"b\" = 2");

        assertThrows(ModelNotFoundException.class, model::refresh);
    }

    @Test
    void freshReturnsReloadedInstanceOrEmpty() {
        Level model = loadLevel(1, 1);
        connection.statement("update \"levels\" set \"price\" = 55 where \"a\" = 1 and \"b\" = 1");

        Level reloaded = model.<Level>fresh().get();

        assertEquals(55L, ((Number) reloaded.getAttribute("price")).longValue());
        assertEquals(10L, ((Number) model.getAttribute("price")).longValue());
        connection.statement("delete from \"levels\" where \"a\" = 1 and \"b\" = 1");
        assertFalse(model.<Level>fresh().isPresent());
    }

    @Test
    void incrementAndDecrementChangeOnlyThatRow() {
        Level model = loadLevel(1, 2);

        assertEquals(1, model.increment("price", 5));
        assertEquals(25L, price("levels", 1, 2));
        assertEquals(1, model.decrement("price", 8));

        assertEquals(17L, price("levels", 1, 2));
        assertSiblingsUntouched("levels", 1, 2);
    }

    @Test
    void touchUpdatesUpdatedAtOnlyOnThatRow() {
        Level model = loadLevel(2, 1);

        assertTrue(model.touch());

        assertNotNull(value("levels", 2, 1, "updated_at"));
        assertNull(value("levels", 1, 1, "updated_at"));
        assertNull(value("levels", 1, 2, "updated_at"));
        assertNull(value("levels", 2, 2, "updated_at"));
    }
}
