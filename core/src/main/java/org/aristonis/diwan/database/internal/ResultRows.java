package org.aristonis.diwan.database.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.database.Internal;
import org.aristonis.diwan.database.Row;
import org.aristonis.diwan.database.Rows;

/** Turns driver maps into rows and lists of rows without copying them. */
@Internal
public final class ResultRows {

    private ResultRows() {
    }

    /**
     * Wraps each map as a row without copying it. The list is used as is, not copied: the caller hands
     * it over and must not change it afterwards.
     *
     * @param rows the row maps; the caller must not change them afterwards
     * @return the rows, in the same order
     */
    public static Rows wrap(List<Map<String, Object>> rows) {
        List<Row> wrapped = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            wrapped.add(wrapRow(row));
        }
        return wrapRows(wrapped);
    }

    /**
     * Wraps one map as a row without copying it.
     *
     * @param row the row map; the caller must not change it afterwards
     * @return the row
     */
    public static Row wrapRow(Map<String, Object> row) {
        return new MapRow(row);
    }

    /**
     * Wraps a list of rows that the caller no longer changes. The list is used as is, not copied: the
     * caller hands it over and must not change it afterwards.
     *
     * @param rows the rows
     * @return the read-only rows
     */
    public static Rows wrapRows(List<Row> rows) {
        return new ListRows(rows);
    }
}
