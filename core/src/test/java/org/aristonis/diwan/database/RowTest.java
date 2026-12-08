package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.aristonis.diwan.contracts.support.Arrayable;
import org.junit.jupiter.api.Test;

/** Typed, name-based access to one result row: lookup, conversions, error messages and value semantics. */
class RowTest {

    private static Row row(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], pairs[i + 1]);
        }
        return Row.of(map);
    }

    @Test
    void getReturnsTheValueByColumnName() {
        Row row = row("id", 7, "name", "ann");

        assertEquals(7, row.get("id"));
        assertEquals("ann", row.get("name"));
    }

    @Test
    void getOnAMissingColumnNamesTheColumnAndListsThePresentOnes() {
        Row row = row("a", "secret-value", "b", 2);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> row.get("x"));

        assertEquals("Column \"x\" is not in this row; columns: [a, b]", e.getMessage());
        assertFalse(e.getMessage().contains("secret-value"));
    }

    @Test
    void everyGetterOnAMissingColumnThrowsIllegalArgument() {
        Row row = row("a", 1);

        assertThrows(IllegalArgumentException.class, () -> row.getString("x"));
        assertThrows(IllegalArgumentException.class, () -> row.getInt("x"));
        assertThrows(IllegalArgumentException.class, () -> row.getLong("x"));
        assertThrows(IllegalArgumentException.class, () -> row.getDouble("x"));
        assertThrows(IllegalArgumentException.class, () -> row.getBigDecimal("x"));
        assertThrows(IllegalArgumentException.class, () -> row.getBoolean("x"));
        assertThrows(IllegalArgumentException.class, () -> row.get("x", String.class));
    }

    @Test
    void sqlNullComesBackAsNullFromEveryGetter() {
        Row row = row("n", null);

        assertNull(row.get("n"));
        assertNull(row.get("n", String.class));
        assertNull(row.getString("n"));
        assertNull(row.getInt("n"));
        assertNull(row.getLong("n"));
        assertNull(row.getDouble("n"));
        assertNull(row.getBigDecimal("n"));
        assertNull(row.getBoolean("n"));
        assertTrue(row.has("n"));
    }

    @Test
    void getStringReturnsAStringValue() {
        assertEquals("ann", row("name", "ann").getString("name"));
    }

    @Test
    void getStringOnAnotherTypeNamesTheTypesAndNotTheValue() {
        Row row = row("n", 123456789L);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> row.getString("n"));

        assertEquals("Column \"n\" holds java.lang.Long, not java.lang.String", e.getMessage());
        assertFalse(e.getMessage().contains("123456789"));
    }

    @Test
    void getLongAcceptsEveryIntegralNumberType() {
        Row row = row(
                "i", 5, "s", (short) 6, "b", (byte) 7, "l", 8L,
                "bi", BigInteger.valueOf(9), "bd", new BigDecimal("10"));

        assertEquals(5L, row.getLong("i"));
        assertEquals(6L, row.getLong("s"));
        assertEquals(7L, row.getLong("b"));
        assertEquals(8L, row.getLong("l"));
        assertEquals(9L, row.getLong("bi"));
        assertEquals(10L, row.getLong("bd"));
    }

    @Test
    void getLongFromABigDecimalWithAFractionThrowsArithmetic() {
        Row row = row("d", new BigDecimal("1.5"));

        assertThrows(ArithmeticException.class, () -> row.getLong("d"));
    }

    @Test
    void getLongFromABigIntegerBeyondLongRangeThrowsArithmetic() {
        Row row = row("big", BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE));

        assertThrows(ArithmeticException.class, () -> row.getLong("big"));
    }

    @Test
    void getLongReadsBigIntegersAtBothEndsOfTheLongRange() {
        Row row = row("min", BigInteger.valueOf(Long.MIN_VALUE), "max", BigInteger.valueOf(Long.MAX_VALUE));

        assertEquals(Long.MIN_VALUE, row.getLong("min"));
        assertEquals(Long.MAX_VALUE, row.getLong("max"));
    }

    @Test
    void getLongFromABigIntegerBelowLongRangeThrowsArithmetic() {
        Row row = row("small", BigInteger.valueOf(Long.MIN_VALUE).subtract(BigInteger.ONE));

        assertThrows(ArithmeticException.class, () -> row.getLong("small"));
    }

    @Test
    void getLongFromADoubleThrowsIllegalArgument() {
        Row row = row("d", 1.0d);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> row.getLong("d"));

        assertEquals("Column \"d\" holds java.lang.Double, not java.lang.Long", e.getMessage());
    }

    @Test
    void getLongFromAStringThrowsIllegalArgument() {
        Row row = row("s", "12");

        assertThrows(IllegalArgumentException.class, () -> row.getLong("s"));
    }

    @Test
    void getIntNarrowsALongThatFits() {
        assertEquals(42, row("l", 42L).getInt("l"));
    }

    @Test
    void getIntOnAValueBeyondIntRangeThrowsArithmetic() {
        Row row = row("l", Integer.MAX_VALUE + 1L);

        assertThrows(ArithmeticException.class, () -> row.getInt("l"));
    }

    @Test
    void getDoubleConvertsAnyNumber() {
        Row row = row("i", 3, "bd", new BigDecimal("2.5"), "d", 1.25d);

        assertEquals(3.0d, row.getDouble("i"));
        assertEquals(2.5d, row.getDouble("bd"));
        assertEquals(1.25d, row.getDouble("d"));
    }

    @Test
    void getDoubleOnANonNumberThrowsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> row("s", "1.5").getDouble("s"));
    }

    @Test
    void getBigDecimalConvertsNumbers() {
        Row row = row(
                "l", 12L, "d", 1.5d, "bi", BigInteger.valueOf(99), "bd", new BigDecimal("3.10"));

        assertEquals(BigDecimal.valueOf(12L), row.getBigDecimal("l"));
        assertEquals(BigDecimal.valueOf(1.5d), row.getBigDecimal("d"));
        assertEquals(new BigDecimal(BigInteger.valueOf(99)), row.getBigDecimal("bi"));
        assertEquals(new BigDecimal("3.10"), row.getBigDecimal("bd"));
    }

    @Test
    void getBigDecimalOnNaNThrowsIllegalArgument() {
        Row row = row("d", Double.NaN);

        assertThrows(IllegalArgumentException.class, () -> row.getBigDecimal("d"));
    }

    @Test
    void getBigDecimalOnAStringThrowsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> row("s", "1").getBigDecimal("s"));
    }

    @Test
    void getBooleanReadsABooleanAndZeroOrOne() {
        Row row = row("t", true, "f", false, "one", 1, "zero", 0);

        assertEquals(Boolean.TRUE, row.getBoolean("t"));
        assertEquals(Boolean.FALSE, row.getBoolean("f"));
        assertEquals(Boolean.TRUE, row.getBoolean("one"));
        assertEquals(Boolean.FALSE, row.getBoolean("zero"));
    }

    @Test
    void getBooleanOnTwoThrowsIllegalArgument() {
        Row row = row("two", 2);

        assertThrows(IllegalArgumentException.class, () -> row.getBoolean("two"));
    }

    @Test
    void getBooleanOnAStringThrowsIllegalArgument() {
        Row row = row("s", "true");

        assertThrows(IllegalArgumentException.class, () -> row.getBoolean("s"));
    }

    @Test
    void getWithTypeUsesTheMatchingConversion() {
        Row row = row("s", "x", "l", 5L, "i", 6L);

        assertEquals("x", row.get("s", String.class));
        assertEquals(5L, row.get("l", Long.class));
        assertEquals(6, row.get("i", Integer.class));
        assertEquals(5L, row.get("l", long.class));
    }

    @Test
    void getWithTypeReturnsAnInstanceOfAnyOtherClass() {
        LocalDate date = LocalDate.of(2026, 1, 2);
        Row row = row("d", date);

        assertEquals(date, row.get("d", LocalDate.class));
    }

    @Test
    void getWithTheWrongClassThrowsIllegalArgument() {
        Row row = row("s", "secret-value");

        IllegalArgumentException e =
                assertThrows(IllegalArgumentException.class, () -> row.get("s", LocalDate.class));

        assertFalse(e.getMessage().contains("secret-value"));
    }

    @Test
    void getWithANullTypeThrowsNullPointer() {
        Row row = row("s", "x");

        assertThrows(NullPointerException.class, () -> row.get("s", null));
    }

    @Test
    void hasReportsPresenceOfAColumn() {
        Row row = row("a", 1);

        assertTrue(row.has("a"));
        assertFalse(row.has("b"));
    }

    @Test
    void columnsKeepSelectOrder() {
        Row row = row("z", 1, "a", 2, "m", 3);

        assertEquals(Arrays.asList("z", "a", "m"), row.columns());
    }

    @Test
    void columnsListIsUnmodifiable() {
        List<String> columns = row("a", 1).columns();

        assertThrows(UnsupportedOperationException.class, () -> columns.add("b"));
    }

    @Test
    void toMapKeepsSelectOrder() {
        Row row = row("z", 1, "a", 2, "m", 3);

        assertEquals(Arrays.asList("z", "a", "m"), List.copyOf(row.toMap().keySet()));
        assertEquals(Map.of("z", 1, "a", 2, "m", 3), row.toMap());
    }

    @Test
    void toMapIsUnmodifiable() {
        Map<String, Object> map = row("a", 1).toMap();

        assertThrows(UnsupportedOperationException.class, () -> map.put("b", 2));
    }

    @Test
    void rowCanBeUsedAsAnArrayable() {
        Arrayable<String, Object> arrayable = row("z", 1, "a", 2, "m", 3);

        Map<String, Object> map = arrayable.toMap();

        assertEquals(Arrays.asList("z", "a", "m"), List.copyOf(map.keySet()));
        assertThrows(UnsupportedOperationException.class, () -> map.put("b", 2));
    }

    @Test
    void ofCopiesTheSourceMap() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("a", 1);
        Row row = Row.of(source);

        source.put("a", 2);
        source.put("b", 3);

        assertEquals(1, row.get("a"));
        assertFalse(row.has("b"));
    }

    @Test
    void ofRejectsANullMap() {
        assertThrows(NullPointerException.class, () -> Row.of(null));
    }

    @Test
    void rowsWithEqualMapsAreEqualAndShareAHashCode() {
        Row first = row("a", 1, "b", "x");
        Row second = row("a", 1, "b", "x");

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    void rowsWithDifferentValuesAreNotEqual() {
        assertNotEquals(row("a", 1), row("a", 2));
    }

    @Test
    void toStringMatchesTheMapToString() {
        Row row = row("a", 1, "b", "x");

        assertEquals(row.toMap().toString(), row.toString());
    }

    @Test
    void getIntOnADoubleNamesTheTypesNotTheValue() {
        Row row = row("x", 12345.678);

        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> row.getInt("x"));

        assertEquals("Column \"x\" holds java.lang.Double, not java.lang.Integer", failure.getMessage());
        assertFalse(failure.getMessage().contains("12345.678"));
    }

    @Test
    void getIntOnABigDecimalWithAFractionThrowsArithmeticException() {
        Row row = row("x", new BigDecimal("1.5"));

        assertThrows(ArithmeticException.class, () -> row.getInt("x"));
    }

    @Test
    void getBooleanAcceptsOnlyZeroAndOneIntegers() {
        Row row = row("two", 2, "bigTwo", BigInteger.valueOf(2), "bigOne", BigInteger.ONE);

        assertThrows(IllegalArgumentException.class, () -> row.getBoolean("two"));
        assertThrows(IllegalArgumentException.class, () -> row.getBoolean("bigTwo"));
        assertTrue(row.getBoolean("bigOne"));
    }

    @Test
    void getBigDecimalReadsAFloat() {
        Row row = row("x", 1.5f);

        assertEquals(new BigDecimal("1.5"), row.getBigDecimal("x"));
    }

    @Test
    void getBigDecimalRejectsAnUnsupportedNumberWithoutTheValue() {
        Row row = row("x", new java.util.concurrent.atomic.AtomicInteger(987654));

        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> row.getBigDecimal("x"));

        assertEquals("Column \"x\" holds java.util.concurrent.atomic.AtomicInteger, not java.math.BigDecimal",
                failure.getMessage());
        assertFalse(failure.getMessage().contains("987654"));
    }

    @Test
    void typeErrorMessagesNeverContainTheValue() {
        Row row = row("s", "secret-text", "n", 424242, "b", 77);

        assertFalse(assertThrows(IllegalArgumentException.class, () -> row.getInt("s")).getMessage()
                .contains("secret-text"));
        assertFalse(assertThrows(IllegalArgumentException.class, () -> row.getString("n")).getMessage()
                .contains("424242"));
        assertFalse(assertThrows(IllegalArgumentException.class, () -> row.getBoolean("b")).getMessage()
                .contains("77"));
    }

    @Test
    void aRowEqualsAUserImplementedRowWithTheSameMap() {
        Row library = row("a", 1, "b", "x");
        Row custom = new UserRow(library.toMap());

        assertEquals(library, custom);
        assertEquals(custom, library);
        assertEquals(library.hashCode(), custom.hashCode());
    }

    /** A user-written row over a map, equal to any row with the same map as the Row contract asks. */
    private static final class UserRow implements Row {

        private final Map<String, Object> values;

        UserRow(Map<String, Object> values) {
            this.values = new LinkedHashMap<>(values);
        }

        @Override
        public Object get(String column) {
            return values.get(column);
        }

        @Override
        public <T> T get(String column, Class<T> type) {
            return type.cast(values.get(column));
        }

        @Override
        public String getString(String column) {
            return (String) values.get(column);
        }

        @Override
        public Integer getInt(String column) {
            return (Integer) values.get(column);
        }

        @Override
        public Long getLong(String column) {
            return (Long) values.get(column);
        }

        @Override
        public Double getDouble(String column) {
            return (Double) values.get(column);
        }

        @Override
        public BigDecimal getBigDecimal(String column) {
            return (BigDecimal) values.get(column);
        }

        @Override
        public Boolean getBoolean(String column) {
            return (Boolean) values.get(column);
        }

        @Override
        public boolean has(String column) {
            return values.containsKey(column);
        }

        @Override
        public List<String> columns() {
            return new java.util.ArrayList<>(values.keySet());
        }

        @Override
        public Map<String, Object> toMap() {
            return new LinkedHashMap<>(values);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Row && toMap().equals(((Row) other).toMap());
        }

        @Override
        public int hashCode() {
            return toMap().hashCode();
        }
    }
}
