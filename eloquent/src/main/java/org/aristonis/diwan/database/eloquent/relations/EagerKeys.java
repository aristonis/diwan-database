package org.aristonis.diwan.database.eloquent.relations;

import org.aristonis.diwan.database.eloquent.CompositeKey;
import org.aristonis.diwan.database.eloquent.Model;
import org.aristonis.diwan.database.eloquent.internal.Access;
import org.aristonis.diwan.database.eloquent.internal.KeyChunks;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Collects, normalises and chunks the keys of an eager load, and matches results back by the same
 * normal form.
 *
 * <p>One normal form serves both sides, so a parent key and a child key are equal exactly when
 * their normal forms are: every whole number becomes a {@code Long}, and so does canonical decimal
 * text such as {@code "42"}, because SQLite and PostgreSQL hand back keys of different Java types
 * for the same column. Text that is not canonical ({@code "01"}, {@code " 1"}, {@code "1.0"},
 * {@code "-0"}) stays text, as does every other string, UUID text included; any other object
 * becomes its {@code toString()}.
 *
 * <p>Date-times share one UTC text form, {@code uuuu-MM-dd HH:mm:ss} with the fraction added only
 * when it is not zero, so a cast moment on a model meets the raw column value in a row: an
 * {@code Instant}, an offset or zoned date-time, a {@code LocalDateTime} (read as UTC), a
 * {@code java.sql.Timestamp} and text such as {@code "2024-01-01T10:00:00Z"} all give
 * {@code "2024-01-01 10:00:00"}. Text counts as a date-time only when all of it fits that shape;
 * zone-less text is read as UTC. Dates keep {@code uuuu-MM-dd}; times of day become
 * {@code HH:mm:ss[.fraction]}, offset times in UTC, and time-only text such as {@code "10:00"}
 * or {@code "07:00:00+00:00"} follows the same rule. A {@code Timestamp} is an instant, read in
 * UTC whatever the JVM zone; a value outside the range of a UTC date-time, such as PostgreSQL
 * {@code infinity}, becomes its {@code toString()}.
 *
 * <p>Laravel drops only {@code null} keys before an integer cast in some paths and casts them to
 * {@code 0} in others, so a parent with no key can load the row whose key is {@code 0}. Here a
 * {@code null} key is dropped on every path, and {@code 0} is an ordinary key.
 *
 * <p>Stateless; safe to use from any thread.
 */
final class EagerKeys {

    /** Canonical decimal integer text: no sign on zero, no leading zero, at most 19 digits. */
    private static final Pattern INTEGER_TEXT = Pattern.compile("0|-?[1-9][0-9]{0,18}");

    /**
     * Date-time text: date, a space or {@code T}, hours and minutes, optional seconds with an
     * optional fraction, optional offset ({@code Z}, {@code +HH:mm}, {@code +HHmm} or {@code +HH}).
     */
    private static final Pattern DATE_TIME_TEXT = Pattern.compile(
            "(\\d{4})-(\\d{2})-(\\d{2})[ T](\\d{2}):(\\d{2})(?::(\\d{2})(?:\\.(\\d{1,9}))?)?"
                    + "(Z|[+-]\\d{2}(?::?\\d{2})?)?");

    /** Time-only text: hours and minutes, optional seconds with fraction, optional offset. */
    private static final Pattern TIME_TEXT = Pattern.compile(
            "(\\d{2}):(\\d{2})(?::(\\d{2})(?:\\.(\\d{1,9}))?)?(Z|[+-]\\d{2}(?::?\\d{2})?)?");

    private static final int NANO_DIGITS = 9;

    /** 2^63 as a double: the first whole double above the {@code long} range. */
    private static final double LONG_RANGE_END = 0x1p63;

    private EagerKeys() {
    }

