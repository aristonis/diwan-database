package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.eloquent.casts.Cast;
import org.aristonis.diwan.database.eloquent.casts.Casts;
import org.aristonis.diwan.database.eloquent.relations.HasMany;
import org.aristonis.diwan.database.eloquent.relations.RelationMap;
import org.aristonis.diwan.database.pgsql.PostgresQuery;
import org.aristonis.diwan.database.pgsql.fixtures.PostgresServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Date-time keys cast on the parent only, matched against {@code timestamp} and {@code timestamptz}
 * child columns on PostgreSQL, single and composite, also under a non-UTC session zone; skipped
 * without a server.
 */
class PostgresCompositeKeyRelationCastTest {

    private static final String TIME_ONE = "2024-01-05 10:00:00";
    private static final String TIME_TWO = "2024-01-06 11:30:00";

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

    /** A single-key log whose account and opening time are stored as integer and timestamp. */
    static final class TimedLog extends Model {
        static final ModelQuery<TimedLog> QUERY = ModelQuery.of(TimedLog.class, TimedLog::new);

        @Override
        protected String table() {
            return "timed_logs";
        }
    }

    /** A parent keyed by one cast date-time column. */
    static final class StampedAccount extends Model {
        static final ModelQuery<StampedAccount> QUERY =
                ModelQuery.of(StampedAccount.class, StampedAccount::new);

        @Override
        protected String table() {
            return "stamped_accounts";
        }

        @Override
        protected String primaryKey() {
            return "opened_at";
        }

        @Override
        protected String keyType() {
            return "string";
        }

        @Override
        protected boolean incrementing() {
            return false;
        }

        @Override
        protected Map<String, Cast<?>> casts() {
            return Collections.<String, Cast<?>>singletonMap("opened_at", Casts.datetime());
        }

        @Override
        protected RelationMap<?> relations() {
            return RelationMap.of(StampedAccount.class).add("logs", StampedAccount::logs);
        }

        /** The logs opened at this account's time. */
        public HasMany<TimedLog> logs() {
            return hasMany(TimedLog.class, "opened_at", "opened_at");
        }
    }

    /** The composite-key parent over timestamptz columns. */
    static final class ZonedAccount extends Model {
        static final ModelQuery<ZonedAccount> QUERY = ModelQuery.of(ZonedAccount.class, ZonedAccount::new);

        @Override
        protected String table() {
            return "zoned_accounts";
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
            return RelationMap.of(ZonedAccount.class).add("logs", ZonedAccount::logs);
        }

        /** The logs that share this account and opening time. */
        public HasMany<ZonedLog> logs() {
            return hasMany(ZonedLog.class, Arrays.asList("account_id", "opened_at"),
                    Arrays.asList("account_id", "opened_at"));
        }
    }

    /** A log whose opening time is a timestamptz. */
    static final class ZonedLog extends Model {
        static final ModelQuery<ZonedLog> QUERY = ModelQuery.of(ZonedLog.class, ZonedLog::new);

        @Override
        protected String table() {
            return "zoned_logs";
        }
    }

    private Connection connection;

    @BeforeEach
    void open() {
        connection = PostgresServer.newDatabase();
        connection.statement("create table timed_accounts (account_id integer, opened_at timestamp,"
                + " primary key (account_id, opened_at))");
        connection.statement("create table timed_logs (id serial primary key, account_id integer,"
                + " opened_at timestamp, label text)");
    }

    private static List<String> labelsOf(Iterable<? extends Model> logs) {
        List<String> labels = new ArrayList<>();
        for (Model log : logs) {
            labels.add((String) log.getAttribute("label"));
        }
        Collections.sort(labels);
        return labels;
    }

