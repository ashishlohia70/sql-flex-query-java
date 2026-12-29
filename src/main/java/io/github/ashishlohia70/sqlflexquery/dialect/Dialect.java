package io.github.ashishlohia70.sqlflexquery.dialect;

import java.util.List;
import java.util.Locale;

/**
 * Describes how one database spells the parts of a query that differ between databases.
 *
 * <p>A custom dialect only has to implement {@link #name()}, {@link #nativePlaceholder(int)},
 * {@link #openQuote()} and {@link #closeQuote()}; everything else has a standard-SQL default.
 * Register it with {@link Dialects#register(String, java.util.function.Supplier)}.
 *
 * <p>Implementations must be stateless and thread-safe.
 */
public interface Dialect {

    /** The registry name, e.g. {@code "postgres"}. */
    String name();

    /**
     * The bind-parameter marker the builders write for a 1-based position: JDBC's {@code ?} by
     * default, {@link #nativePlaceholder(int)} with {@link PlaceholderStyle#NATIVE}, or
     * {@code :p1} with {@link PlaceholderStyle#NAMED}.
     */
    default String placeholder(int position) {
        return switch (placeholderStyle()) {
            case JDBC -> "?";
            case NATIVE -> nativePlaceholder(position);
            case NAMED -> ":" + PlaceholderStyle.parameterName(position);
        };
    }

    /**
     * The database's own bind-parameter marker for a 1-based position: {@code $1} (PostgreSQL),
     * {@code ?} (MySQL), {@code @p1} (SQL Server), {@code :1} (Oracle).
     */
    String nativePlaceholder(int position);

    /**
     * Which markers {@link #placeholder(int)} writes. {@link PlaceholderStyle#JDBC} unless changed
     * with {@link #withPlaceholders(PlaceholderStyle)}.
     */
    default PlaceholderStyle placeholderStyle() {
        return PlaceholderStyle.JDBC;
    }

    /** Opening identifier quote, e.g. {@code "}, {@code `} or {@code [}. */
    String openQuote();

    /** Closing identifier quote, e.g. {@code "}, {@code `} or {@code ]}. */
    String closeQuote();

    /**
     * Quotes an identifier exactly as given. A closing-quote character inside the name is
     * escaped by doubling it, so the result is always a single identifier.
     */
    default String quoteIdentifier(String identifier) {
        String close = closeQuote();
        return openQuote() + identifier.replace(close, close + close) + close;
    }

    /**
     * How unquoted keys are folded before they are quoted. Oracle and Snowflake store unquoted
     * identifiers in upper case, so their dialects return {@link IdentifierCase#UPPER}: the key
     * {@code status} becomes {@code "STATUS"} and matches a column created as {@code status}.
     */
    default IdentifierCase identifierCase() {
        return IdentifierCase.AS_IS;
    }

    /**
     * The pagination clause for a 1-based page, or {@code ""} when {@code page} or {@code size} is 0.
     * The numbers are written into the SQL text, so implementations must validate them with
     * {@link Pagination#offset(long, long)}.
     */
    default String paginationClause(long page, long size) {
        long offset = Pagination.offset(page, size);
        if (page == 0 || size == 0) {
            return "";
        }
        return "LIMIT " + size + " OFFSET " + offset;
    }

    /**
     * {@code true} if pagination is part of the ORDER BY clause ({@code OFFSET ... FETCH ...}).
     * The builder then puts {@link #orderByWithPagination} in the {@code ORDER_BY} slot and
     * leaves the {@code LIMIT_CLAUSE} slot empty.
     */
    default boolean mergesPaginationWithOrderBy() {
        return false;
    }

    /** Joins an ORDER BY clause (possibly empty) with the pagination clause. */
    default String orderByWithPagination(String orderClause, long page, long size) {
        String pagination = paginationClause(page, size);
        if (orderClause.isEmpty()) {
            return pagination;
        }
        return pagination.isEmpty() ? orderClause : orderClause + " " + pagination;
    }

    /** Wraps a column for a case-insensitive LIKE. */
    default String lowerFunction(String column) {
        return "LOWER(" + column + ")";
    }

    /** Transforms a LIKE value for a case-insensitive comparison. Non-strings pass through. */
    default Object lowerValue(Object value) {
        return value instanceof String s ? s.toLowerCase(Locale.ROOT) : value;
    }

    /**
     * The characters LIKE treats as wildcards, which CONTAINS / STARTS_WITH / ENDS_WITH escape with
     * {@code !} (written as {@code ESCAPE '!'}). Only list characters the escape is defined for:
     * Oracle rejects an escape before anything but a wildcard or the escape character itself.
     */
    default String likeWildcards() {
        return "%_";
    }

    /**
     * Returns an expression for the scalar at {@code path} inside the JSON {@code column}.
     * {@code column} is raw SQL. The path is written into the SQL text, so implementations
     * must format it with a {@link JsonPaths} formatter, which validates it.
     *
     * @throws UnsupportedOperationException if the dialect has no JSON support
     */
    default String jsonExtract(String column, List<Object> path, JsonType type) {
        throw new UnsupportedOperationException(
                "Dialect \"" + name() + "\" does not support JSON path extraction. Implement jsonExtract().");
    }

    /** How INSERT, UPDATE and DELETE return columns, if at all. */
    default ReturningStyle returningStyle() {
        return ReturningStyle.NONE;
    }

    /** {@code true} if {@code INSERT ... VALUES (...), (...)} is supported. */
    default boolean supportsMultiRowValues() {
        return true;
    }

    /**
     * Returns this dialect with a different placeholder style, e.g. {@link PlaceholderStyle#NATIVE}
     * for clients that take the database's own markers (R2DBC, Vert.x), or
     * {@link PlaceholderStyle#NAMED} for JPA / Hibernate and Spring's named-parameter templates.
     */
    default Dialect withPlaceholders(PlaceholderStyle style) {
        return CustomizedDialect.of(this, style, null);
    }

    /** Returns this dialect with a different identifier case folding. */
    default Dialect withIdentifierCase(IdentifierCase identifierCase) {
        return CustomizedDialect.of(this, null, identifierCase);
    }
}