    /**
     * Returns the normal form of a key: a {@code Long} for any whole number in range and for
     * canonical integer text, the UTC text form for a date-time, the string itself for other text,
     * {@code toString()} otherwise. Two texts that spell the same moment differently, for example
     * with a {@code T} or an offset, share one normal form.
     *
     * @param key the key, or {@code null}
     * @return the normal form, or {@code null} for a {@code null} key
     */
    static Object normalise(Object key) {
        if (key == null || key instanceof Long) {
            return key;
        }
        if (key instanceof Integer || key instanceof Short || key instanceof Byte) {
            return ((Number) key).longValue();
        }
        if (key instanceof String) {
            return normaliseText((String) key);
        }
        try {
            String moment = momentText(key);
            if (moment != null) {
                return moment;
            }
        } catch (DateTimeException e) {
            // Outside the UTC date-time range (PostgreSQL infinity, Instant.MAX): keep toString().
            return key.toString();
        }
        Long whole = wholeNumber(key);
        return whole != null ? whole : key.toString();
    }

    /** Returns the canonical text of a date, time or date-time object, or {@code null} for any other. */
    private static String momentText(Object key) {
        if (key instanceof Instant) {
            return dateTimeText(LocalDateTime.ofInstant((Instant) key, ZoneOffset.UTC));
        }
        if (key instanceof OffsetDateTime) {
            return dateTimeText(((OffsetDateTime) key).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime());
        }
        if (key instanceof ZonedDateTime) {
            return dateTimeText(((ZonedDateTime) key).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime());
        }
        if (key instanceof LocalDateTime) {
            return dateTimeText((LocalDateTime) key);
        }
        if (key instanceof java.sql.Timestamp) {
            return dateTimeText(LocalDateTime.ofInstant(((java.sql.Timestamp) key).toInstant(), ZoneOffset.UTC));
        }
        if (key instanceof LocalDate) {
            return key.toString();
        }
        if (key instanceof java.sql.Date) {
            return ((java.sql.Date) key).toLocalDate().toString();
        }
        if (key instanceof LocalTime) {
            return timeText((LocalTime) key);
        }
        if (key instanceof java.sql.Time) {
            return timeText(((java.sql.Time) key).toLocalTime());
        }
        if (key instanceof OffsetTime) {
            return timeText(((OffsetTime) key).withOffsetSameInstant(ZoneOffset.UTC).toLocalTime());
        }
        return null;
    }

    private static String dateTimeText(LocalDateTime utc) {
        return utc.toLocalDate() + " " + timeText(utc.toLocalTime());
    }

    private static String timeText(LocalTime time) {
        StringBuilder text = new StringBuilder(18);
        appendPadded(text, time.getHour(), 2).append(':');
        appendPadded(text, time.getMinute(), 2).append(':');
        appendPadded(text, time.getSecond(), 2);
        if (time.getNano() != 0) {
            String nanos = String.valueOf(time.getNano());
            StringBuilder fraction = new StringBuilder();
            for (int i = nanos.length(); i < NANO_DIGITS; i++) {
                fraction.append('0');
            }
            fraction.append(nanos);
            int end = fraction.length();
            while (fraction.charAt(end - 1) == '0') {
                end--;
            }
            text.append('.').append(fraction, 0, end);
        }
        return text.toString();
    }

    private static StringBuilder appendPadded(StringBuilder text, int value, int width) {
        String digits = String.valueOf(value);
        for (int i = digits.length(); i < width; i++) {
            text.append('0');
        }
        return text.append(digits);
    }