    @Test
    void eagerWithLogsMatchesEachCastDateTimeByItsTimestamp() {
        connection.statement("insert into timed_accounts values (7, ?::timestamp), (7, ?::timestamp),"
                + " (8, ?::timestamp)", TIME_ONE, TIME_TWO, TIME_ONE);
        connection.statement("insert into timed_logs (account_id, opened_at, label) values"
                + " (7, ?::timestamp, 'a'), (7, ?::timestamp, 'b'), (7, ?::timestamp, 'c'),"
                + " (8, ?::timestamp, 'd')", TIME_ONE, TIME_ONE, TIME_TWO, TIME_ONE);

        ModelCollection<TimedAccount> accounts = TimedAccount.QUERY.on(PostgresQuery.of(connection)).query()
                .with("logs").orderBy("account_id").orderBy("opened_at").get();

        assertEquals(3, accounts.size());
        assertEquals(Arrays.asList("a", "b"), labelsOf((ModelCollection<?>) accounts.get(0).getRelation("logs")));
        assertEquals(Collections.singletonList("c"),
                labelsOf((ModelCollection<?>) accounts.get(1).getRelation("logs")));
        assertEquals(Collections.singletonList("d"),
                labelsOf((ModelCollection<?>) accounts.get(2).getRelation("logs")));
    }

    @Test
    void singleCastDateTimeKeyMatchesEagerAndLazy() {
        connection.statement("create table stamped_accounts (opened_at timestamp primary key)");
        connection.statement("insert into stamped_accounts values (?::timestamp), (?::timestamp)",
                TIME_ONE, TIME_TWO);
        connection.statement("insert into timed_logs (account_id, opened_at, label) values"
                + " (1, ?::timestamp, 'a'), (1, ?::timestamp, 'b'), (1, ?::timestamp, 'c')",
                TIME_ONE, TIME_ONE, TIME_TWO);

        ModelCollection<StampedAccount> accounts = StampedAccount.QUERY.on(PostgresQuery.of(connection))
                .query().with("logs").orderBy("opened_at").get();

        assertEquals(2, accounts.size());
        assertEquals(Arrays.asList("a", "b"), labelsOf((ModelCollection<?>) accounts.get(0).getRelation("logs")));
        assertEquals(Collections.singletonList("c"),
                labelsOf((ModelCollection<?>) accounts.get(1).getRelation("logs")));
        assertEquals(Arrays.asList("a", "b"), labelsOf(accounts.get(0).logs().getResults()));
        assertEquals(Collections.singletonList("c"), labelsOf(accounts.get(1).logs().getResults()));
    }

    @Test
    void eagerWithLogsMatchesCastDateTimeAgainstTimestamptzColumns() {
        connection.statement("create table zoned_accounts (account_id integer, opened_at timestamptz,"
                + " primary key (account_id, opened_at))");
        connection.statement("create table zoned_logs (id serial primary key, account_id integer,"
                + " opened_at timestamptz, label text)");
        connection.statement("insert into zoned_accounts values (7, ?::timestamptz), (7, ?::timestamptz)",
                TIME_ONE + "+00", TIME_TWO + "+00");
        connection.statement("insert into zoned_logs (account_id, opened_at, label) values"
                + " (7, ?::timestamptz, 'a'), (7, ?::timestamptz, 'b')", TIME_ONE + "+00", TIME_TWO + "+00");

        ModelCollection<ZonedAccount> accounts = ZonedAccount.QUERY.on(PostgresQuery.of(connection)).query()
                .with("logs").orderBy("opened_at").get();

        assertEquals(2, accounts.size());
        assertEquals(Collections.singletonList("a"),
                labelsOf((ModelCollection<?>) accounts.get(0).getRelation("logs")));
        assertEquals(Collections.singletonList("b"),
                labelsOf((ModelCollection<?>) accounts.get(1).getRelation("logs")));
    }

    @Test
    void eagerWithLogsIgnoresNeighbourTimesUnderANonUtcSessionZone() {
        connection.statement("set time zone 'Asia/Riyadh'");
        connection.statement("insert into timed_accounts values (7, ?::timestamp), (7, ?::timestamp)",
                "2024-01-05 10:00:00", "2024-01-05 13:00:00");
        connection.statement("insert into timed_logs (account_id, opened_at, label) values"
                + " (7, ?::timestamp, 'early'), (7, ?::timestamp, 'late')",
                "2024-01-05 10:00:00", "2024-01-05 13:00:00");

        ModelCollection<TimedAccount> accounts = TimedAccount.QUERY.on(PostgresQuery.of(connection))
                .query().with("logs").orderBy("opened_at").get();

        assertEquals(2, accounts.size());
        assertEquals(Collections.singletonList("early"),
                labelsOf((ModelCollection<?>) accounts.get(0).getRelation("logs")));
        assertEquals(Collections.singletonList("late"),
                labelsOf((ModelCollection<?>) accounts.get(1).getRelation("logs")));
    }
}
