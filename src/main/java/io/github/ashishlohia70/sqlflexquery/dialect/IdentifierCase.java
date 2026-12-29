package io.github.ashishlohia70.sqlflexquery.dialect;

import java.util.Locale;

/**
 * How an unquoted key such as {@code status} is folded before the library quotes it.
 * Keys that are already quoted ({@code "Status"}) are never folded.
 */
public enum IdentifierCase {
    /** Quote the key exactly as written. The default for most dialects. */
    AS_IS,
    /** Upper-case the key first, as Oracle and Snowflake do with unquoted names. */
    UPPER,
    /** Lower-case the key first, as PostgreSQL does with unquoted names. */
    LOWER;

    /** Applies this folding to a name. */
    public String apply(String name) {
        return switch (this) {
            case AS_IS -> name;
            case UPPER -> name.toUpperCase(Locale.ROOT);
            case LOWER -> name.toLowerCase(Locale.ROOT);
        };
    }
}
