package org.aristonis.diwan.database.eloquent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import org.aristonis.diwan.database.pgsql.PostgresQuery;
import org.aristonis.diwan.database.query.QueryFactory;
import org.aristonis.diwan.database.sqlite.SQLiteQuery;
import org.junit.jupiter.api.Test;

/** The SQL text, bindings and query counts of composite-key finders on the SQLite and PostgreSQL grammars. */
class CompositeKeySqlTest {

    private static final String TABLE = "\"product_level_prices\"";
    private static final String PRODUCT = TABLE + ".\"product_id\"";
    private static final String LEVEL = TABLE + ".\"level_id\"";
    private static final String PAIR = "(" + PRODUCT + " = ? and " + LEVEL + " = ?)";
    private static final String SELECT = "select * from " + TABLE;
    private static final int SQLITE_LIMIT = 900;
    private static final int POSTGRES_LIMIT = 10_000;

    /** A model whose key is the product and level columns. */
    static final class ProductLevelPrice extends Model {
        static final ModelQuery<ProductLevelPrice> QUERY =
                ModelQuery.of(ProductLevelPrice.class, ProductLevelPrice::new);

        @Override
        protected List<String> compositeKey() {
            return Arrays.asList("product_id", "level_id");
        }
    }

    /** One recording connection with the query factory of one grammar. */
    private static final class Env {
        final FakeDb fake = new FakeDb();
        final QueryFactory db;

        Env(boolean isPostgres) {
            db = isPostgres ? PostgresQuery.of(fake.connection) : SQLiteQuery.of(fake.connection);
        }

        EloquentBuilder<ProductLevelPrice> query() {
            return ProductLevelPrice.QUERY.on(db).query();
        }
    }

    private static void onBothGrammars(Consumer<Env> check) {
        check.accept(new Env(false));
        check.accept(new Env(true));
    }

