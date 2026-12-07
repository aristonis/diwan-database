package org.aristonis.diwan.database.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.database.sqlite.SQLiteDatabase;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.TransactionScope;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * With thread binding on, a root write on the owner thread joins its {@code transaction(...)}; a
 * scope does not bind.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ThreadBoundTransactionAndroidTest {

    private static final long WAIT_SECONDS = 10;
    private static final String INSERT = "insert into items (name) values ('a')";

    private SQLiteDatabase database;
    private Connection db;

    @Before
    public void open() {
        database = SQLiteDatabase.create(null);
        db = Connection.builder().name("android").driver(AndroidSqliteDriver.of(database)).build();
        db.statement("create table items (id integer primary key autoincrement, name text)");
    }

    @After
    public void closeDatabase() {
        database.close();
    }

    private long count() {
        return ((Number) db.scalar("select count(*) from items").orElseThrow()).longValue();
    }

    @Test
    public void aRootWriteInsideTransactionJoinsAndRollsBackWhenTheCallbackThrows() {
        assertThrows(IllegalStateException.class, () -> db.transaction(tx -> {
            db.insert(INSERT);
            throw new IllegalStateException("undo");
        }));

        assertEquals(0L, count());
    }

    @Test
    public void aRootWriteInsideTransactionJoinsAndCommitsWhenTheCallbackReturns() {
        db.transaction(tx -> {
            db.insert(INSERT);
            return null;
        });

        assertEquals(1L, count());
    }

    @Test
    public void aBeginTransactionScopeDoesNotBindTheThread() {
        TransactionScope scope = db.beginTransaction();
        try {
            assertThrows(IllegalStateException.class, () -> db.insert(INSERT));
        } finally {
            scope.close();
        }

        assertEquals(0L, count());
    }

    @Test
    public void anotherThreadIsNotJoinedAndNotRefused() throws InterruptedException {
        AtomicReference<Integer> otherLevel = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch finished = new CountDownLatch(1);
        Thread other = new Thread(() -> {
            try {
                otherLevel.set(db.transactionLevel());
            } catch (Throwable e) {
                failure.set(e);
            } finally {
                finished.countDown();
            }
        }, "other-thread");

        int ownerLevel = db.transaction(tx -> {
            other.start();
            try {
                assertTrue("the other thread's root call was held back", finished.await(WAIT_SECONDS, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            return db.transactionLevel();
        });
        other.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));

        assertNull(failure.get());
        assertEquals(1, ownerLevel);
        assertEquals(Integer.valueOf(0), otherLevel.get());
    }

    @Test
    public void endingABeginTransactionScopeFromAnotherThreadIsRefused() throws InterruptedException {
        AtomicReference<Throwable> refusal = new AtomicReference<>();
        TransactionScope scope = db.beginTransaction();
        try {
            scope.insert(INSERT);
            Thread other = new Thread(() -> {
                try {
                    scope.commit();
                } catch (Throwable e) {
                    refusal.set(e);
                }
            }, "other-thread");
            other.start();
            other.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
            assertTrue("the other thread did not finish", !other.isAlive());
        } finally {
            scope.close();
        }

        assertTrue(refusal.get() instanceof IllegalStateException);
        assertTrue(refusal.get().getMessage().contains("belongs to thread"));
        assertEquals(0L, count());
    }
}
