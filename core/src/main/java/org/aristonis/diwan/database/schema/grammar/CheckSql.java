package org.aristonis.diwan.database.schema.grammar;

import org.aristonis.diwan.database.Internal;
import java.util.List;

/**
 * Writes the condition of a table check command for a grammar.
 *
 * <p>The text is the same on every database: quoting and literals come from the grammar's hooks.
 */
@Internal
public final class CheckSql {

    private CheckSql() {
    }

    /**
     * Writes the condition of a check command, without the {@code check} keyword or outer
     * parentheses.
     *
     * <p>A {@link Command#SQL} text is returned as given, so never build it from untrusted text.
     *
     * @param grammar the grammar layer that quotes names and values, never {@code null}
     * @param command the check command, never {@code null}
     * @return the {@link Command#SQL} text when present, else the text of the {@link Command#RULE},
     *     never {@code null}
     * @throws IllegalStateException if the command has neither attribute
     * @throws IllegalArgumentException if a text value holds a NUL character
     */
    static String render(SchemaTypes grammar, Command command) {
        if (command.has(Command.SQL)) {
            return command.string(Command.SQL);
        }
        Object stored = command.get(Command.RULE).orElse(null);
        if (!(stored instanceof CheckRule)) {
            throw new IllegalStateException("Command " + command.name() + " has no SQL and no rule");
        }
        CheckRule rule = (CheckRule) stored;
        String column = grammar.wrap(command.strings(Command.COLUMNS).get(0));
        List<Object> values = rule.values();
        switch (rule.kind()) {
            case GREATER_THAN:
                return column + " > " + IndexSql.valueLiteral(grammar, values.get(0));
            case IN:
                return column + " in (" + joined(grammar, values) + ")";
            case NOT_BLANK:
                return "trim(" + column + ") <> ''";
            case BETWEEN:
                return column + " between " + IndexSql.valueLiteral(grammar, values.get(0)) + " and "
                        + IndexSql.valueLiteral(grammar, values.get(1));
            default:
                return "length(" + column + ") between " + IndexSql.valueLiteral(grammar, values.get(0)) + " and "
                        + IndexSql.valueLiteral(grammar, values.get(1));
        }
    }

    private static String joined(SchemaTypes grammar, List<Object> values) {
        StringBuilder sql = new StringBuilder();
        for (Object value : values) {
            if (sql.length() > 0) {
                sql.append(", ");
            }
            sql.append(IndexSql.valueLiteral(grammar, value));
        }
        return sql.toString();
    }
}
