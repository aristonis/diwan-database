package org.aristonis.diwan.database;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.aristonis.diwan.collection.Enumerable;
import org.aristonis.diwan.database.internal.ResultRows;

/**
 * A read-only list of result rows, in the order the database returned them.
 *
 * <p>Every {@code List} method that would change the list throws
 * {@link UnsupportedOperationException}. Equality follows the {@code List} contract: two lists are
 * equal when their rows are equal in order. Safe to share across threads when the row values are.
 */
public interface Rows extends List<Row>, Enumerable<Row> {

    /**
     * Returns one column of every row.
     *
     * @param column the column name, as selected
     * @return an unmodifiable list with one value per row, keeping {@code null} values
     * @throws IllegalArgumentException if a row has no such column
     */
    List<Object> values(String column);

    /**
     * Returns a map from one column to another.
     *
     * <p>When two rows share a key, the later row's value replaces the earlier one while the key keeps
     * its first position.
     *
     * @param keyColumn the column holding the keys
     * @param valueColumn the column holding the values
     * @return an unmodifiable map in first-seen key order
     * @throws IllegalArgumentException if a row lacks either column
     */
    Map<Object, Object> keyed(String keyColumn, String valueColumn);

    /**
     * Returns every row as a map.
     *
     * @return an unmodifiable list of unmodifiable maps, one per row
     */
    List<Map<String, Object>> toMaps();

    /**
     * Tells whether the list has no rows.
     *
     * @return {@code true} when there are no rows
     */
    @Override
    boolean isEmpty();

    /**
     * Returns a sequential stream of the rows.
     *
     * @return the stream
     */
    @Override
    default Stream<Row> stream() {
        return List.super.stream();
    }

    /**
     * Returns the number of rows.
     *
     * @return the row count
     */
    @Override
    default long count() {
        return size();
    }

    /**
     * Creates rows from maps, copying each one.
     *
     * @param rows the column maps, one per row
     * @return new rows in the same order
     * @throws NullPointerException if {@code rows} or any map in it is {@code null}, or a map has a
     *         {@code null} key
     */
    static Rows of(List<? extends Map<String, ?>> rows) {
        Objects.requireNonNull(rows, "rows");
        List<Row> copy = new ArrayList<>(rows.size());
        for (Map<String, ?> row : rows) {
            copy.add(Row.of(row));
        }
        return ResultRows.wrapRows(copy);
    }
}
