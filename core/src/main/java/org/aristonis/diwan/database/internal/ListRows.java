package org.aristonis.diwan.database.internal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import org.aristonis.diwan.collection.AbstractEnumerableList;
import org.aristonis.diwan.collection.EnumerableList;
import org.aristonis.diwan.collection.internal.EnumerableLists;
import org.aristonis.diwan.database.Internal;
import org.aristonis.diwan.database.Row;
import org.aristonis.diwan.database.Rows;

/** The read-only list of rows that queries return. */
@Internal
final class ListRows extends AbstractEnumerableList<Row> implements Rows, RandomAccess {

    private final List<Row> rows;

    ListRows(List<Row> rows) {
        this.rows = Collections.unmodifiableList(rows);
    }

    @Override
    public Row get(int index) {
        return rows.get(index);
    }

    @Override
    public int size() {
        return rows.size();
    }

    @Override
    public EnumerableList<Object> values(String column) {
        List<Object> values = new ArrayList<>(rows.size());
        for (Row row : rows) {
            values.add(row.get(column));
        }
        return EnumerableLists.wrap(values);
    }

    @Override
    public Map<Object, Object> keyed(String keyColumn, String valueColumn) {
        Map<Object, Object> keyed = new LinkedHashMap<>();
        for (Row row : rows) {
            keyed.put(row.get(keyColumn), row.get(valueColumn));
        }
        return Collections.unmodifiableMap(keyed);
    }

    @Override
    public List<Map<String, Object>> toMaps() {
        List<Map<String, Object>> maps = new ArrayList<>(rows.size());
        for (Row row : rows) {
            maps.add(row.toMap());
        }
        return Collections.unmodifiableList(maps);
    }
}