    private static List<CompositeKey> keys(int count) {
        List<CompositeKey> keys = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            keys.add(CompositeKey.of(i, 1));
        }
        return keys;
    }

    @Test
    void oneKeyFindWritesAndPerColumn() {
        onBothGrammars(env -> {
            env.query().find(CompositeKey.of(7, 3));

            assertEquals(1, env.fake.calls.size());
            assertEquals(SELECT + " where " + PRODUCT + " = ? and " + LEVEL + " = ? limit 1", env.fake.last().sql());
            assertEquals(Arrays.<Object>asList(7, 3), env.fake.last().bindings());
        });
    }

    @Test
    void twoKeysWriteOrOfAnds() {
        onBothGrammars(env -> {
            EloquentBuilder<ProductLevelPrice> query =
                    env.query().whereKey(Arrays.asList(CompositeKey.of(7, 3), CompositeKey.of(8, 3)));

            assertEquals(SELECT + " where (" + PAIR + " or " + PAIR + ")", query.toSql());
            assertEquals(Arrays.<Object>asList(7, 3, 8, 3), query.getBindings());
        });
    }

    @Test
    void oneKeyCollectionTakesTheGroupForm() {
        onBothGrammars(env -> {
            EloquentBuilder<ProductLevelPrice> query =
                    env.query().whereKey(Collections.singletonList(CompositeKey.of(7, 3)));

            assertEquals(SELECT + " where (" + PAIR + ")", query.toSql());
            assertEquals(Arrays.<Object>asList(7, 3), query.getBindings());
        });
    }

    @Test
    void whereKeyNotWrapsGroupInNot() {
        onBothGrammars(env -> {
            EloquentBuilder<ProductLevelPrice> query = env.query().whereKeyNot(CompositeKey.of(7, 3));

            assertEquals(SELECT + " where not " + PAIR, query.toSql());
            assertEquals(Arrays.<Object>asList(7, 3), query.getBindings());
        });
    }

    @Test
    void whereKeyNotOfTwoKeysWritesOrGroupUnderNot() {
        onBothGrammars(env -> {
            EloquentBuilder<ProductLevelPrice> query =
                    env.query().whereKeyNot(Arrays.asList(CompositeKey.of(7, 3), CompositeKey.of(8, 3)));

            assertEquals(SELECT + " where not (" + PAIR + " or " + PAIR + ")", query.toSql());
            assertEquals(Arrays.<Object>asList(7, 3, 8, 3), query.getBindings());
        });
    }

    @Test
    void noRowValueInSyntax() {
        onBothGrammars(env -> {
            String sql = env.query().whereKey(Arrays.asList(CompositeKey.of(7, 3), CompositeKey.of(8, 3))).toSql();
            String negated = env.query().whereKeyNot(Arrays.asList(CompositeKey.of(7, 3), CompositeKey.of(8, 3)))
                    .toSql();

            assertFalse(sql.contains(") in ("));
            assertFalse(negated.contains(") in ("));
            assertFalse(sql.contains(" in "));
        });
    }

    @Test
    void emptyListWritesZeroEqualsOne() {
        onBothGrammars(env -> {
            EloquentBuilder<ProductLevelPrice> query = env.query().whereKey(Collections.emptyList());

            assertEquals(SELECT + " where 0 = 1", query.toSql());
            assertTrue(query.getBindings().isEmpty());
        });
    }

    @Test
    void whereKeyNotEmptyWritesOneEqualsOne() {
        onBothGrammars(env -> {
            EloquentBuilder<ProductLevelPrice> query = env.query().whereKeyNot(Collections.emptyList());

            assertEquals(SELECT + " where 1 = 1", query.toSql());
            assertTrue(query.getBindings().isEmpty());
        });
    }

    @Test
    void duplicatesRemovedBeforeChunking() {
        onBothGrammars(env -> {
            env.query().findMany(Arrays.asList(CompositeKey.of(7, 3), CompositeKey.of(7, 3),
                    CompositeKey.of(7L, 3L), CompositeKey.of(8, 3)));

            assertEquals(1, env.fake.calls.size());
            assertEquals(SELECT + " where (" + PAIR + " or " + PAIR + ")", env.fake.last().sql());
            assertEquals(Arrays.<Object>asList(7, 3, 8, 3), env.fake.last().bindings());
        });
    }

    @Test
    void emptyCollectionRunsNoQuery() {
        onBothGrammars(env -> {
            ModelCollection<ProductLevelPrice> found = env.query().findMany(Collections.emptyList());

            assertTrue(found.isEmpty());
            assertTrue(env.fake.calls.isEmpty());
        });
    }

    @Test
    void chunkWithoutOrderOrdersByEveryKeyColumn() {
        onBothGrammars(env -> {
            env.query().chunk(2, models -> true);

            assertEquals(SELECT + " order by " + PRODUCT + " asc, " + LEVEL + " asc limit 2 offset 0",
                    env.fake.last().sql());
        });
    }

    @Test
    void findMany1000KeysOnSqliteRunsThreeQueries() {
        Env env = new Env(false);

        env.query().findMany(keys(1000));

        assertEquals(Arrays.asList(900, 900, 200), bindingCounts(env));
        assertTrue(bindingCounts(env).stream().allMatch(count -> count <= SQLITE_LIMIT));
    }

    @Test
    void baseBindingShrinksChunkTo449Keys() {
        Env env = new Env(false);

        env.query().where("price", ">", 0).findMany(keys(1000));

        assertEquals(Arrays.asList(899, 899, 205), bindingCounts(env));
        assertEquals(Arrays.<Object>asList(0, 1, 1, 2, 1), env.fake.calls.get(0).bindings().subList(0, 5));
    }

    @Test
    void findMany5001KeysOnPostgresRunsTwoQueries() {
        Env env = new Env(true);

        env.query().findMany(keys(5001));

        assertEquals(Arrays.asList(POSTGRES_LIMIT, 2), bindingCounts(env));
    }

    @Test
    void whereKeyOver450KeysOnSqliteThrowsNamingLimit900() {
        Env env = new Env(false);
        EloquentBuilder<ProductLevelPrice> query = env.query();

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> query.whereKey(keys(451)));

        assertEquals("whereKey needs 902 bindings, over the limit of 900 per query;"
                + " use findMany or destroy, which split the keys", refused.getMessage());
        assertTrue(query.getBindings().isEmpty());
    }

    @Test
    void whereKeyOfExactly450KeysOnSqliteIsAccepted() {
        Env env = new Env(false);

        EloquentBuilder<ProductLevelPrice> query = env.query().whereKey(keys(450));

        assertEquals(SQLITE_LIMIT, query.getBindings().size());
    }

    private static List<Integer> bindingCounts(Env env) {
        List<Integer> counts = new ArrayList<>();
        for (FakeDb.Call call : env.fake.calls) {
            counts.add(call.bindings().size());
        }
        return counts;
    }
}
