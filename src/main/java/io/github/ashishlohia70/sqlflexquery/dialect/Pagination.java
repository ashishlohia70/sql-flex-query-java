package io.github.ashishlohia70.sqlflexquery.dialect;

/**
 * Validates page numbers and sizes before they are written into a LIMIT/OFFSET/FETCH clause.
 * Those clauses can't use bind parameters portably, so this check is what keeps them safe.
 */
public final class Pagination {

    private Pagination() {
    }

    /**
     * Checks that a page or size is a non-negative number.
     *
     * @param name {@code "page"} or {@code "size"}, used in the error message
     * @return the value
     * @throws IllegalArgumentException if it is negative
     */
    public static long check(long value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(
                    "Invalid " + name + ": expected a non-negative integer, received " + value + ".");
        }
        return value;
    }

    /**
     * Validates both numbers and returns the row offset of a 1-based page:
     * {@code (page - 1) * size}, or 0 when either is 0 (meaning "no pagination").
     *
     * @throws IllegalArgumentException if either is negative or the offset overflows a long
     */
    public static long offset(long page, long size) {
        check(page, "page");
        check(size, "size");
        if (page == 0 || size == 0) {
            return 0;
        }
        try {
            return Math.multiplyExact(page - 1, size);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Invalid page: offset (page - 1) * size overflows.", e);
        }
    }
}