    private static Object normaliseText(String text) {
        if (!INTEGER_TEXT.matcher(text).matches()) {
            return dateTimeFromText(text);
        }
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            // Nineteen digits above Long.MAX_VALUE: a key no long column holds, so it stays text.
            return text;
        }
    }

    /** Returns the canonical UTC text of date-time text, or the text itself when it is not one. */
    private static String dateTimeFromText(String text) {
        Matcher match = DATE_TIME_TEXT.matcher(text);
        if (!match.matches()) {
            return timeFromText(text);
        }
        try {
            int nano = nanoOf(match.group(7));
            int second = match.group(6) == null ? 0 : Integer.parseInt(match.group(6));
            LocalDateTime local = LocalDateTime.of(Integer.parseInt(match.group(1)),
                    Integer.parseInt(match.group(2)), Integer.parseInt(match.group(3)),
                    Integer.parseInt(match.group(4)), Integer.parseInt(match.group(5)), second, nano);
            String offset = match.group(8);
            if (offset == null) {
                return dateTimeText(local);
            }
            return dateTimeText(local.atOffset(ZoneOffset.of(offset)).withOffsetSameInstant(ZoneOffset.UTC)
                    .toLocalDateTime());
        } catch (DateTimeException e) {
            // A shape that is not a real moment (month 13, offset past 18 hours): the text stays as it is.
            return text;
        }
    }

    /** Returns the canonical UTC text of time-only text, or the text itself when it is not one. */
    private static String timeFromText(String text) {
        Matcher match = TIME_TEXT.matcher(text);
        if (!match.matches()) {
            return text;
        }
        try {
            int second = match.group(3) == null ? 0 : Integer.parseInt(match.group(3));
            LocalTime time = LocalTime.of(Integer.parseInt(match.group(1)), Integer.parseInt(match.group(2)),
                    second, nanoOf(match.group(4)));
            String offset = match.group(5);
            if (offset == null) {
                return timeText(time);
            }
            return timeText(time.atOffset(ZoneOffset.of(offset)).withOffsetSameInstant(ZoneOffset.UTC)
                    .toLocalTime());
        } catch (DateTimeException e) {
            // Not a real time (hour 25, offset past 18 hours): the text stays as it is.
            return text;
        }
    }

    private static int nanoOf(String fraction) {
        return fraction == null ? 0 : Integer.parseInt((fraction + "00000000").substring(0, NANO_DIGITS));
    }

    private static Long wholeNumber(Object key) {
        // bitLength, not BigInteger.longValueExact: the latter needs Android API 31.
        if (key instanceof BigInteger) {
            BigInteger number = (BigInteger) key;
            if (number.bitLength() >= Long.SIZE) {
                return null;
            }
            return number.longValue();
        }
        try {
            if (key instanceof BigDecimal) {
                return ((BigDecimal) key).longValueExact();
            }
        } catch (ArithmeticException e) {
            // A fraction or a value past the long range: no integer key can equal it.
            return null;
        }
        if (key instanceof Double || key instanceof Float) {
            double value = ((Number) key).doubleValue();
            boolean isWhole = !Double.isInfinite(value) && value == Math.rint(value);
            if (isWhole && value >= -LONG_RANGE_END && value < LONG_RANGE_END) {
                return (long) value;
            }
        }
        return null;
    }

    /**
     * Collects the distinct keys of some parents, dropping {@code null}.
     *
     * <p>Each returned key is the first-seen original value of its dedup key, so a bound
     * {@code whereIn} keeps the parent's Java type: text key {@code "123"} binds as text, never as a
     * {@code Long} that PostgreSQL would refuse to compare with a {@code varchar} column. The dedup
     * key is the normal form, except for text that normalising rewrote (date-time text): that is kept
     * by its exact spelling, so every stored spelling reaches the SQL. When every normal form is a
     * {@code Long} the list is sorted ascending by it, as Laravel sorts integer keys; otherwise it keeps first-seen order.
     *
     * @param <P> the parent type
     * @param parents the parents, never {@code null}
     * @param keyOf reads one parent's key, which may be {@code null}
     * @return the keys, a new modifiable list, never {@code null}
     */
    static <P> List<Object> collect(Collection<? extends P> parents, Function<? super P, ?> keyOf) {
        Objects.requireNonNull(keyOf, "keyOf");
        Map<Object, Object> seen = new LinkedHashMap<>();
        boolean isAllLong = true;
        for (P parent : parents) {
            Object original = keyOf.apply(parent);
            Object key = normalise(original);
            if (key == null) {
                continue;
            }
            seen.putIfAbsent(dedupKey(original, key), original);
            isAllLong &= key instanceof Long;
        }
        List<Map.Entry<Object, Object>> entries = new ArrayList<>(seen.entrySet());
        if (isAllLong && entries.size() > 1) {
            entries.sort((a, b) -> Long.compare((Long) normalise(a.getValue()), (Long) normalise(b.getValue())));
        }
        List<Object> keys = new ArrayList<>(entries.size());
        for (Map.Entry<Object, Object> entry : entries) {
            keys.add(entry.getValue());
        }
        return keys;
    }

    /**
     * Returns the key a collected value is deduplicated by: its normal form, or its exact text
     * when it is text that normalising rewrote into something other than a {@code Long}.
     */
    private static Object dedupKey(Object original, Object normal) {
        if (original instanceof String && !(normal instanceof Long)) {
            return original;
        }
        return normal;
    }

    /**
     * Reads a model's key column as stored, the value that goes into the SQL.
     *
     * @param model the model, never {@code null}
     * @param column the column
     * @return the stored value with no cast applied, or {@code null}
     */
    static Object stored(Model model, String column) {
        return Access.eloquent().rawAttribute(model, column);
    }

    /**
     * Returns the normal form of each part of a composite key, in order.
     *
     * @param raw the raw parts, never {@code null}
     * @return a new list of normal forms, or {@code null} when {@code raw} has a {@code null} part
     */
    static List<Object> normaliseParts(List<?> raw) {
        if (raw == null) {
            return null;
        }
        List<Object> parts = new ArrayList<>(raw.size());
        for (Object part : raw) {
            if (part == null) {
                return null;
            }
            parts.add(normalise(part));
        }
        return parts;
    }

    /**
     * Turns a composite key into the value that matches a model to its row: each part in the
     * single-key normal form, so a cast value on the model meets the raw value in the row.
     *
     * @param key the composite key, or {@code null}
     * @return the parts in normal form, or {@code null} when {@code key} is {@code null}
     */
    static List<Object> normaliseTuple(CompositeKey key) {
        if (key == null) {
            return null;
        }
        return normaliseParts(key.values());
    }

    /**
     * Collects the distinct composite keys of some models, reading each column as stored and
     * skipping a model with a {@code null} part. Parts deduplicate as in
     * {@link #collect(Collection, Function)}.
     *
     * @param models the models, never {@code null}
     * @param columns the key columns, in key order, never {@code null}
     * @return the first composite key of each dedup key, in first-seen order, as a new list
     */
    static List<Object> collectTuples(Collection<? extends Model> models, List<String> columns) {
        Map<List<Object>, Object> seen = new LinkedHashMap<>();
        for (Model model : models) {
            List<Object> raw = new ArrayList<>(columns.size());
            for (String column : columns) {
                raw.add(stored(model, column));
            }
            List<Object> normal = normaliseParts(raw);
            if (normal != null) {
                List<Object> dedup = new ArrayList<>(raw.size());
                for (int i = 0; i < raw.size(); i++) {
                    dedup.add(dedupKey(raw.get(i), normal.get(i)));
                }
                seen.putIfAbsent(dedup, CompositeKey.of(raw.toArray()));
            }
        }
        return new ArrayList<>(seen.values());
    }

    /**
     * Returns a key as an exact {@code long} for writing into the SQL.
     *
     * @param key the key, in any form {@link #normalise(Object)} takes
     * @param modelClass the class the key belongs to, for the message
     * @param relation the relation name, for the message
     * @return the key as a {@code long}
     * @throws IllegalArgumentException if the key is not an exact integer; the message names the
     *     key's type, never its value
     */
    static long exactLong(Object key, Class<?> modelClass, String relation) {
        Object normal = normalise(key);
        if (normal instanceof Long) {
            return (Long) normal;
        }
        String type = key == null ? "null" : key.getClass().getName();
        throw new IllegalArgumentException("Key of [" + modelClass.getName() + "] for relation [" + relation
                + "] is not an integer: " + type);
    }

    /**
     * Splits keys into consecutive chunks of at most {@code size} keys, in order.
     *
     * @param <T> the key type
     * @param keys the keys, never {@code null}
     * @param size the largest chunk, at least 1
     * @return the chunks, each a new list, none empty; empty for no keys
     * @throws IllegalArgumentException if {@code size} is below 1
     */
    static <T> List<List<T>> chunks(List<T> keys, int size) {
        return KeyChunks.chunks(keys, size);
    }
}
