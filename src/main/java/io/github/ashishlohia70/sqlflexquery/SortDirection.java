package io.github.ashishlohia70.sqlflexquery;

import java.util.Locale;

/** Sort direction. Being an enum, it can never carry SQL from a request into the ORDER BY clause. */
public enum SortDirection {
    ASC,
    DESC;

    /** The opposite direction. */
    public SortDirection reverse() {
        return this == ASC ? DESC : ASC;
    }

    /**
     * Parses {@code "asc"} or {@code "desc"}, ignoring case.
     *
     * @throws IllegalArgumentException for anything else
     */
    public static SortDirection from(String name) {
        if (name != null) {
            String n = name.trim().toUpperCase(Locale.ROOT);
            if (n.equals("ASC")) {
                return ASC;
            }
            if (n.equals("DESC")) {
                return DESC;
            }
        }
        throw new IllegalArgumentException("Invalid sort direction: expected ASC or DESC, received " + name + ".");
    }
}
