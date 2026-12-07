package org.aristonis.diwan.database.eloquent.relations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.sqlite.SQLiteQuery;
import org.aristonis.diwan.database.sqlite.SQLiteSchema;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Write SQL of pivots that select their row by the original values of their key columns, after
 * those attributes were changed in memory. Each test opens its own in-memory database and records
 * the write statements it runs.
 */
class PivotKeyMatchTest {

    private static final String ROLE_USER = "role_user";
    private static final String KEYED = "keyed_pivots";
    private static final List<String> WRITES =
            Arrays.asList("update", "delete", "affectingStatement", "statement");
    private static final String COMPOSITE_WHERE = "where \"user_id\" = ? and \"role_id\" = ?";

    private BtmDb db;
    private List<String> writeSql;
    private List<List<Object>> writeBindings;
    private QueryFactory factory;

    @BeforeEach
    void open() throws SQLException {
        db = BtmDb.open();
        writeSql = new ArrayList<>();
        writeBindings = new ArrayList<>();
        factory = SQLiteQuery.of(recording(db.real));
    }

    @AfterEach
    void close() throws SQLException {
        db.close();
    }

    @Test
    void idLessDeleteUsesOriginalKeysAfterKeyChange() {
        // Arrange
        Pivot pivot = membership(Map.of("user_id", 2, "role_id", 1, "status", "active"));
        pivot.setAttribute("user_id", 1);
        pivot.setAttribute("role_id", 2);

        // Act
        boolean deleted = pivot.delete();

        // Assert
        assertTrue(deleted);
        assertEquals(1, writeSql.size());
        assertEquals("delete from \"role_user\" " + COMPOSITE_WHERE, writeSql.get(0));
        assertEquals(Arrays.<Object>asList(2, 1), writeBindings.get(0));
        assertEquals(0, count("user_id = 2 and role_id = 1"));
        assertEquals(1, count("user_id = 1 and role_id = 2"));
    }

    @Test
    void idLessUpdateUsesOriginalKeysWhenBothKeysChanged() {
        // Arrange
        Pivot pivot = membership(Map.of("user_id", 2, "role_id", 1, "status", "active"));
        pivot.setAttribute("user_id", 3);
        pivot.setAttribute("role_id", 2);
        pivot.setAttribute("status", "done");

        // Act
        boolean saved = pivot.save();

        // Assert
        assertTrue(saved);
        assertEquals(1, writeSql.size());
        assertTrue(writeSql.get(0).endsWith(" " + COMPOSITE_WHERE));
        List<Object> bindings = writeBindings.get(0);
        assertEquals(Arrays.<Object>asList(2, 1), bindings.subList(bindings.size() - 2, bindings.size()));
        assertEquals(1, count("user_id = 3 and role_id = 2 and status = 'done'"));
        assertEquals(0, count("user_id = 2 and role_id = 1"));
    }

    @Test
    void keyedPivotDeleteUsesIdAfterIdChanged() {
        // Arrange
        createKeyedTable();
        db.seed(KEYED, Map.of("id", 1, "user_id", 1, "role_id", 1, "status", "active"));
        Pivot pivot = Pivot.fromAttributes(user(),
                Map.of("id", 1, "user_id", 1, "role_id", 1, "status", "active"), KEYED, true);
        pivot.setPivotKeys("user_id", "role_id");
        pivot.setAttribute("id", 9);

        // Act
        boolean deleted = pivot.delete();

        // Assert
        assertTrue(deleted);
        assertFalse(pivot.exists());
        assertEquals(1, writeSql.size());
        assertEquals("delete from \"keyed_pivots\" where \"id\" = ?", writeSql.get(0));
        assertEquals(Collections.singletonList(1), writeBindings.get(0));
        assertEquals(0, countKeyed());
    }

    private Pivot membership(Map<String, ?> attributes) {
        Pivot pivot = Pivot.fromAttributes(user(), attributes, ROLE_USER, true);
        pivot.setPivotKeys("user_id", "role_id");
        return pivot;
    }

    private BtmModels.User user() {
        return BtmModels.User.QUERY.on(factory).findOrFail(1);
    }

    private int count(String condition) {
        return ((Number) db.real.scalar("select count(*) from role_user where " + condition)
                .orElseThrow()).intValue();
    }

    private int countKeyed() {
        return ((Number) db.real.scalar("select count(*) from keyed_pivots where id = 1")
                .orElseThrow()).intValue();
    }

    private void createKeyedTable() {
        SQLiteSchema.of(db.real).create(KEYED, t -> {
            t.id();
            t.integer("user_id");
            t.integer("role_id");
            t.string("status");
        });
    }

    // Wraps a connection so every write statement it runs is recorded with its bindings.
    private Connection recording(Connection real) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    if (WRITES.contains(method.getName()) && args != null && args[0] instanceof String) {
                        writeSql.add((String) args[0]);
                        writeBindings.add(bindingsOf(args.length > 1 ? args[1] : null));
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    @SuppressWarnings("unchecked")
    private static List<Object> bindingsOf(Object argument) {
        if (argument instanceof List) {
            return new ArrayList<>((List<Object>) argument);
        }
        return argument == null ? Collections.emptyList() : Arrays.asList((Object[]) argument);
    }
}
