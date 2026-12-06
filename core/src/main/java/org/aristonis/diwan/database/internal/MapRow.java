package org.aristonis.diwan.database.internal;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.aristonis.diwan.database.Internal;
import org.aristonis.diwan.database.Row;

/** A row backed by a map that nobody changes after it is wrapped. */
@Internal
final class MapRow implements Row {

    private final Map<String, Object> values;
    private Map<String, Object> view;

    MapRow(Map<String, Object> values) {
        this.values = Objects.requireNonNull(values, "values");
    }

    @Override
    public Object get(String column) {
        Object value = values.get(column);
        if (value == null && !values.containsKey(column)) {
            throw RowValues.missing(column, values.keySet());
        }
        return value;
    }

    @Override
    public <T> T get(String column, Class<T> type) {
        Objects.requireNonNull(type, "type");
        return RowValues.as(column, get(column), type);
    }

    @Override
    public String getString(String column) {
        return RowValues.asString(column, get(column));
    }

    @Override
    public Integer getInt(String column) {
        return RowValues.asInt(column, get(column));
    }

    @Override
    public Long getLong(String column) {
        return RowValues.asLong(column, get(column));
    }

    @Override
    public Double getDouble(String column) {
        return RowValues.asDouble(column, get(column));
    }

    @Override
    public BigDecimal getBigDecimal(String column) {
        return RowValues.asBigDecimal(column, get(column));
    }

    @Override
    public Boolean getBoolean(String column) {
        return RowValues.asBoolean(column, get(column));
    }

    @Override
    public boolean has(String column) {
        return values.containsKey(column);
    }

    @Override
    public List<String> columns() {
        return Collections.unmodifiableList(new ArrayList<>(values.keySet()));
    }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> result = view;
        if (result == null) {
            result = Collections.unmodifiableMap(values);
            view = result;
        }
        return result;
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof Row && values.equals(((Row) other).toMap());
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }

    @Override
    public String toString() {
        return values.toString();
    }
}
