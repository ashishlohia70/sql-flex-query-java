package io.github.ashishlohia70.sqlflexquery;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * One page of an offset-paginated result with the totals a data table needs, ready to return from
 * a REST endpoint as JSON. The counterpart of {@link CursorPage} for {@link QueryBuilder#paginate}.
 *
 * <pre>{@code
 * QueryResult q = USERS.newQuery(params).build();
 * List<UserRow> rows = jdbc.sql(q.searchQuery()).params(q.params()).query(UserRow.class).list();
 * long total = jdbc.sql(q.countQuery()).params(q.countParams()).query(Long.class).single();
 * return OffsetPage.build(rows, total, q);
 * // {"items": [...], "page": 2, "size": 20, "total": 57, "totalPages": 3, "hasNextPage": true, ...}
 * }</pre>
 *
 * @param items           the rows of this page
 * @param page            the 1-based page number
 * @param size            rows per page
 * @param total           rows matching the filters, from the count query
 * @param totalPages      pages of {@code size} rows; 0 when nothing matches
 * @param hasNextPage     whether a later page has rows
 * @param hasPreviousPage whether this isn't the first page
 * @param <T>             row type
 */
public record OffsetPage<T>(List<T> items, long page, long size, long total, long totalPages,
                            boolean hasNextPage, boolean hasPreviousPage) {

    public OffsetPage {
        items = Collections.unmodifiableList(new ArrayList<>(items));
    }

    /**
     * Builds a page from the rows of {@code result}'s search query and the number its count query
     * returned. The page and size come from {@code result}, so they include the defaults a
     * {@link QueryRequest} without them gets.
     *
     * @throws IllegalArgumentException if {@code result} isn't offset-paginated, or {@code total} is negative
     */
    public static <T> OffsetPage<T> build(List<T> items, long total, QueryResult result) {
        Objects.requireNonNull(items, "items");
        if (result.cursorMeta() != null) {
            throw new IllegalArgumentException(
                    "OffsetPage.build() got a cursor-paginated result: use CursorPage.build() instead.");
        }
        if (result.page() == 0 || result.size() == 0) {
            throw new IllegalArgumentException(
                    "OffsetPage.build() needs a result built with offset pagination (paginate(page, size)).");
        }
        if (total < 0) {
            throw new IllegalArgumentException("total must not be negative: " + total);
        }
        long page = result.page();
        long size = result.size();
        long totalPages = total / size + (total % size == 0 ? 0 : 1);
        return new OffsetPage<>(items, page, size, total, totalPages, page < totalPages, page > 1);
    }

    /** The same page with each item converted, e.g. entities to DTOs: {@code page.map(UserDto::from)}. */
    public <R> OffsetPage<R> map(Function<? super T, ? extends R> mapper) {
        List<R> mapped = new ArrayList<>(items.size());
        for (T item : items) {
            mapped.add(mapper.apply(item));
        }
        return new OffsetPage<>(mapped, page, size, total, totalPages, hasNextPage, hasPreviousPage);
    }
}
