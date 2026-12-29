package io.github.ashishlohia70.sqlflexquery;

import java.util.Locale;

/** A comparison in a {@link Criteria}. */
public enum Operation {
    /** {@code col = ?} */
    EQ,
    /** {@code col <> ?} */
    NEQ,
    /** {@code col LIKE ?}, with the value as a pattern. */
    LIKE,
    /** {@code col NOT LIKE ?}, with the value as a pattern. */
    NOT_LIKE,
    /** {@code col > ?} */
    GT,
    /** {@code col < ?} */
    LT,
    /** {@code col >= ?} */
    GTE,
    /** {@code col <= ?} */
    LTE,
    /** {@code col IN (?, ?)}. An empty list becomes {@code 1 = 0}. */
    IN,
    /** {@code col IS NULL} */
    NULL,
    /** {@code col IS NOT NULL} */
    NOT_NULL,
    /** Half-open range: {@code (col >= ? AND col < ?)}, so the second value is excluded. */
    BETWEEN,
    /** {@code col LIKE ? ESCAPE '!'} with {@code %text%}: the text is literal, its wildcards escaped. */
    CONTAINS,
    /** {@code col LIKE ? ESCAPE '!'} with {@code text%}: the text is literal, its wildcards escaped. */
    STARTS_WITH,
    /** {@code col LIKE ? ESCAPE '!'} with {@code %text}: the text is literal, its wildcards escaped. */
    ENDS_WITH;

    /**
     * Parses an operation name, ignoring case and underscores, so {@code "gte"}, {@code "startsWith"}
     * and {@code "STARTS_WITH"} all work. {@code "isNull"} and {@code "isNotNull"} are accepted for
     * {@link #NULL} and {@link #NOT_NULL}.
     *
     * @throws IllegalArgumentException if the name is not an operation
     */
    public static Operation from(String name) {
        if (name != null) {
            String wanted = name.trim().replace("_", "").toUpperCase(Locale.ROOT);
            for (Operation op : values()) {
                if (op.name().replace("_", "").equals(wanted)) {
                    return op;
                }
            }
            if (wanted.equals("ISNULL")) {
                return NULL;
            }
            if (wanted.equals("ISNOTNULL")) {
                return NOT_NULL;
            }
        }
        throw new IllegalArgumentException("Unsupported operation: " + name);
    }

    /** Whether this is CONTAINS, STARTS_WITH or ENDS_WITH. */
    boolean matchesText() {
        return this == CONTAINS || this == STARTS_WITH || this == ENDS_WITH;
    }
}
