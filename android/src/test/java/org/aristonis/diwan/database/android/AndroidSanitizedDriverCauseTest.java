package org.aristonis.diwan.database.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import java.io.PrintWriter;
import java.io.StringWriter;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.ConnectionBuilder;
import org.aristonis.diwan.database.exception.DriverException;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.exception.UniqueConstraintViolationException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AndroidSanitizedDriverCauseTest {

    private static final String SECRET = "x@y.test";
    private static final String INSERT = "insert into users (email) values (?)";

    private static String printed(Throwable error) {
        StringWriter text = new StringWriter();
        error.printStackTrace(new PrintWriter(text));
        return text.toString();
    }

    private static boolean holdsSqliteException(Throwable root) {
        if (root == null) {
            return false;
        }
        if (root instanceof SQLiteException) {
            return true;
        }
        for (Throwable suppressed : root.getSuppressed()) {
            if (holdsSqliteException(suppressed)) {
                return true;
            }
        }
        return holdsSqliteException(root.getCause());
    }

    private static Connection connect(SQLiteDatabase database, boolean sanitize) {
        ConnectionBuilder builder = Connection.builder().name("android")
                .driver(AndroidSqliteDriver.of(database));
        if (sanitize) {
            builder.sanitizeDriverCause(true);
        }
        Connection db = builder.build();
        db.statement("create table users (email text unique)");
        db.insert(INSERT, SECRET);
        return db;
    }

    @Test
    public void sanitizedTraceLeavesTheValueOutOfThePrintedStack() {
        SQLiteDatabase database = SQLiteDatabase.create(null);
        Connection db = connect(database, true);

        QueryException error = assertThrows(QueryException.class, () -> db.insert(INSERT, SECRET));

        assertFalse(printed(error).contains(SECRET));
        database.close();
    }

    @Test
    public void sanitizedCauseChainHoldsNoSqliteException() {
        SQLiteDatabase database = SQLiteDatabase.create(null);
        Connection db = connect(database, true);

        QueryException error = assertThrows(QueryException.class, () -> db.insert(INSERT, SECRET));

        assertFalse(holdsSqliteException(error));
        database.close();
    }

    @Test
    public void sanitizedFailureKeepsTheErrorCodeAndTheDatabaseMessage() {
        SQLiteDatabase rawDatabase = SQLiteDatabase.create(null);
        Connection plain = connect(rawDatabase, false);
        QueryException before = assertThrows(QueryException.class, () -> plain.insert(INSERT, SECRET));
        SQLiteDatabase database = SQLiteDatabase.create(null);
        Connection db = connect(database, true);

        QueryException error = assertThrows(QueryException.class, () -> db.insert(INSERT, SECRET));

        assertTrue(error instanceof UniqueConstraintViolationException);
        DriverException failure = (DriverException) error.getCause();
        DriverException rawFailure = (DriverException) before.getCause();
        assertNotNull(failure.databaseMessage().orElse(null));
        assertTrue(failure.databaseMessage().orElse("").contains("UNIQUE"));
        assertEquals(rawFailure.error().code(), failure.error().code());
        rawDatabase.close();
        database.close();
    }

    @Test
    public void defaultKeepsTheRawSqliteExceptionAsTheCause() {
        SQLiteDatabase database = SQLiteDatabase.create(null);
        Connection db = connect(database, false);

        UniqueConstraintViolationException error = assertThrows(UniqueConstraintViolationException.class,
                () -> db.insert(INSERT, SECRET));

        Throwable cause = error.getCause().getCause();
        assertTrue(cause instanceof SQLiteException);
        database.close();
    }
}
