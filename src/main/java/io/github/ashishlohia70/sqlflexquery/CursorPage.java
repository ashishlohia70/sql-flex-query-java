package io.github.ashishlohia70.sqlflexquery;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * One page of a cursor-paginated result.
 *
 * <pre>{@code
 * QueryResult q = new QueryBuilder("postgres")
 *     .baseQuery(BASE)
 *     .orderBy(Sort.desc("createdAt"), Sort.desc("id"))
 *     .cursorPaginate(20, Cursor.after(afterToken))
 *     .build();
 * List<Map<String, Object>> rows = ...;   // run q.searchQuery() with q.params()
 * CursorPage<Map<String, Object>> page = CursorPage.build(rows, q);
 * }</pre>
 *
 * @param items           at most {@code size} rows, always in the requested sort order
 * @param hasNextPage     whether a page follows
 * @param hasPreviousPage whether a page precedes
 * @param nextCursor      pass to {@link Cursor#after(String)} for the next page; {@code null} when there is none
 * @param prevCursor      pass to {@link Cursor#before(String)} for the previous page; {@code null} when there is none
 * @param <T>             row type
 */
public record CursorPage<T>(List<T> items, boolean hasNextPage, boolean hasPreviousPage,
                            String nextCursor, String prevCursor) {

    public CursorPage {
        items = Collections.unmodifiableList(new ArrayList<>(items));
    }

    /**
     * The same page with each item converted, e.g. entities to DTOs. The cursors are unchanged:
     * they were encoded from the original rows.
     */
    public <R> CursorPage<R> map(Function<? super T, ? extends R> mapper) {
        List<R> mapped = new ArrayList<>(items.size());
        for (T item : items) {
            mapped.add(mapper.apply(item));
        }
        return new CursorPage<>(mapped, hasNextPage, hasPreviousPage, nextCursor, prevCursor);
    }

    /**
     * Builds a page from rows read as maps (column label to value). Each sort key is read from the
     * row by its name, then by the part after the last dot ({@code u.id} as {@code id}), then
     * ignoring case (Oracle and Snowflake return upper-case labels for unquoted columns).
     */
    public static CursorPage<Map<String, Object>> build(List<Map<String, Object>> rows, QueryResult result) {
        return build(rows, result, CursorPage::readFromMap);
    }

    /**
     * Builds a page from rows of any type. {@code sortValue} returns a row's value for a sort key:
     * <pre>{@code
     * CursorPage.build(orders, q, (order, key) -> switch (key) {
     *     case "createdAt" -> order.createdAt();
     *     case "id" -> order.id();
     *     default -> throw new IllegalArgumentException(key);
     * });
     * }</pre>
     *
     * <p>Trims the look-ahead row, restores the requested order for backward pages, and encodes the
     * next/previous cursors from the last and first items.
     *
     * @throws IllegalArgumentException if {@code result} wasn't built with cursor pagination
     * @throws IllegalStateException    if a row has a null sort value
     */
    public static <T> CursorPage<T> build(List<T> rows, QueryResult result, BiFunction<T, String, Object> sortValue) {
        CursorMeta meta = result.cursorMeta();
        if (meta == null) {
            throw new IllegalArgumentException(
                    "CursorPage.build() needs a result built with cursor pagination (cursorPaginate()).");
        }
        int size = meta.size();
        boolean hasMore = rows.size() > size;
        List<T> items = new ArrayList<>(rows.subList(0, Math.min(size, rows.size())));
        boolean forward = meta.direction() == CursorDirection.FORWARD;
        if (!forward) {
            Collections.reverse(items);
        }
        boolean hasNext = forward ? hasMore : meta.hasCursor();
        boolean hasPrevious = forward ? meta.hasCursor() : hasMore;
        String next = hasNext && !items.isEmpty() ? cursorFor(items.get(items.size() - 1), meta.sortBy(), sortValue) : null;
        String prev = hasPrevious && !items.isEmpty() ? cursorFor(items.get(0), meta.sortBy(), sortValue) : null;
        return new CursorPage<>(items, hasNext, hasPrevious, next, prev);
    }

    private static <T> String cursorFor(T row, List<Sort> sortBy, BiFunction<T, String, Object> sortValue) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Sort sort : sortBy) {
            Object value = sortValue.apply(row, sort.key());
            if (value == null) {
                throw new IllegalStateException("Cannot build cursor: sort key \"" + sort.key()
                        + "\" is null in a row. Cursor pagination requires non-null sort columns.");
            }
            values.put(sort.key(), value);
        }
        return CursorCodec.encode(values);
    }

    private static Object readFromMap(Map<String, Object> row, String key) {
        if (row.containsKey(key)) {
            return row.get(key);
        }
        String bare = key.substring(key.lastIndexOf('.') + 1);
        if (row.containsKey(bare)) {
            return row.get(bare);
        }
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            String label = entry.getKey().toLowerCase(Locale.ROOT);
            if (label.equals(key.toLowerCase(Locale.ROOT)) || label.equals(bare.toLowerCase(Locale.ROOT))) {
                return entry.getValue();
            }
        }
        throw new IllegalStateException("Cannot build cursor: row has no \"" + key + "\" field. Select the sort "
                + "column under that name (select() with a column mapper aliases it), or pass a sortValue function.");
    }
}
