package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.Dialect;
import io.github.ashishlohia70.sqlflexquery.dialect.Dialects;
import io.github.ashishlohia70.sqlflexquery.dialect.JsonPaths;
import io.github.ashishlohia70.sqlflexquery.dialect.JsonType;
import io.github.ashishlohia70.sqlflexquery.dialect.Pagination;
import io.github.ashishlohia70.sqlflexquery.dialect.PlaceholderStyle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Dialect-aware helpers for INSERT, UPDATE, DELETE, JSON columns and custom SQL.
 *
 * <pre>{@code
 * DialectHelpers h = DialectHelpers.of("postgres");
 * h.insertInto("users").row(data).returning("id").build();
 * h.update("users").set("status", "ARCHIVED").where(Criteria.eq("id", 42)).build();
 * h.deleteFrom("users").where(Criteria.isNotNull("deletedAt")).build();
 * h.jsonNumber("u.data", "address", "zip");   // (u.data #>> '{address,zip}')::numeric
 * }</pre>
 *
 * <p>Instances are immutable and thread-safe.
 */
public final class DialectHelpers {

    private final Dialect dialect;

    private DialectHelpers(Dialect dialect) {
        this.dialect = dialect;
    }

    /** Helpers for a dialect name, e.g. {@code "mysql"}. */
    public static DialectHelpers of(String dialect) {
        return new DialectHelpers(Dialects.of(dialect));
    }

    /** Helpers for a dialect name with a placeholder style, e.g. {@link PlaceholderStyle#NATIVE}. */
    public static DialectHelpers of(String dialect, PlaceholderStyle placeholderStyle) {
        return new DialectHelpers(Dialects.of(dialect, placeholderStyle));
    }

    /** Helpers for a dialect instance. */
    public static DialectHelpers of(Dialect dialect) {
        return new DialectHelpers(dialect);
    }

    public Dialect dialect() {
        return dialect;
    }

    public String name() {
        return dialect.name();
    }

    // ---- Statements ------------------------------------------------------------------------

    /** Starts an INSERT. The table name is quoted like a key ({@code public.users} stays as written). */
    public InsertBuilder insertInto(String table) {
        return new InsertBuilder(dialect, table);
    }

    /** Starts an UPDATE. */
    public UpdateBuilder update(String table) {
        return new UpdateBuilder(dialect, table);
    }

    /** Starts a DELETE. */
    public DeleteBuilder deleteFrom(String table) {
        return new DeleteBuilder(dialect, table);
    }

    // ---- JSON ------------------------------------------------------------------------------

    /**
     * The SQL expression for the scalar at {@code path} inside a JSON column. Put it in a column
     * mapper; the key then works in where, having, text search, orderBy, select and cursor
     * pagination like any column.
     *
     * @param column raw SQL for the JSON column, e.g. {@code u.data}; never client input
     * @param path   keys (letters, digits, underscores) and array indexes (non-negative integers),
     *               validated and written into the SQL text
     * @param type   {@link JsonType#TEXT}, {@link JsonType#NUMBER} (numeric comparison and sorting) or
     *               {@link JsonType#DECIMAL} (exact numeric, for amounts)
     */
    public String jsonPath(String column, List<?> path, JsonType type) {
        // Validate before the dialect sees them: a custom dialect may interpolate as-is.
        String checkedColumn = JsonPaths.column(column);
        List<Object> checkedPath = JsonPaths.validate(path);
        return dialect.jsonExtract(checkedColumn, checkedPath, type == null ? JsonType.TEXT : type);
    }

    /** {@link #jsonPath} as text: {@code jsonText("u.data", "address", "city")}. */
    public String jsonText(String column, Object... path) {
        return jsonPath(column, Arrays.asList(path), JsonType.TEXT);
    }

    /** {@link #jsonPath} as a number: {@code jsonNumber("u.data", "age")}. */
    public String jsonNumber(String column, Object... path) {
        return jsonPath(column, Arrays.asList(path), JsonType.NUMBER);
    }

    /** {@link #jsonPath} as an exact decimal, for amounts: {@code jsonDecimal("o.data", "total")}. */
    public String jsonDecimal(String column, Object... path) {
        return jsonPath(column, Arrays.asList(path), JsonType.DECIMAL);
    }

    // ---- Building blocks -------------------------------------------------------------------

