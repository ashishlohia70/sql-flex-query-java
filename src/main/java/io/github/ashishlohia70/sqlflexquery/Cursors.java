package io.github.ashishlohia70.sqlflexquery;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Validates cursor input. Package-private: used by {@link QueryBuilder}. */
final class Cursors {

    private Cursors() {
    }

    /** A validated cursor: its direction and the sort-key values to seek past ({@code null} on the first page). */
    record Resolved(CursorDirection direction, Map<String, Object> values) {
    }

    /**
     * Validates cursor pagination input and decodes the cursor, if any.
     *
     * <p>Cursors usually come straight from client requests, so only the {@code sortBy} keys are
     * read from them, and every value must be a plain scalar (string, number, boolean, date/time
     * or UUID). NULL is rejected because it can't be compared with {@code <} / {@code >}. A value
     * whose key has a {@link ValueType} is converted to it, so a tampered token is an
     * {@code IllegalArgumentException} here rather than a database error.
     */
    static Resolved resolve(Cursor cursor, List<Sort> sortBy, long size, Map<String, ValueType> types) {
        if (sortBy.isEmpty()) {
            throw new IllegalStateException("Cursor pagination requires orderBy(). End it with a unique column "
                    + "(e.g. id) so every row has a distinct position.");
        }
        if (size < 1) {
            throw new IllegalArgumentException("Cursor pagination requires size to be a positive integer.");
        }
        boolean hasAfter = isSet(cursor.afterValue());
        boolean hasBefore = isSet(cursor.beforeValue());
        if (hasAfter && hasBefore) {
            throw new IllegalArgumentException("Cursor pagination accepts either \"after\" or \"before\", not both.");
        }
        CursorDirection direction = hasBefore ? CursorDirection.BACKWARD : CursorDirection.FORWARD;
        if (!hasAfter && !hasBefore) {
            return new Resolved(direction, null);
        }

        Object raw = hasBefore ? cursor.beforeValue() : cursor.afterValue();
        Map<?, ?> decoded = raw instanceof String token ? CursorCodec.decode(token) : (Map<?, ?>) raw;

        Map<String, Object> values = new LinkedHashMap<>();
        for (Sort sort : sortBy) {
            String key = sort.key();
            if (!decoded.containsKey(key)) {
                throw new IllegalArgumentException("Cursor is missing a value for sort key \"" + key
                        + "\". Was it created with a different orderBy?");
            }
            Object value = decoded.get(key);
            if (value == null) {
                throw new IllegalArgumentException("Cursor value for sort key \"" + key
                        + "\" is null. Cursor pagination requires non-null sort columns.");
            }
            if (!isBindable(value)) {
                throw new IllegalArgumentException("Cursor value for sort key \"" + key
                        + "\" must be a string, number, boolean, date/time or UUID.");
            }
            ValueType type = types.get(key);
            if (type != null) {
                try {
                    value = type.convert(value);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("Cursor value for sort key \"" + key + "\" must be "
                            + type.expected() + ".");
                }
            }
            values.put(key, value);
        }
        return new Resolved(direction, values);
    }

    /** Flips every sort direction (used to read backward from a {@code before} cursor). */
    static List<Sort> reverse(List<Sort> sortBy) {
        List<Sort> reversed = new ArrayList<>(sortBy.size());
        for (Sort s : sortBy) {
            reversed.add(s.reverse());
        }
        return reversed;
    }

    static boolean isBindable(Object value) {
        if (value instanceof Double d) {
            return Double.isFinite(d);
        }
        if (value instanceof Float f) {
            return Float.isFinite(f);
        }
        return value instanceof String || value instanceof Boolean || value instanceof Character
                || value instanceof Integer || value instanceof Long || value instanceof Short
                || value instanceof Byte || value instanceof BigInteger || value instanceof BigDecimal
                || value instanceof Date || value instanceof Temporal || value instanceof UUID;
    }

    private static boolean isSet(Object value) {
        return value != null && !(value instanceof String s && s.isEmpty());
    }
}
