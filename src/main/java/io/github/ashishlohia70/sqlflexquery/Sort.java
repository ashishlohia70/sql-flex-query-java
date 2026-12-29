package io.github.ashishlohia70.sqlflexquery;

import java.util.Objects;

/**
 * One ORDER BY term: a key (mapped through the column mapper, or quoted) and a direction.
 *
 * @param key       column key
 * @param direction sort direction
 */
public record Sort(String key, SortDirection direction) {

    public Sort {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(direction, "direction");
    }

    public static Sort asc(String key) {
        return new Sort(key, SortDirection.ASC);
    }

    public static Sort desc(String key) {
        return new Sort(key, SortDirection.DESC);
    }

    /** This term with the opposite direction. */
    public Sort reverse() {
        return new Sort(key, direction.reverse());
    }
}
