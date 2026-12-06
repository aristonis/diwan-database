package org.aristonis.diwan.database.sqlite;

import java.util.List;
import java.util.function.Function;
import org.aristonis.diwan.database.schema.ColumnDefinition;

/**
 * Writes the checks that Diwan puts on a column because of its type: the value list of an enum, the
 * 0 or 1 of a boolean and the integer type of an instant. The table rebuild reads each of them back
 * in exactly this form, so a rename or a change carries them under the column's current name.
 */
final class SQLiteChecks {

    /** Which type-made check, besides an enum's, a column carries. */
    enum Kind {
        /** No type-made check. */
        NONE,
        /** The {@code in (0, 1)} check of a boolean column. */
        BOOLEAN,
        /** The {@code typeof} check of an instant column. */
        INSTANT
    }

    private final Function<String, String> wrap;
    private final Function<Object, String> literal;

    /**
     * Creates the writer over the grammar's own quoting.
     *
     * @param wrap quotes an identifier
     * @param literal writes a value as an SQL literal
     */
    SQLiteChecks(Function<String, String> wrap, Function<Object, String> literal) {
        this.wrap = wrap;
        this.literal = literal;
    }

    /** Writes an enum's check exactly as Laravel does; the table rebuild reads it back in this form. */
    String enumCheck(String column, List<String> allowed) {
        StringBuilder values = new StringBuilder();
        for (String value : allowed) {
            if (values.length() > 0) {
                values.append(", ");
            }
            values.append(literal.apply(value));
        }
        return "check (" + wrap.apply(column) + " in (" + values + "))";
    }

    /** Writes the 0 or 1 check of a boolean column. */
    String booleanCheck(String column) {
        return "check (" + wrap.apply(column) + " in (0, 1))";
    }

    /** Writes the check that keeps an instant column a number; a bound Instant would otherwise land as text. */
    String instantCheck(String column) {
        String c = wrap.apply(column);
        return "check (" + c + " is null or typeof(" + c + ") = 'integer')";
    }

    /** Returns the check of a kind under a column name, or an empty string for {@link Kind#NONE}. */
    String of(Kind kind, String column) {
        switch (kind) {
            case BOOLEAN:
                return booleanCheck(column);
            case INSTANT:
                return instantCheck(column);
            default:
                return "";
        }
    }

    /** Returns the type-made check a new column of this definition gets. */
    static Kind kindOf(ColumnDefinition column) {
        switch (column.type()) {
            case BOOLEAN:
                return Kind.BOOLEAN;
            case INSTANT:
                return Kind.INSTANT;
            default:
                return Kind.NONE;
        }
    }
}
