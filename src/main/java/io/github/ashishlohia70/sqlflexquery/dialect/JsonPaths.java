package io.github.ashishlohia70.sqlflexquery.dialect;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Validates and formats JSON paths.
 *
 * <p>JSON paths are written into the SQL text as string literals, because Oracle (and SQL Server
 * 2016) do not accept a bind variable there. Validation is what keeps that safe. Every formatter
 * validates before it formats, so a dialect cannot produce a path literal from unchecked input.
 *
 * <p>A path is a list of segments: a {@link String} is an object key (letters, digits and
 * underscores, not starting with a digit) and an {@link Integer} or {@link Long} is an array
 * index (non-negative). Nothing in that set needs escaping in any dialect's path syntax, and
 * none of it can end a string literal.
 */
public final class JsonPaths {

    private static final Pattern KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private JsonPaths() {
    }

    /**
     * Validates a JSON path and returns an unmodifiable copy of it.
     *
     * @throws IllegalArgumentException if the path is empty or a segment is invalid
     */
    public static List<Object> validate(List<?> path) {
        if (path == null || path.isEmpty()) {
            throw new IllegalArgumentException(
                    "Invalid JSON path: expected a non-empty list of keys (strings) and array indexes (integers).");
        }
        List<Object> checked = new ArrayList<>(path.size());
        for (Object segment : path) {
            if (segment instanceof String key && KEY.matcher(key).matches()) {
                checked.add(key);
            } else if ((segment instanceof Integer || segment instanceof Long)
                    && ((Number) segment).longValue() >= 0) {
                checked.add(((Number) segment).longValue());
            } else {
                throw new IllegalArgumentException("Invalid JSON path segment " + describe(segment)
                        + ": a key may contain only letters, digits and underscores and must not start with a digit;"
                        + " an array index must be a non-negative integer.");
            }
        }
        return List.copyOf(checked);
    }

    /**
     * Checks the JSON column expression. It is raw SQL written by the developer and is inserted
     * verbatim, like a column mapper value, so it must never hold client input.
     */
    public static String column(String column) {
        if (column == null || column.isBlank()) {
            throw new IllegalArgumentException("Invalid JSON column: expected a non-empty SQL expression.");
        }
        return column;
    }

    /** SQL/JSON path, e.g. {@code $.address.lines[0]} (MySQL, SQLite, SQL Server, Oracle). */
    public static String toDollarPath(List<?> path) {
        StringBuilder out = new StringBuilder("$");
        for (Object segment : validate(path)) {
            if (segment instanceof Long index) {
                out.append('[').append(index).append(']');
            } else {
                out.append('.').append(segment);
            }
        }
        return out.toString();
    }

    /** PostgreSQL text-array path for {@code #>>}, e.g. {@code {address,lines,0}}. */
    public static String toPgPath(List<?> path) {
        StringBuilder out = new StringBuilder("{");
        List<Object> checked = validate(path);
        for (int i = 0; i < checked.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(checked.get(i));
        }
        return out.append('}').toString();
    }

    /** Snowflake {@code GET_PATH} path, e.g. {@code address.lines[0]}. */
    public static String toSnowflakePath(List<?> path) {
        StringBuilder out = new StringBuilder();
        List<Object> checked = validate(path);
        for (int i = 0; i < checked.size(); i++) {
            Object segment = checked.get(i);
            if (segment instanceof Long index) {
                out.append('[').append(index).append(']');
            } else {
                out.append(i == 0 ? "" : ".").append(segment);
            }
        }
        return out.toString();
    }

    private static String describe(Object segment) {
        if (segment == null) {
            return "null";
        }
        if (segment instanceof String s) {
            return "\"" + (s.length() > 32 ? s.substring(0, 32) + "..." : s) + "\"";
        }
        if (segment instanceof Number) {
            return segment.toString();
        }
        return segment.getClass().getSimpleName();
    }
}
