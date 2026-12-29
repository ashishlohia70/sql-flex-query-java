package io.github.ashishlohia70.sqlflexquery.dialect;

import java.util.List;

/** SQLite: {@code ?} placeholders, {@code "double quotes"}, {@code LIMIT n OFFSET m}, {@code RETURNING} (3.35+). */
public class SQLiteDialect implements Dialect {

    @Override
    public String name() {
        return "sqlite";
    }

    @Override
    public String nativePlaceholder(int position) {
        return "?";
    }

    @Override
    public String openQuote() {
        return "\"";
    }

    @Override
    public String closeQuote() {
        return "\"";
    }

    /**
     * {@code json_extract()} returns native types (a JSON number comes back as INTEGER/REAL), and
     * SQLite never treats 30 and '30' as equal. The cast makes TEXT really text and NUMBER really
     * numeric, as on the other dialects.
     */
    @Override
    public String jsonExtract(String column, List<Object> path, JsonType type) {
        String extract = "json_extract(" + JsonPaths.column(column) + ", '" + JsonPaths.toDollarPath(path) + "')";
        return "CAST(" + extract + " AS " + (type.isNumeric() ? "NUMERIC" : "TEXT") + ")";
    }

    @Override
    public ReturningStyle returningStyle() {
        return ReturningStyle.RETURNING;
    }
}
