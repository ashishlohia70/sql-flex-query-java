package io.github.ashishlohia70.sqlflexquery;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Where a cursor page starts: the first page, the page {@linkplain #after after} a cursor, or the
 * page {@linkplain #before before} one. A cursor is either an opaque token from
 * {@link CursorPage#nextCursor()} / {@link CursorCodec#encode}, or a map of sort-key values.
 *
 * <pre>{@code
 * Cursor.first()
 * Cursor.after(request.getParameter("after"))     // null or "" means the first page
 * Cursor.of(request.getParameter("after"), request.getParameter("before"))
 * Cursor.after(Map.of("createdAt", ts, "id", 42L))
 * }</pre>
 */
public final class Cursor {

    private static final Cursor FIRST = new Cursor(null, null);

    private final Object after;
    private final Object before;

    private Cursor(Object after, Object before) {
        this.after = after;
        this.before = before;
    }

    /** The first page. */
    public static Cursor first() {
        return FIRST;
    }

    /** The page after this token; {@code null} or {@code ""} means the first page. */
    public static Cursor after(String token) {
        return new Cursor(token, null);
    }

    /** The page before this token; {@code null} or {@code ""} means the first page. */
    public static Cursor before(String token) {
        return new Cursor(null, token);
    }

    /** The page after the row with these sort-key values. */
    public static Cursor after(Map<String, ?> values) {
        return new Cursor(copy(values), null);
    }

    /** The page before the row with these sort-key values. */
    public static Cursor before(Map<String, ?> values) {
        return new Cursor(null, copy(values));
    }

    /**
     * Straight from request parameters: at most one of {@code after} and {@code before} may be set
     * (non-empty). The check happens when the query is built.
     */
    public static Cursor of(String after, String before) {
        return new Cursor(after, before);
    }

    Object afterValue() {
        return after;
    }

    Object beforeValue() {
        return before;
    }

    private static Map<String, Object> copy(Map<String, ?> values) {
        return values == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }
}
