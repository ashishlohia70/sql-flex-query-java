package io.github.ashishlohia70.sqlflexquery.dialect;

import java.util.List;

/**
 * MySQL 8: {@code ?} placeholders, {@code `backticks`}, {@code LIMIT n OFFSET m}.
 *
 * <p>Case-insensitive LIKE relies on the column's collation (MySQL's default collations are
 * case-insensitive), so {@code ignoreCase} adds no {@code LOWER()} and an index on the column
 * still works. On a case-sensitive collation ({@code utf8mb4_bin}, {@code *_as_cs}) that makes
 * {@code ignoreCase} case-sensitive. For such columns, register a subclass that restores it:
 * <pre>{@code
 * Dialects.register("mysql", () -> new MySQLDialect() {
 *     public String lowerFunction(String column) { return "LOWER(" + column + ")"; }
 *     public Object lowerValue(Object value) {
 *         return value instanceof String s ? s.toLowerCase(Locale.ROOT) : value;
 *     }
 * });
 * }</pre>
 * MySQL has no RETURNING clause.
 */
public class MySQLDialect implements Dialect {

    @Override
    public String name() {
        return "mysql";
    }

    @Override
    public String nativePlaceholder(int position) {
        return "?";
    }

    @Override
    public String openQuote() {
        return "`";
    }

    @Override
    public String closeQuote() {
        return "`";
    }

    @Override
    public String lowerFunction(String column) {
        return column;
    }

    @Override
    public Object lowerValue(Object value) {
        return value;
    }

    /**
     * {@code JSON_UNQUOTE(JSON_EXTRACT(...))} alone turns a JSON null into the string 'null'. The
     * {@code JSON_TYPE} check maps it to SQL NULL, so NULL / NOT_NULL match the other dialects.
     * A missing key is already SQL NULL. {@code CAST(... AS DOUBLE)} needs MySQL 8.0.17+.
     */
    @Override
    public String jsonExtract(String column, List<Object> path, JsonType type) {
        String extract = "JSON_EXTRACT(" + JsonPaths.column(column) + ", '" + JsonPaths.toDollarPath(path) + "')";
        String text = "(CASE WHEN JSON_TYPE(" + extract + ") = 'NULL' THEN NULL ELSE JSON_UNQUOTE(" + extract + ") END)";
        return type == JsonType.DECIMAL ? "CAST(" + text + " AS DECIMAL(65,30))"
                : type == JsonType.NUMBER ? "CAST(" + text + " AS DOUBLE)" : text;
    }
}
