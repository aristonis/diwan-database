package org.aristonis.diwan.database.schema;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import org.aristonis.diwan.database.schema.grammar.CheckRule;
import org.aristonis.diwan.database.schema.grammar.Command;
import org.aristonis.diwan.database.schema.internal.SchemaNames;

/**
 * A named table check built from typed values, started by {@link Blueprint#check(String)}.
 *
 * <p>Pick the column with {@link #column(String)}, then give exactly one rule. The check is built
 * from values, never from SQL text, so no input can change its meaning. Each rule adds the check to
 * the blueprint when it is valid and adds nothing when it is refused.
 */
public final class CheckDefinition {

    private final String name;
    private final Consumer<Command> sink;
    private String column;
    private boolean isRuled;

    CheckDefinition(String name, Consumer<Command> sink) {
        this.name = name;
        this.sink = sink;
    }

    /**
     * Picks the column the rule tests.
     *
     * @param column the column name, never {@code null} or blank
     * @return this step
     * @throws NullPointerException if {@code column} is {@code null}
     * @throws IllegalArgumentException if the name is blank or has a control character
     * @throws IllegalStateException if the column was already picked
     */
    public CheckDefinition column(String column) {
        if (this.column != null) {
            throw new IllegalStateException("The column of this check is already set");
        }
        this.column = checked(column, "column");
        return this;
    }

    /**
     * Requires the column to be greater than a number.
     *
     * @param bound the number, never {@code null}; an integer type, {@code BigInteger},
     *     {@code BigDecimal}, {@code Float} or {@code Double}, and finite
     * @throws NullPointerException if {@code bound} is {@code null}
     * @throws IllegalArgumentException if the number is not finite or its type is not supported
     * @return this step, with its rule given
     * @throws IllegalStateException if no column was picked or a rule was already given
     */
    public CheckDefinition greaterThan(Number bound) {
        ensureReady();
        add(CheckRule.greaterThan(bound));
        return this;
    }

    /**
     * Requires the column to be one of some texts.
     *
     * @param values the allowed texts, never {@code null}, not empty, with no {@code null} element
     * @throws NullPointerException if {@code values} or an element is {@code null}
     * @throws IllegalArgumentException if no value is given or a value holds a NUL character
     * @return this step, with its rule given
     * @throws IllegalStateException if no column was picked or a rule was already given
     */
    public CheckDefinition in(String... values) {
        ensureReady();
        add(CheckRule.in(values));
        return this;
    }

    /**
     * Requires the column not to be blank. Only spaces are stripped, so a text of tabs or line
     * breaks passes. The column must be a text column: PostgreSQL refuses {@code trim} on a number
     * when the table is created.
     *
     * @return this step, with its rule given
     * @throws IllegalStateException if no column was picked or a rule was already given
     */
    public CheckDefinition notBlank() {
        ensureReady();
        add(CheckRule.notBlank());
        return this;
    }

    /**
     * Requires the column to lie between two numbers, both included.
     *
     * @param min the lower bound, never {@code null}; same types as {@link #greaterThan(Number)}
     * @param max the upper bound, never {@code null}, not below {@code min}
     * @throws NullPointerException if a bound is {@code null}
     * @throws IllegalArgumentException if a bound is not finite, its type is not supported, or
     *     {@code min} is greater than {@code max}
     * @return this step, with its rule given
     * @throws IllegalStateException if no column was picked or a rule was already given
     */
    public CheckDefinition between(Number min, Number max) {
        ensureReady();
        add(CheckRule.between(min, max));
        return this;
    }

    /**
     * Requires the text length of the column to lie between two sizes, both included. The column
     * must be a text column: PostgreSQL refuses {@code length} on a number when the table is created.
     *
     * @param min the shortest length, at least zero
     * @param max the longest length, at least {@code min}
     * @throws IllegalArgumentException if {@code min} is negative or greater than {@code max}
     * @return this step, with its rule given
     * @throws IllegalStateException if no column was picked or a rule was already given
     */
    public CheckDefinition length(int min, int max) {
        ensureReady();
        add(CheckRule.length(min, max));
        return this;
    }

    private void ensureReady() {
        if (column == null) {
            throw new IllegalStateException("Pick the column of the check before its rule");
        }
        if (isRuled) {
            throw new IllegalStateException("A check takes one rule");
        }
    }

    private void add(CheckRule rule) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put(Command.NAME, name);
        attributes.put(Command.COLUMNS, Collections.singletonList(column));
        attributes.put(Command.RULE, rule);
        sink.accept(new Command(Command.CHECK, attributes));
        isRuled = true;
    }

    static String checked(String value, String kind) {
        String text = SchemaNames.check(kind, Objects.requireNonNull(value, kind));
        if (text.trim().isEmpty()) {
            throw new IllegalArgumentException("The " + kind + " name is blank");
        }
        return text;
    }
}
