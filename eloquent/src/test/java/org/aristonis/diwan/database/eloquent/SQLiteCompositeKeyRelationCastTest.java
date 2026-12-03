package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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

/** Relations over composite keys whose day part is cast to a date on the parent and held as text on the child. */
class SQLiteCompositeKeyRelationCastTest {

    private static final String DAY_ONE = "2024-01-05";
    private static final String DAY_TWO = "2024-01-06";

    /** A parent account and day, keyed by both columns, the day cast to a date. */
    static final class DayAccount extends Model {
        static final ModelQuery<DayAccount> QUERY = ModelQuery.of(DayAccount.class, DayAccount::new);

        @Override
        protected String table() {
            return "day_accounts";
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
            return RelationMap.of(DayAccount.class).add("entries", DayAccount::entries);
        }

        /** The entries that share this account and day. */
        public HasMany<Entry> entries() {
            return hasMany(Entry.class, Arrays.asList("account_id", "day"), Arrays.asList("account_id", "day"));
        }
    }

    /** A single-key entry whose account and day are stored as integer and text. */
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
        database.connection.statement("create table day_accounts (account_id integer, day text,"
                + " primary key (account_id, day))");
        database.connection.statement("create table entries (id integer primary key, account_id integer,"
                + " day text, label text)");
    }

    @AfterEach
    void close() throws SQLException {
        database.close();
    }

    /** Stores parents (7, DAY_ONE), (7, DAY_TWO), (8, DAY_ONE) and four entries on those days. */
    private void seed() {
        database.connection.statement("insert into day_accounts values (7, ?), (7, ?), (8, ?)", DAY_ONE, DAY_TWO,
                DAY_ONE);
        database.connection.statement("insert into entries (account_id, day, label) values"
                + " (7, ?, 'a'), (7, ?, 'b'), (7, ?, 'c'), (8, ?, 'd')", DAY_ONE, DAY_ONE, DAY_TWO, DAY_ONE);
    }

    /** Returns the sorted labels of the entries. */
    private static List<String> labelsOf(Iterable<? extends Model> entries) {
        List<String> labels = new ArrayList<>();
        for (Model entry : entries) {
            labels.add((String) entry.getAttribute("label"));
        }
        Collections.sort(labels);
        return labels;
    }

    @Test
    void eagerWithEntriesMatchesEachCastDayByItsText() {
        seed();
        ModelCollection<DayAccount> accounts = DayAccount.QUERY.on(SQLiteQuery.of(database.connection)).query()
                .with("entries").orderBy("account_id").orderBy("day").get();

        assertEquals(3, accounts.size());
        assertEquals(Arrays.asList("a", "b"), labelsOf((ModelCollection<?>) accounts.get(0).getRelation("entries")));
        assertEquals(Collections.singletonList("c"),
                labelsOf((ModelCollection<?>) accounts.get(1).getRelation("entries")));
        assertEquals(Collections.singletonList("d"),
                labelsOf((ModelCollection<?>) accounts.get(2).getRelation("entries")));
    }

    @Test
    void lazyEntriesMatchesEachCastDayByItsText() {
        seed();
        ModelCollection<DayAccount> accounts = DayAccount.QUERY.on(SQLiteQuery.of(database.connection)).query()
                .orderBy("account_id").orderBy("day").get();

        assertEquals(3, accounts.size());
        assertEquals(Arrays.asList("a", "b"), labelsOf(accounts.get(0).entries().getResults()));
        assertEquals(Collections.singletonList("c"), labelsOf(accounts.get(1).entries().getResults()));
        assertEquals(Collections.singletonList("d"), labelsOf(accounts.get(2).entries().getResults()));
    }
}
