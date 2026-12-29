package io.github.ashishlohia70.sqlflexquery;

/**
 * Bounds on what a {@link QueryRequest} may ask for, set with {@link QueryBuilder#requestLimits}.
 * A request over a limit is rejected with a {@link QueryRequestException}.
 *
 * <pre>
 * .requestLimits(RequestLimits.DEFAULT.withMaxPageSize(500))
 * </pre>
 *
 * @param defaultPageSize page size when neither the request nor the definition gives one
 * @param maxPageSize     largest page size a request may ask for
 * @param maxConditions   most conditions in each of textSearch, where and having
 * @param maxListValues   most values in one {@code in} list
 * @param maxSortTerms    most orderBy terms
 * @param maxOffset       most rows a page number may skip, {@code (page - 1) * size}. The database
 *                        still reads every skipped row, so deep pages get slower and slower; cursor
 *                        pages cost the same at any depth.
 */
public record RequestLimits(int defaultPageSize, int maxPageSize, int maxConditions, int maxListValues,
                            int maxSortTerms, long maxOffset) {

    /**
     * Pages of 20, at most 100 rows; 20 conditions per list; 100 values per {@code in}; 5 sort
     * terms; page numbers that skip at most 10,000 rows (page 501 at size 20).
     */
    public static final RequestLimits DEFAULT = new RequestLimits(20, 100, 20, 100, 5, 10_000);

    public RequestLimits {
        if (defaultPageSize < 1 || maxPageSize < 1 || maxConditions < 1 || maxListValues < 1 || maxSortTerms < 1
                || maxOffset < 0) {
            throw new IllegalArgumentException("Request limits must be positive (maxOffset may be 0):"
                    + " defaultPageSize=" + defaultPageSize + ", maxPageSize=" + maxPageSize
                    + ", maxConditions=" + maxConditions + ", maxListValues=" + maxListValues
                    + ", maxSortTerms=" + maxSortTerms + ", maxOffset=" + maxOffset);
        }
        if (defaultPageSize > maxPageSize) {
            throw new IllegalArgumentException("defaultPageSize (" + defaultPageSize + ") is above maxPageSize ("
                    + maxPageSize + ")");
        }
    }

    public RequestLimits withDefaultPageSize(int value) {
        return new RequestLimits(value, maxPageSize, maxConditions, maxListValues, maxSortTerms, maxOffset);
    }

    public RequestLimits withMaxPageSize(int value) {
        return new RequestLimits(Math.min(defaultPageSize, value), value, maxConditions, maxListValues, maxSortTerms,
                maxOffset);
    }

    public RequestLimits withMaxConditions(int value) {
        return new RequestLimits(defaultPageSize, maxPageSize, value, maxListValues, maxSortTerms, maxOffset);
    }

    public RequestLimits withMaxListValues(int value) {
        return new RequestLimits(defaultPageSize, maxPageSize, maxConditions, value, maxSortTerms, maxOffset);
    }

    public RequestLimits withMaxSortTerms(int value) {
        return new RequestLimits(defaultPageSize, maxPageSize, maxConditions, maxListValues, value, maxOffset);
    }

    /** With {@code 0}, requests can only ask for the first page by number (cursor pages are unaffected). */
    public RequestLimits withMaxOffset(long value) {
        return new RequestLimits(defaultPageSize, maxPageSize, maxConditions, maxListValues, maxSortTerms, value);
    }
}
