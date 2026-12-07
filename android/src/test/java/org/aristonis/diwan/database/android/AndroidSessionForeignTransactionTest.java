package org.aristonis.diwan.database.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayList;
import java.util.List;
import org.aristonis.diwan.database.Connection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** A transaction that raw SQL opens inside a session ends with it; one open before the session is left alone. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AndroidSessionForeignTransactionTest {

    // More nested raw BEGINs than the discard bound (16), so one stays open.
    private static final int FOREIGN_BEGIN_COUNT = 17;

    private SQLiteDatabase database;
    private Connection connection;

    @Before
    public void open() {
        database = SQLiteDatabase.create(null);
        connection = Connection.builder().name("android").driver(AndroidSqliteDriver.of(database)).build();
        database.execSQL("create table notes (id integer primary key, title text)");
    }

    @After
    public void closeDatabase() {
        while (database.inTransaction()) {
            database.endTransaction();
        }
        database.close();
    }

    private long count() {
        return ((Number) connection.scalar("select count(*) from notes").get()).longValue();
    }

    @Test
    public void rawBeginInsideSessionIsRolledBackWhenTheSessionReturns() {
        connection.session(s -> {
            s.unprepared("BEGIN");
            s.insert("insert into notes (id, title) values (1, 'one')");
            return null;
        });

        assertFalse("no transaction is left open", database.inTransaction());
        assertEquals("the row written in it is gone", 0L, count());
    }

    @Test
    public void rawBeginsBeyondTheBoundAreReportedAsCleanupFailure() {
        List<Throwable> cleanupFailures = new ArrayList<>();
        Connection guarded = Connection.builder().name("android").driver(AndroidSqliteDriver.of(database))
                .onCleanupFailure(cleanupFailures::add).build();

        guarded.session(s -> {
            for (int i = 0; i < FOREIGN_BEGIN_COUNT; i++) {
                s.unprepared("BEGIN");
            }
            return null;
        });

        assertEquals("one cleanup failure is reported", 1, cleanupFailures.size());
        assertTrue("the failure is an IllegalStateException",
                cleanupFailures.get(0) instanceof IllegalStateException);
        database.endTransaction();
        assertFalse("the leftover transaction is ended in cleanup", database.inTransaction());
    }

    @Test
    public void transactionOpenedBeforeTheSessionStaysOpenAndUntouched() {
        database.beginTransaction();

        connection.session(s -> {
            s.insert("insert into notes (id, title) values (1, 'one')");
            return null;
        });

        assertTrue("the caller's transaction is still open", database.inTransaction());
        assertEquals("its row is still visible inside it", 1L, count());
        database.endTransaction();
        assertEquals("ending it without success discards the row", 0L, count());
    }
}
