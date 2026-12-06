package org.aristonis.diwan.database.android;

import static org.junit.Assert.assertTrue;

import android.database.sqlite.SQLiteDatabase;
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
 * A transaction begun on one thread names that thread when another thread tries to use it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AndroidSessionOwnerTest {

    private static final long WAIT_SECONDS = 10;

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

    @Test
    public void useFromAnotherThreadFailsWithTheMessageNamingTheOwnerThread() throws InterruptedException {
        String ownerName = Thread.currentThread().getName();
        AtomicReference<Throwable> refusal = new AtomicReference<>();
        TransactionScope scope = db.beginTransaction();
        try {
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
        assertTrue(refusal.get().getMessage().contains("belongs to thread " + ownerName));
    }
}
