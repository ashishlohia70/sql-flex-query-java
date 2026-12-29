package io.github.ashishlohia70.sqlflexquery.dialect;

import java.util.List;

/** PostgreSQL: native {@code $1} placeholders, {@code "double quotes"}, {@code LIMIT n OFFSET m}, {@code RETURNING}. */
public class PostgresDialect implements Dialect {

    @Override
    public String name() {
        return "postgres";
    }

    @Override
    public String nativePlaceholder(int position) {
        return "$" + position;
    }

    @Override
    public String openQuote() {
        return "\"";
    }

    @Override
    public String closeQuote() {
        return "\"";
    }

    /** {@code #>>} returns the value at the path as text, for both json and jsonb columns. */
    @Override
    public String jsonExtract(String column, List<Object> path, JsonType type) {
        String text = "(" + JsonPaths.column(column) + " #>> '" + JsonPaths.toPgPath(path) + "')";
        return type.isNumeric() ? text + "::numeric" : text;
    }

    @Override
    public ReturningStyle returningStyle() {
        return ReturningStyle.RETURNING;
    }
}