    /**
     * The placeholder for a 1-based position: {@code ?}, or {@code $1} / {@code @p1} / {@code :1}
     * with {@link PlaceholderStyle#NATIVE}.
     */
    public String placeholder(int position) {
        return dialect.placeholder(position);
    }

    /** Quotes an identifier exactly, escaping embedded quote characters. */
    public String quoteIdentifier(String identifier) {
        return dialect.quoteIdentifier(identifier);
    }

    /** The mapped expression for a key, or the key quoted as an identifier (see {@link Identifiers}). */
    public String getKey(Map<String, String> columnMapper, String key) {
        return Identifiers.key(columnMapper, key, dialect);
    }

    /** One condition, appending its values to {@code params}. */
    public String buildClause(Criteria criteria, List<Object> params, Map<String, String> columnMapper) {
        return Clauses.prepareClause(criteria, params, columnMapper, dialect);
    }

    /**
     * A WHERE clause ({@code " WHERE ..."} or {@code ""}).
     *
     * @param existingParams values already bound (e.g. a SET clause's); numbering continues after
     *                       them and new values are appended to this list. {@code null} starts fresh.
     */
    public WhereClause buildWhereClause(List<Criteria> where, List<Criteria> textSearch,
                                        Map<String, String> columnMapper, List<Object> existingParams) {
        List<Object> params = existingParams != null ? existingParams : new ArrayList<>();
        String clause = Clauses.prepareWhereClause(where, textSearch, params, columnMapper, dialect);
        return new WhereClause(clause, params);
    }

    /** A WHERE clause from AND-ed conditions. */
    public WhereClause buildWhereClause(List<Criteria> where) {
        return buildWhereClause(where, List.of(), Map.of(), null);
    }

    /** Column list, placeholders and values for an INSERT you write yourself. */
    public InsertValues buildInsertValues(Map<String, ?> data, Map<String, String> columnMapper) {
        List<String> columns = new ArrayList<>();
        List<String> placeholders = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        for (Map.Entry<String, ?> entry : data.entrySet()) {
            columns.add(Identifiers.key(columnMapper, entry.getKey(), dialect));
            params.add(entry.getValue());
            placeholders.add(dialect.placeholder(params.size()));
        }
        return new InsertValues(columns, placeholders, params);
    }

    /** A SET clause ({@code a = ?, b = ?}) whose native placeholders ({@code a = $1, b = $2}) start at {@code startPosition}. */
    public SetClause buildSetClause(Map<String, ?> data, Map<String, String> columnMapper, int startPosition) {
        StringJoiner set = new StringJoiner(", ");
        List<Object> params = new ArrayList<>();
        int position = startPosition;
        for (Map.Entry<String, ?> entry : data.entrySet()) {
            set.add(Identifiers.key(columnMapper, entry.getKey(), dialect) + " = " + dialect.placeholder(position));
            params.add(entry.getValue());
            position++;
        }
        return new SetClause(set.toString(), params, position);
    }

    /** The dialect's pagination clause for a 1-based page, or {@code ""}. */
    public String paginationClause(long page, long size) {
        Pagination.offset(page, size);
        return dialect.paginationClause(page, size);
    }

    public String lowerFunction(String column) {
        return dialect.lowerFunction(column);
    }

    public Object lowerValue(Object value) {
        return dialect.lowerValue(value);
    }

    /**
     * @param clause {@code " WHERE ..."} or {@code ""}
     * @param params all bound values, including any existing ones passed in
     */
    public record WhereClause(String clause, List<Object> params) {
    }

    /**
     * @param columns      quoted or mapped column names
     * @param placeholders one per column, from position 1
     * @param params       values in column order
     */
    public record InsertValues(List<String> columns, List<String> placeholders, List<Object> params) {
        public InsertValues {
            columns = List.copyOf(columns);
            placeholders = List.copyOf(placeholders);
            params = Collections.unmodifiableList(new ArrayList<>(params));
        }
    }

    /**
     * @param setClause    {@code a = ?, b = ?}
     * @param params       values in column order
     * @param nextPosition the next free placeholder position, e.g. for {@code WHERE id = $3}
     */
    public record SetClause(String setClause, List<Object> params, int nextPosition) {
        public SetClause {
            params = Collections.unmodifiableList(new ArrayList<>(params));
        }
    }
}
