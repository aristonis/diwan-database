package org.aristonis.diwan.database.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.database.sqlite.SQLiteDatabase;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.schema.Schema;
import org.aristonis.diwan.database.sqlite.SQLiteSchema;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** A boolean column added to an existing table carries its 0/1 check on the Android SQLite. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AndroidBooleanCheckTest {

    @Test
    public void aBooleanAddedToAnExistingTableRefusesTwo() {
        SQLiteDatabase database = SQLiteDatabase.create(null);
        Connection db = Connection.builder().name("android").driver(AndroidSqliteDriver.of(database)).build();
        Schema schema = SQLiteSchema.of(db);
        schema.create("flags", table -> table.id());
        db.insert("insert into flags (id) values (1)");

        schema.table("flags", table -> table.booleanColumn("active").defaultValue(false));

        String sql = db.scalar("select sql from sqlite_master where name = 'flags'").get().toString();
        assertTrue(sql.contains("check (\"active\" in (0, 1))"));
        assertEquals(0, ((Number) db.scalar("select active from flags where id = 1").get()).intValue());
        db.insert("insert into flags (id, active) values (2, 1)");
        assertThrows(QueryException.class, () -> db.insert("insert into flags (id, active) values (3, 2)"));
    }
}
