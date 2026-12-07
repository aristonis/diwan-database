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
    private static final String TIME_ONE = "2024-01-05 10:00:00";
    private static final String TIME_TWO = "2024-01-06 11:30:00";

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

    /** A parent account and opening time, keyed by both columns, the time cast to a date-time. */
    static final class TimedAccount extends Model {
        static final ModelQuery<TimedAccount> QUERY = ModelQuery.of(TimedAccount.class, TimedAccount::new);

        @Override
        protected String table() {
            return "timed_accounts";
        }

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("account_id", "opened_at");
        }

        @Override
        protected Map<String, Cast<?>> casts() {
            return Collections.<String, Cast<?>>singletonMap("opened_at", Casts.datetime());
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(TimedAccount.class).add("logs", TimedAccount::logs);
        }

        /** The logs that share this account and opening time. */
        public HasMany<TimedLog> logs() {
            return hasMany(TimedLog.class, Arrays.asList("account_id", "opened_at"),
                    Arrays.asList("account_id", "opened_at"));
        }
    }

    /** A parent keyed by one date-time column that is cast to a date-time. */
    static final class Moment extends Model {
        static final ModelQuery<Moment> QUERY = ModelQuery.of(Moment.class, Moment::new);

        @Override
        protected String table() {
            return "moments";
        }

        @Override
        protected Map<String, Cast<?>> casts() {
            return Collections.<String, Cast<?>>singletonMap("opened_at", Casts.datetime());
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(Moment.class).add("logs", Moment::logs);
        }

        /** The logs opened at this moment. */
        public HasMany<TimedLog> logs() {
            return hasMany(TimedLog.class, "opened_at", "opened_at");
        }
    }

    /** A single-key log whose account and opening time are stored as integer and text. */
    static final class TimedLog extends Model {
        static final ModelQuery<TimedLog> QUERY = ModelQuery.of(TimedLog.class, TimedLog::new);

        @Override
        protected String table() {
            return "timed_logs";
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
        database.connection.statement("create table timed_accounts (account_id integer, opened_at text,"
                + " primary key (account_id, opened_at))");
        database.connection.statement("create table moments (id integer primary key, opened_at text)");
        database.connection.statement("create table timed_logs (id integer primary key, account_id integer,"
                + " opened_at text, label text)");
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

    /** Stores parents (7, T_ONE), (7, T_TWO), (8, T_ONE) and four logs on those times. */
    private void seedTimed() {
        database.connection.statement("insert into timed_accounts values (7, ?), (7, ?), (8, ?)", TIME_ONE,
                TIME_TWO, TIME_ONE);
        database.connection.statement("insert into timed_logs (account_id, opened_at, label) values"
                + " (7, ?, 'a'), (7, ?, 'b'), (7, ?, 'c'), (8, ?, 'd')", TIME_ONE, TIME_ONE, TIME_TWO, TIME_ONE);
    }

    @Test
    void eagerWithLogsMatchesEachCastDateTimeByItsText() {
        seedTimed();
        ModelCollection<TimedAccount> accounts = TimedAccount.QUERY.on(SQLiteQuery.of(database.connection)).query()
                .with("logs").orderBy("account_id").orderBy("opened_at").get();

        assertEquals(3, accounts.size());
        assertEquals(Arrays.asList("a", "b"), labelsOf((ModelCollection<?>) accounts.get(0).getRelation("logs")));
        assertEquals(Collections.singletonList("c"),
                labelsOf((ModelCollection<?>) accounts.get(1).getRelation("logs")));
        assertEquals(Collections.singletonList("d"),
                labelsOf((ModelCollection<?>) accounts.get(2).getRelation("logs")));
    }

    @Test
    void lazyLogsMatchesEachCastDateTimeByItsText() {
        seedTimed();
        ModelCollection<TimedAccount> accounts = TimedAccount.QUERY.on(SQLiteQuery.of(database.connection)).query()
                .orderBy("account_id").orderBy("opened_at").get();

        assertEquals(3, accounts.size());
        assertEquals(Arrays.asList("a", "b"), labelsOf(accounts.get(0).logs().getResults()));
        assertEquals(Collections.singletonList("c"), labelsOf(accounts.get(1).logs().getResults()));
        assertEquals(Collections.singletonList("d"), labelsOf(accounts.get(2).logs().getResults()));
    }

    @Test
    void eagerSingleKeyDateTimeCastOnParentMatchesTextChildren() {
        database.connection.statement("insert into moments (id, opened_at) values (1, ?), (2, ?)", TIME_ONE,
                TIME_TWO);
        database.connection.statement("insert into timed_logs (account_id, opened_at, label) values"
                + " (7, ?, 'a'), (7, ?, 'b'), (7, ?, 'c')", TIME_ONE, TIME_ONE, TIME_TWO);
        ModelCollection<Moment> moments = Moment.QUERY.on(SQLiteQuery.of(database.connection)).query()
                .with("logs").orderBy("id").get();

        assertEquals(2, moments.size());
        assertEquals(Arrays.asList("a", "b"), labelsOf((ModelCollection<?>) moments.get(0).getRelation("logs")));
        assertEquals(Collections.singletonList("c"),
                labelsOf((ModelCollection<?>) moments.get(1).getRelation("logs")));
    }

    @Test
    void eagerKeepsBothSpellingsOfOneUncastMoment() {
        database.connection.statement("insert into moments (id, opened_at) values (1, ?), (2, ?)",
                "2024-01-01T10:00:00", "2024-01-01 10:00:00");
        database.connection.statement("insert into timed_logs (account_id, opened_at, label) values"
                + " (7, ?, 'a'), (7, ?, 'b')", "2024-01-01T10:00:00", "2024-01-01 10:00:00");
        ModelCollection<PlainMoment> moments = PlainMoment.QUERY.on(SQLiteQuery.of(database.connection)).query()
                .with("logs").orderBy("id").get();

        // Both spellings are one moment, so each parent sees both logs and none is dropped
        assertEquals(2, moments.size());
        assertEquals(Arrays.asList("a", "b"), labelsOf((ModelCollection<?>) moments.get(0).getRelation("logs")));
        assertEquals(Arrays.asList("a", "b"), labelsOf((ModelCollection<?>) moments.get(1).getRelation("logs")));
    }

    /** A parent keyed by one text date-time column with no cast. */
    static final class PlainMoment extends Model {
        static final ModelQuery<PlainMoment> QUERY = ModelQuery.of(PlainMoment.class, PlainMoment::new);

        @Override
        protected String table() {
            return "moments";
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(PlainMoment.class).add("logs", PlainMoment::logs);
        }

        /** The logs opened at this moment. */
        public HasMany<TimedLog> logs() {
            return hasMany(TimedLog.class, "opened_at", "opened_at");
        }
    }
}
