package io.github.ashishlohia70.sqlflexquery.dialect;

import java.util.List;

/**
 * Snowflake: {@code ?} placeholders, {@code "double quotes"} with unquoted keys folded to upper
 * case, {@code LIMIT n OFFSET m}. LIKE is case-sensitive, so {@code ignoreCase} uses {@code LOWER()}.
 */
public class SnowflakeDialect implements Dialect {

    @Override
    public String name() {
        return "snowflake";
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

    /** Snowflake stores unquoted names in upper case, so {@code status} must be quoted as {@code "STATUS"}. */
    @Override
    public IdentifierCase identifierCase() {
        return IdentifierCase.UPPER;
    }

    /**
     * {@code GET_PATH} returns a VARIANT; the cast turns it into a plain SQL value. The column must
     * be a VARIANT (or OBJECT/ARRAY); wrap a VARCHAR column in {@code PARSE_JSON(...)}.
     */
    @Override
    public String jsonExtract(String column, List<Object> path, JsonType type) {
        String variant = "GET_PATH(" + JsonPaths.column(column) + ", '" + JsonPaths.toSnowflakePath(path) + "')";
        String cast = type == JsonType.DECIMAL ? "NUMBER(38,18)" : type == JsonType.NUMBER ? "FLOAT" : "STRING";
        return variant + "::" + cast;
    }
}
