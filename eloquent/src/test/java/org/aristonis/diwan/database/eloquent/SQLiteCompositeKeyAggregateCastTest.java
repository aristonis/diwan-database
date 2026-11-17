package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.eloquent.casts.Cast;
import org.aristonis.diwan.database.eloquent.casts.Casts;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.aristonis.diwan.database.sqlite.SQLiteQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Relation counts on composite-key models whose key parts differ in type between model and row. */
class SQLiteCompositeKeyAggregateCastTest {

    private static final String DAY_ONE = "2024-01-05";
    private static final String DAY_TWO = "2024-01-06";

    /** A model keyed by account and day, the day cast to a date. */
    static final class Daily extends Model {
        static final ModelQuery<Daily> QUERY = ModelQuery.of(Daily.class, Daily::new);

        @Override
        protected String table() {
            return "dailies";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("account_id", "day");
        }

        @Override
        protected Map<String, Cast<?>> casts() {
            return Collections.<String, Cast<?>>singletonMap("day", Casts.date());
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Daily.class).add("entries", Daily::entries);
        }

        public HasMany<Entry> entries() {
            return hasMany(Entry.class, "account_id", "account_id");
        }
    }

    /** A model keyed by account and a code, whose account may be held as text. */
    static final class Coded extends Model {
        static final ModelQuery<Coded> QUERY = ModelQuery.of(Coded.class, Coded::new);

        @Override
        protected String table() {
            return "codeds";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("account_id", "code");
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Coded.class).add("entries", Coded::entries);
        }

        public HasMany<Entry> entries() {
            return hasMany(Entry.class, "account_id", "account_id");
        }
    }

    /** The related single-key model. */
    static final class Entry extends Model {
        static final ModelQuery<Entry> QUERY = ModelQuery.of(Entry.class, Entry::new);

        @Override
        protected String table() {
            return "entries";
        }
    }

    private SqliteModelDb database;

    @BeforeEach
    void open() throws SQLException {
        database = SqliteModelDb.open();
        database.connection.statement("create table dailies (account_id integer, day text, primary key (account_id, day))");
        database.connection.statement("create table codeds (account_id integer, code integer, primary key (account_id, code))");
        database.connection.statement("create table entries (id integer primary key, account_id integer)");
        database.connection.statement("insert into dailies values (7, ?), (7, ?), (8, ?)", DAY_ONE, DAY_TWO, DAY_ONE);
        database.connection.statement("insert into codeds values (7, 1), (7, 2), (8, 1)");
        database.connection.statement("insert into entries (account_id) values (7), (7), (7), (8)");
    }

    @AfterEach
    void close() throws SQLException {
        database.close();
    }

    private static Map<String, Object> row(Object account, Object second, String name) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("account_id", account);
        row.put(name, second);
        return row;
    }

    @Test
    void loadCountSetsTheCountWhenAKeyPartIsCastToADate() {
        ModelCollection<Daily> all = Daily.QUERY.on(SQLiteQuery.of(database.connection)).hydrate(Arrays.asList(
                row(7L, DAY_ONE, "day"), row(7L, DAY_TWO, "day"), row(8L, DAY_ONE, "day")));

        all.loadCount("entries");

        assertEquals(3, ((Number) all.get(0).getAttribute("entries_count")).intValue());
        assertEquals(3, ((Number) all.get(1).getAttribute("entries_count")).intValue());
        assertEquals(1, ((Number) all.get(2).getAttribute("entries_count")).intValue());
    }

    @Test
    void loadCountSetsTheCountWhenAKeyPartIsNumericTextOnTheModel() {
        ModelCollection<Coded> all = Coded.QUERY.on(SQLiteQuery.of(database.connection)).hydrate(Arrays.asList(
                row("7", 1L, "code"), row("7", 2L, "code"), row("8", 1L, "code")));

        all.loadCount("entries");

        assertEquals(3, ((Number) all.get(0).getAttribute("entries_count")).intValue());
        assertEquals(3, ((Number) all.get(1).getAttribute("entries_count")).intValue());
        assertEquals(1, ((Number) all.get(2).getAttribute("entries_count")).intValue());
    }
}
