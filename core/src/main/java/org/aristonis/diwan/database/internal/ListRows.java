package org.aristonis.diwan.database.internal;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import org.aristonis.diwan.database.Internal;
import org.aristonis.diwan.database.Row;
import org.aristonis.diwan.database.Rows;

/** The read-only list of rows that queries return. */
@Internal
final class ListRows extends AbstractList<Row> implements Rows, RandomAccess {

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
    public boolean isEmpty() {
        return rows.isEmpty();
    }

    // AbstractList refuses a change only when it reaches an element; these refuse every call.
    @Override
    public boolean addAll(Collection<? extends Row> others) {
        throw readOnly();
    }

    @Override
    public boolean addAll(int index, Collection<? extends Row> others) {
        throw readOnly();
    }

    @Override
    public boolean remove(Object row) {
        throw readOnly();
    }

    @Override
    public boolean removeAll(Collection<?> others) {
        throw readOnly();
    }

    @Override
    public boolean retainAll(Collection<?> others) {
        throw readOnly();
    }

    @Override
    public boolean removeIf(Predicate<? super Row> filter) {
        throw readOnly();
    }

    @Override
    public void replaceAll(UnaryOperator<Row> operator) {
        throw readOnly();
    }

    @Override
    public void sort(Comparator<? super Row> order) {
        throw readOnly();
    }

    @Override
    public void clear() {
        throw readOnly();
    }

    @Override
    public List<Row> subList(int fromIndex, int toIndex) {
        return Collections.unmodifiableList(super.subList(fromIndex, toIndex));
    }

    private static UnsupportedOperationException readOnly() {
        return new UnsupportedOperationException("Rows are read-only");
    }

    @Override
    public List<Object> values(String column) {
        List<Object> values = new ArrayList<>(rows.size());
        for (Row row : rows) {
            values.add(row.get(column));
        }
        return Collections.unmodifiableList(values);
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
