package org.aristonis.diwan.database.internal;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Detects whether a SQL string is one statement that starts with {@code select}, after whitespace, comments and opening parentheses. */
class SqlLeadTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "select 1",
        "SELECT",
        "SeLeCt * from t",
        "   select 1",
        "\t\n select 1",
        "-- note\nselect 1",
        "/* note */ select 1",
        "(select 1)",
        "((select 1))",
        "/* c */ (select 1)",
        "-- c\n  ( /* d */ select 1)",
        "select*from t",
        "select(1)",
        "select",
        "select 1;",
        "select 1 ;  ",
        "select 1;\n",
        "select 1; -- done",
        "select 1; /* done */"
    })
    void treatsSqlThatStartsWithSelectAsARead(String sql) {
        assertTrue(SqlLead.startsWithSelect(sql));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "insert into t (a) values (1) returning id",
        "with x as (select 1) select * from x",
        "update t set a = 1",
        "selection",
        "select_1",
        "selectx",
        "/* never closed select 1",
        "-- only a comment",
        "",
        "   ",
        "(",
        "(((",
        "delete from t",
        "select 1; insert into t values (1)",
        "select 1;select 2",
        "select ';'",
        "select 1; /* c */ delete from t",
        "select 1; /* never closed"
    })
    void treatsAnyOtherSqlAsNotARead(String sql) {
        assertFalse(SqlLead.startsWithSelect(sql));
    }
}
