package io.github.ashishlohia70.sqlflexquery;

import java.util.List;

/**
 * Carried on {@link QueryResult#cursorMeta()} when cursor pagination is used; {@link CursorPage#build}
 * needs it to turn fetched rows into a page.
 *
 * @param sortBy    sort order as requested (not reversed for backward pages)
 * @param size      requested page size; the search query fetches {@code size + 1} rows
 * @param direction which way this page reads
 * @param hasCursor whether an after/before cursor was given ({@code false} on the first page)
 */
public record CursorMeta(List<Sort> sortBy, int size, CursorDirection direction, boolean hasCursor) {

    public CursorMeta {
        sortBy = List.copyOf(sortBy);
    }
}
