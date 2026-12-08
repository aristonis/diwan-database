package org.aristonis.diwan.database;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.aristonis.diwan.contracts.support.Arrayable;
import org.aristonis.diwan.database.internal.ResultRows;

/**
 * One result row: a read-only set of named column values in select order.
 *
 * <p>A value is {@code null} when the database holds SQL NULL, and every typed getter then returns
 * {@code null} as well. A column that is not in the row is a different case: every getter throws
 * {@link IllegalArgumentException}, so a misspelled column name fails at once instead of looking
 * like NULL. Use {@link #has(String)} to ask first.
 *
 * <p>The typed getters read the value the driver produced and never parse text. A value of the wrong
 * type throws {@link IllegalArgumentException} whose message names the column and the two Java types,
 * never the value, because values may be personal data. Numbers widen only as listed on each getter;
 * a lossy conversion throws {@link ArithmeticException}.
 *
 * <p>A row is an {@link Arrayable}, so code that accepts any value with a map form also accepts a row.
 *
 * <p>A column is looked up by its exact label, case-sensitive. PostgreSQL folds unquoted aliases to
 * lower case, so read them in lower case.
 *
 * <p>Equality: a row equals any {@code Row} whose {@link #toMap()} is equal, its
 * {@code hashCode} is {@code toMap().hashCode()} and its {@code toString} is
 * {@code toMap().toString()}. Interfaces cannot declare these, so every implementation must follow
 * this contract, basing {@code equals} and {@code hashCode} on {@link #toMap()} so rows compare
 * across implementations. A row is safe to share across threads when its values are.
 */
public interface Row extends Arrayable<String, Object> {

    /**
     * Returns the value of a column as the driver produced it.
     *
     * @param column the column name, as selected
     * @return the value, or {@code null} for SQL NULL
     * @throws IllegalArgumentException if the row has no such column
     */
    Object get(String column);

    /**
     * Returns the value of a column as a given type.
     *
     * <p>{@code Integer}, {@code Long}, {@code Double}, {@code BigDecimal}, {@code Boolean} and
     * {@code String} (and the primitive classes {@code int}, {@code long}, {@code double} and
     * {@code boolean}, treated as their boxed types) use the matching typed getter and its widening
     * rules. Any other type is accepted only when the value is an instance of it.
     *
     * @param column the column name, as selected
     * @param type the wanted type, not {@code null}
     * @param <T> the wanted type
     * @return the value, or {@code null} for SQL NULL
     * @throws NullPointerException if {@code type} is {@code null}
     * @throws IllegalArgumentException if the row has no such column or the value cannot be read as
     *         the type
     * @throws ArithmeticException if a numeric conversion would lose a fraction or overflow
     */
    <T> T get(String column, Class<T> type);

    /**
     * Returns the value of a column as a string; the value must already be a {@code String}.
     *
     * @param column the column name, as selected
     * @return the text, or {@code null} for SQL NULL
     * @throws IllegalArgumentException if the row has no such column or the value is not a
     *         {@code String}
     */
    String getString(String column);

    /**
     * Returns the value of a column as an {@code Integer}.
     *
     * <p>Accepts {@code Byte}, {@code Short}, {@code Integer}, {@code Long}, {@code BigInteger} and
     * {@code BigDecimal} (exact values only). {@code Float}, {@code Double} and any other type are
     * rejected.
     *
     * @param column the column name, as selected
     * @return the number, or {@code null} for SQL NULL
     * @throws IllegalArgumentException if the row has no such column or the type is not accepted
     * @throws ArithmeticException if the value has a fraction or does not fit in an {@code int}
     */
    Integer getInt(String column);

    /**
     * Returns the value of a column as a {@code Long}.
     *
     * <p>Accepts {@code Byte}, {@code Short}, {@code Integer}, {@code Long}, {@code BigInteger} and
     * {@code BigDecimal} (exact values only). {@code Float}, {@code Double} and any other type are
     * rejected.
     *
     * @param column the column name, as selected
     * @return the number, or {@code null} for SQL NULL
     * @throws IllegalArgumentException if the row has no such column or the type is not accepted
     * @throws ArithmeticException if the value has a fraction or does not fit in a {@code long}
     */
    Long getLong(String column);

    /**
     * Returns the value of a column as a {@code Double}; any {@code Number} is accepted.
     *
     * @param column the column name, as selected
     * @return the number, or {@code null} for SQL NULL
     * @throws IllegalArgumentException if the row has no such column or the value is not a
     *         {@code Number}
     */
    Double getDouble(String column);

    /**
     * Returns the value of a column as a {@code BigDecimal}.
     *
     * <p>A {@code BigDecimal} is returned as is. {@code BigInteger}, {@code Byte}, {@code Short},
     * {@code Integer} and {@code Long} convert exactly. {@code Float} and {@code Double} convert by
     * their decimal text form, and NaN or an infinite value is rejected. Any other type is
     * rejected.
     *
     * @param column the column name, as selected
     * @return the number, or {@code null} for SQL NULL
     * @throws IllegalArgumentException if the row has no such column or the type is not accepted
     */
    BigDecimal getBigDecimal(String column);

    /**
     * Returns the value of a column as a {@code Boolean}.
     *
     * <p>A {@code Boolean} is returned as is. An integral number ({@code Byte}, {@code Short},
     * {@code Integer}, {@code Long} or {@code BigInteger}) is {@code false} for 0 and {@code true}
     * for 1; any other number or type is rejected.
     *
     * @param column the column name, as selected
     * @return the flag, or {@code null} for SQL NULL
     * @throws IllegalArgumentException if the row has no such column or the value is not accepted
     */
    Boolean getBoolean(String column);

    /**
     * Tells whether the row has a column, whatever its value.
     *
     * @param column the column name, as selected
     * @return {@code true} when the column is in the row, even if its value is NULL
     */
    boolean has(String column);

    /**
     * Returns the column names in select order.
     *
     * @return an unmodifiable list of names
     */
    List<String> columns();

    /**
     * Returns the row as a map in select order.
     *
     * <p>The map is read-only and may be a view of the row's storage, so copy it to get a map the
     * caller can change.
     *
     * @return an unmodifiable map, possibly a view of the row's own storage
     */
    @Override
    Map<String, Object> toMap();

    /**
     * Creates a row from a map, copying it.
     *
     * @param values the column values, in the order the row should keep; values may be {@code null}
     * @return a new row
     * @throws NullPointerException if {@code values} is {@code null} or has a {@code null} key
     */
    static Row of(Map<String, ?> values) {
        Objects.requireNonNull(values, "values");
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            copy.put(Objects.requireNonNull(entry.getKey(), "column name"), entry.getValue());
        }
        return ResultRows.wrapRow(copy);
    }
}
