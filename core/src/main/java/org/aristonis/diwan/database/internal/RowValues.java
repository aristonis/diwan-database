package org.aristonis.diwan.database.internal;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Set;

/** Converts a row value to a requested Java type under the rules {@code Row} documents. */
final class RowValues {

    private RowValues() {
    }

    static IllegalArgumentException missing(String column, Set<String> columns) {
        return new IllegalArgumentException(
                "Column \"" + column + "\" is not in this row; columns: " + new ArrayList<>(columns));
    }

    // Names the two types only: the value itself may be personal data.
    private static IllegalArgumentException wrongType(String column, Object value, Class<?> wanted) {
        return new IllegalArgumentException(
                "Column \"" + column + "\" holds " + value.getClass().getName() + ", not " + wanted.getName());
    }

    private static boolean isIntegral(Object value) {
        return value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long || value instanceof BigInteger;
    }

    static String asString(String column, Object value) {
        if (value == null || value instanceof String) {
            return (String) value;
        }
        throw wrongType(column, value, String.class);
    }

    static Long asLong(String column, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return ((Number) value).longValue();
        }
        if (value instanceof BigInteger) {
            // BigInteger.longValueExact is above the Android API level the library supports.
            BigInteger big = (BigInteger) value;
            if (big.bitLength() >= Long.SIZE) {
                throw new ArithmeticException("BigInteger out of long range");
            }
            return big.longValue();
        }
        if (value instanceof BigDecimal) {
            return ((BigDecimal) value).longValueExact();
        }
        throw wrongType(column, value, Long.class);
    }

    static Integer asInt(String column, Object value) {
        Long wide = asLongFor(column, value, Integer.class);
        return wide == null ? null : Math.toIntExact(wide);
    }

    private static Long asLongFor(String column, Object value, Class<?> wanted) {
        try {
            return asLong(column, value);
        } catch (IllegalArgumentException failure) {
            throw wrongType(column, value, wanted);
        }
    }

    static Double asDouble(String column, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        throw wrongType(column, value, Double.class);
    }

    static BigDecimal asBigDecimal(String column, Object value) {
        if (value == null || value instanceof BigDecimal) {
            return (BigDecimal) value;
        }
        if (value instanceof BigInteger) {
            return new BigDecimal((BigInteger) value);
        }
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return BigDecimal.valueOf(((Number) value).longValue());
        }
        if (value instanceof Float || value instanceof Double) {
            double number = ((Number) value).doubleValue();
            if (Double.isNaN(number) || Double.isInfinite(number)) {
                throw wrongType(column, value, BigDecimal.class);
            }
            return BigDecimal.valueOf(number);
        }
        throw wrongType(column, value, BigDecimal.class);
    }

    static Boolean asBoolean(String column, Object value) {
        if (value == null || value instanceof Boolean) {
            return (Boolean) value;
        }
        if (isIntegral(value)) {
            if (isNumber(value, 0)) {
                return Boolean.FALSE;
            }
            if (isNumber(value, 1)) {
                return Boolean.TRUE;
            }
        }
        throw wrongType(column, value, Boolean.class);
    }

    private static boolean isNumber(Object integral, long expected) {
        if (integral instanceof BigInteger) {
            return integral.equals(BigInteger.valueOf(expected));
        }
        return ((Number) integral).longValue() == expected;
    }

    @SuppressWarnings("unchecked")
    static <T> T as(String column, Object value, Class<T> type) {
        if (value == null) {
            return null;
        }
        Class<?> target = boxed(type);
        Object converted;
        if (target == Integer.class) {
            converted = asInt(column, value);
        } else if (target == Long.class) {
            converted = asLong(column, value);
        } else if (target == Double.class) {
            converted = asDouble(column, value);
        } else if (target == BigDecimal.class) {
            converted = asBigDecimal(column, value);
        } else if (target == Boolean.class) {
            converted = asBoolean(column, value);
        } else if (target == String.class) {
            converted = asString(column, value);
        } else if (type.isInstance(value)) {
            converted = value;
        } else {
            throw wrongType(column, value, type);
        }
        return (T) converted;
    }

    private static Class<?> boxed(Class<?> type) {
        if (type == int.class) {
            return Integer.class;
        }
        if (type == long.class) {
            return Long.class;
        }
        if (type == double.class) {
            return Double.class;
        }
        if (type == boolean.class) {
            return Boolean.class;
        }
        return type;
    }
}
