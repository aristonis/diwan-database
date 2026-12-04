package org.aristonis.diwan.database.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

import android.database.sqlite.SQLiteDatabase;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.TransactionIsolation;
import org.aristonis.diwan.database.TransactionOptions;
import org.aristonis.diwan.database.exception.QueryException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * A read-only transaction sets {@code PRAGMA query_only} after it begins and clears it before it ends, and an
 * isolation level runs the callback like a plain transaction.
 *
 * <p>The failure of the clearing statement before commit cannot be injected here: {@code SQLiteDatabase} is a
 * framework class with no seam, and closing it inside the callback also fails {@code endTransaction}. The
 * reachable paths are tested instead: commit, rollback and a failing callback each leave the flag cleared.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AndroidTransactionSettingsTest {

    private SQLiteDatabase database;
    private Connection db;

    @Before
    public void openDatabase() {
        database = SQLiteDatabase.create(null);
        db = Connection.builder().name("android").driver(AndroidSqliteDriver.of(database)).build();
        db.statement("create table items (id integer primary key, name text)");
    }

    @After
    public void closeDatabase() {
        database.close();
    }

    private long queryOnly() {
        return ((Number) db.scalar("pragma query_only").get()).longValue();
    }

    private long count() {
        return ((Number) db.scalar("select count(*) from items").get()).longValue();
    }

    @Test
    public void readOnlyTransactionRefusesAnInsert() {
        assertThrows(QueryException.class, () -> db.transaction(tx -> {
            tx.insert("insert into items (name) values (?)", "a");
            return null;
        }, TransactionOptions.readOnly()));

        assertEquals(0L, count());
    }

    @Test
    public void readOnlyTransactionIsQueryOnlyInsideAndClearedAfterCommit() {
        long inside = db.transaction(tx -> ((Number) tx.scalar("pragma query_only").get()).longValue(),
                TransactionOptions.readOnly());

        assertEquals("inside", 1L, inside);
        assertEquals("after commit", 0L, queryOnly());
    }

    @Test
    public void readOnlyTransactionIsClearedAfterTheRefusedInsertRollsBack() {
        assertThrows(QueryException.class, () -> db.transaction(tx -> {
            tx.insert("insert into items (name) values (?)", "a");
            return null;
        }, TransactionOptions.readOnly()));

        assertEquals("after rollback", 0L, queryOnly());
        db.insert("insert into items (name) values (?)", "b");
        assertEquals("writes work again", 1L, count());
    }

    @Test
    public void readOnlyTransactionIsClearedAfterAThrowingCallback() {
        assertThrows(IllegalStateException.class, () -> db.transaction(tx -> {
            throw new IllegalStateException("boom");
        }, TransactionOptions.readOnly()));

        assertEquals("after callback failure", 0L, queryOnly());
        assertFalse("nothing left open", database.inTransaction());
    }

    @Test
    public void everyIsolationLevelRunsTheCallbackAndCommitsLikeAPlainTransaction() {
        for (TransactionIsolation level : TransactionIsolation.values()) {
            String name = level.name();

            String result = db.transaction(tx -> {
                tx.insert("insert into items (name) values (?)", name);
                return "ran " + name;
            }, TransactionOptions.isolation(level));

            assertEquals(name, "ran " + name, result);
            assertEquals(name, 0L, queryOnly());
            assertFalse(name, database.inTransaction());
        }
        assertEquals(TransactionIsolation.values().length, count());
    }

    @Test
    public void everyIsolationLevelRollsBackAThrowingCallback() {
        for (TransactionIsolation level : TransactionIsolation.values()) {
            assertThrows(level.name(), IllegalStateException.class, () -> db.transaction(tx -> {
                tx.insert("insert into items (name) values (?)", "x");
                throw new IllegalStateException("boom");
            }, TransactionOptions.isolation(level)));
        }

        assertEquals(0L, count());
        assertFalse(database.inTransaction());
    }
}
