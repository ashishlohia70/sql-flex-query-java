package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.PlaceholderStyle;

final class TestSql {

    private TestSql() {
    }

    /** Collapses whitespace runs, so multi-line templates compare as one line. */
    static String squash(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }

    /**
     * A builder writing the dialect's native placeholders ({@code $1}, {@code @p1}, {@code :1}).
     * Tests about placeholder numbering use these, because {@code ?} can't show the numbering.
     */
    static QueryBuilder nativeBuilder(String dialect) {
        return new QueryBuilder(dialect).placeholders(PlaceholderStyle.NATIVE);
    }

    /** Helpers writing the dialect's native placeholders. */
    static DialectHelpers nativeHelpers(String dialect) {
        return DialectHelpers.of(dialect, PlaceholderStyle.NATIVE);
    }
}
