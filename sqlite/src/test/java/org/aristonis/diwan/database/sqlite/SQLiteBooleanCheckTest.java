package org.aristonis.diwan.database.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.aristonis.diwan.database.Connection;
import org.aristonis.diwan.database.exception.QueryException;
import org.aristonis.diwan.database.schema.Schema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

/** The 0/1 check on a new SQLite boolean column, and what a rebuild does with old columns. */
class SQLiteBooleanCheckTest {

    @TempDir
    Path folder;

    private Connection db;
    private Schema schema;
    /** A grammar for SQLite 3.22, which has no native rename, so a rename takes the rebuild path. */
    private Schema old;

    @BeforeEach
    void openDatabase() {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + folder.resolve("flags.db"));
        db = Connection.builder().name("sqlite").dataSource(dataSource).build();
        schema = SQLiteSchema.of(db);
        old = Schema.of(db, new SQLiteSchemaGrammar("3.22.0"));
    }

    private long number(String sql) {
        return ((Number) db.scalar(sql).get()).longValue();
    }

    private String sql(String table) {
        return db.scalar("select sql from sqlite_master where name = '" + table + "'").get().toString();
    }

    @Test
    void aNewBooleanColumnIsWrittenWithTheZeroOneCheck() {
        schema.create("flags", table -> {
            table.id();
            table.booleanColumn("a");
            table.booleanColumn("b").nullable();
        });

        assertTrue(sql("flags").contains("\"a\" tinyint(1) not null check (\"a\" in (0, 1))"));
        assertTrue(sql("flags").contains("\"b\" tinyint(1) check (\"b\" in (0, 1))"));
    }

    @Test
    void aCreatedBooleanTakesZeroOneNullAndBooleansButRefusesTwo() {
        schema.create("flags", table -> {
            table.id();
            table.booleanColumn("a");
            table.booleanColumn("b").nullable();
        });

        db.insert("insert into flags (a, b) values (0, 1)");
        db.insert("insert into flags (a, b) values (?, ?)", true, false);
        db.insert("insert into flags (a, b) values (1, null)");

        assertEquals(3, number("select count(*) from flags"));
        assertThrows(QueryException.class, () -> db.insert("insert into flags (a, b) values (2, 0)"));
        assertThrows(QueryException.class, () -> db.insert("insert into flags (a, b) values (1, 2)"));
        assertThrows(QueryException.class, () -> db.insert("insert into flags (a) values (null)"));
    }

    @Test
    void aBooleanAddedLaterIsCheckedToo() {
        schema.create("flags", table -> table.id());
        db.insert("insert into flags (id) values (1)");

        schema.table("flags", table -> {
            table.booleanColumn("a").defaultValue(false);
            table.booleanColumn("b").nullable();
        });

        assertTrue(sql("flags").contains("check (\"a\" in (0, 1))"));
        assertTrue(sql("flags").contains("check (\"b\" in (0, 1))"));
        db.insert("insert into flags (a, b) values (?, ?)", true, null);
        assertThrows(QueryException.class, () -> db.insert("insert into flags (a, b) values (2, 0)"));
        assertThrows(QueryException.class, () -> db.insert("insert into flags (a, b) values (1, 2)"));
        assertEquals(0, number("select a from flags where id = 1"));
    }

    private void createPopulatedFlags() {
        schema.create("flags", table -> table.id());
        db.insert("insert into flags (id) values (1)");
        db.insert("insert into flags (id) values (2)");
    }

    private void assertAddedColumnsBehave(Schema using) {
        using.table("flags", table -> {
            table.booleanColumn("yes").defaultValue(true);
            table.booleanColumn("no").defaultValue(false);
            table.booleanColumn("maybe").nullable();
        });

        assertEquals(2, number("select count(*) from flags where yes = 1 and \"no\" = 0"));
        assertEquals(2, number("select count(*) from flags where maybe is null"));
        assertTrue(sql("flags").contains("check (\"yes\" in (0, 1))"));
        assertTrue(sql("flags").contains("check (\"no\" in (0, 1))"));
        assertTrue(sql("flags").contains("check (\"maybe\" in (0, 1))"));
        assertThrows(QueryException.class, () -> db.insert("insert into flags (yes, \"no\") values (2, 0)"));
        assertThrows(QueryException.class, () -> db.insert("insert into flags (yes, \"no\") values (1, 2)"));
        assertThrows(QueryException.class, () -> db.insert("insert into flags (maybe) values (2)"));
        db.insert("insert into flags (yes, \"no\", maybe) values (0, 1, null)");
    }

    @Test
    void booleansAddedToAPopulatedTableReadBackTheirDefaultsAndRefuseTwo() {
        createPopulatedFlags();

        assertAddedColumnsBehave(schema);
    }

    @Test
    void booleansAddedToAPopulatedTableOnTheOldGrammarReadBackTheirDefaultsAndRefuseTwo() {
        createPopulatedFlags();

        assertAddedColumnsBehave(old);
    }

    @Test
    void booleansAddedToAPopulatedTableSurviveARebuildOnTheOldGrammar() {
        createPopulatedFlags();
        schema.table("flags", table -> {
            table.booleanColumn("yes").defaultValue(true);
            table.booleanColumn("maybe").nullable();
        });

        old.table("flags", table -> table.renameColumn("yes", "on"));

        assertEquals(2, number("select count(*) from flags where \"on\" = 1"));
        assertEquals(2, number("select count(*) from flags where maybe is null"));
        assertTrue(sql("flags").contains("check (\"on\" in (0, 1))"));
        assertThrows(QueryException.class, () -> db.insert("insert into flags (\"on\") values (2)"));
        assertThrows(QueryException.class, () -> db.insert("insert into flags (maybe) values (2)"));
    }

    private void createPlainTinyintTable() {
        db.statement("create table legacy (id integer primary key, flag tinyint(1) not null default 0,"
                + " n integer)");
        db.insert("insert into legacy (id, flag, n) values (1, 2, 5)");
    }

    @Test
    void anOldTinyintColumnKeepsNoCheckThroughARebuild() {
        createPlainTinyintTable();

        old.table("legacy", table -> table.renameColumn("n", "count"));

        assertTrue(schema.hasColumn("legacy", "count"));
        assertEquals(2, number("select flag from legacy where id = 1"));
        db.insert("insert into legacy (id, flag, count) values (2, 7, 1)");
        assertTrue(!sql("legacy").contains("check"));
    }

    @Test
    void changingAnOldTinyintColumnAddsNoCheckAndTheRowSurvives() {
        createPlainTinyintTable();

        schema.table("legacy", table -> table.booleanColumn("flag").nullable().change());
        db.insert("insert into legacy (id, flag, n) values (2, 9, 1)");

        assertEquals(2, number("select flag from legacy where id = 1"));
        assertTrue(!sql("legacy").contains("check"));

        schema.table("legacy", table -> table.booleanColumn("flag").defaultValue(true).change());
        assertEquals(2, number("select flag from legacy where id = 1"));
        assertTrue(!sql("legacy").contains("check"));
    }

    @Test
    void aBooleanColumnKeepsItsCheckThroughARebuildOfAnotherColumn() {
        schema.create("flags", table -> {
            table.id();
            table.booleanColumn("a");
            table.string("note").nullable();
        });

        schema.table("flags", table -> table.text("note").nullable().change());

        assertTrue(sql("flags").contains("check (\"a\" in (0, 1))"));
        assertThrows(QueryException.class, () -> db.insert("insert into flags (a) values (2)"));
        db.insert("insert into flags (a) values (1)");
    }

    @Test
    void renamingANewBooleanOnTheRebuildPathMovesTheCheckToTheNewName() {
        schema.create("flags", table -> {
            table.id();
            table.booleanColumn("a");
            table.booleanColumn("b").nullable();
        });

        old.table("flags", table -> {
            table.renameColumn("a", "active");
            table.renameColumn("b", "visible");
        });

        assertTrue(sql("flags").contains("check (\"active\" in (0, 1))"));
        assertTrue(sql("flags").contains("check (\"visible\" in (0, 1))"));
        db.insert("insert into flags (active, visible) values (1, 0)");
        assertThrows(QueryException.class, () -> db.insert("insert into flags (active, visible) values (2, 0)"));
        assertThrows(QueryException.class, () -> db.insert("insert into flags (active, visible) values (1, 2)"));
    }

    @Test
    void aBooleanAddedAndRenamedInOneBlueprintKeepsTheCheckUnderTheNewName() {
        schema.create("flags", table -> table.id());

        old.table("flags", table -> {
            table.booleanColumn("a").nullable();
            table.renameColumn("a", "active");
        });

        assertTrue(schema.hasColumn("flags", "active"));
        assertTrue(sql("flags").contains("check (\"active\" in (0, 1))"));
        assertThrows(QueryException.class, () -> db.insert("insert into flags (active) values (2)"));
        db.insert("insert into flags (active) values (1)");
    }

    @Test
    void aRawIntegerColumnWithAZeroOneCheckStaysAPlainIntegerThroughARebuild() {
        db.statement("create table counts (id integer primary key, x integer check (x in (0, 1)), n integer)");

        old.table("counts", table -> table.renameColumn("n", "total"));

        String rebuilt = sql("counts");
        assertTrue(rebuilt.contains("\"x\" INTEGER check (x in (0, 1))"), rebuilt);
        assertEquals(1, rebuilt.split("check", -1).length - 1, rebuilt);
        assertThrows(QueryException.class, () -> db.insert("insert into counts (id, x) values (1, 2)"));
        db.insert("insert into counts (id, x) values (2, 1)");
    }

    @Test
    void aHandWrittenZeroOneCheckOnTinyintIsReadAsTheFlagAndFollowsARename() {
        db.statement("create table marks (id integer primary key,"
                + " flag tinyint(1) check (\"flag\" in (0, 1)))");

        old.table("marks", table -> table.renameColumn("flag", "state"));

        assertThrows(QueryException.class, () -> db.insert("insert into marks (id, state) values (1, 2)"));
        db.insert("insert into marks (id, state) values (2, 1)");
        assertEquals(1, sql("marks").split("check", -1).length - 1);
    }

    @Test
    void renamingAnInstantColumnOnTheRebuildPathWorksAndKeepsItsTypeCheck() {
        schema.create("events", table -> {
            table.id();
            table.instant("at");
            table.instant("seen").nullable();
        });

        old.table("events", table -> table.renameColumn("at", "happened"));

        assertTrue(schema.hasColumn("events", "happened"));
        assertTrue(sql("events").contains("typeof(\"happened\") = 'integer'"));
        db.insert("insert into events (happened) values (1700000000000000)");
        assertThrows(QueryException.class, () -> db.insert("insert into events (happened) values ('noon')"));
        assertThrows(QueryException.class, () -> db.insert("insert into events (happened, seen) values (1, 'x')"));
    }
}
