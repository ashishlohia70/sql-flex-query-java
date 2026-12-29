package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.Dialect;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Low-level clause builders, for composing custom SQL. {@link QueryBuilder} and
 * {@link DialectHelpers} are built on these.
 *
 * <p>Every method that binds values appends them to {@code params} and numbers each placeholder
 * from {@code params.size()}, so clauses built in sequence on one list get consecutive positions.
 */
public final class Clauses {

    private Clauses() {
    }

    /**
     * Builds one condition, e.g. {@code u.status = ?}, and appends its values to {@code params}.
     *
     * @throws IllegalArgumentException if IN has no collection/array, BETWEEN doesn't have exactly two
     *                                  values, or a comparison has a null value (which would match no
     *                                  rows: use {@link Criteria#isNull} to match nulls)
     */
    public static String prepareClause(Criteria criteria, List<Object> params,
                                       Map<String, String> columnMapper, Dialect dialect) {
        String key = Identifiers.key(columnMapper, criteria.key(), dialect);
        Object value = criteria.value();
        Operation op = criteria.operation();
        boolean compares = switch (op) {
            case EQ, NEQ, GT, LT, GTE, LTE, LIKE, NOT_LIKE -> true;
            default -> false; // the others check their own values
        };
        if (value == null && compares) {
            // col = NULL is never true, so a null that slipped in would silently empty the result
            // (or, in an UPDATE / DELETE, quietly change nothing).
            throw new IllegalArgumentException(op + " on \"" + criteria.key() + "\" has a null value, which matches"
                    + " no rows. Use Criteria.isNull(\"" + criteria.key() + "\") or isNotNull(...) to match nulls.");
        }
        return switch (op) {
            case EQ -> bind(key + " = ", value, params, dialect);
            case NEQ -> bind(key + " <> ", value, params, dialect);
            case GT -> bind(key + " > ", value, params, dialect);
            case LT -> bind(key + " < ", value, params, dialect);
            case GTE -> bind(key + " >= ", value, params, dialect);
            case LTE -> bind(key + " <= ", value, params, dialect);
            case LIKE -> like(key, " LIKE ", criteria, params, dialect);
            case NOT_LIKE -> like(key, " NOT LIKE ", criteria, params, dialect);
            case CONTAINS -> textMatch(key, "%", "%", criteria, params, dialect);
            case STARTS_WITH -> textMatch(key, "", "%", criteria, params, dialect);
            case ENDS_WITH -> textMatch(key, "%", "", criteria, params, dialect);
            case NULL -> key + " IS NULL";
            case NOT_NULL -> key + " IS NOT NULL";
            case IN -> in(key, value, params, dialect);
            case BETWEEN -> {
                List<Object> range = toList(value);
                if (range == null || range.size() != 2) {
                    throw new IllegalArgumentException("BETWEEN operation requires an array of two values.");
                }
                if (range.contains(null)) {
                    throw new IllegalArgumentException("BETWEEN on \"" + criteria.key() + "\" has a null bound, which"
                            + " matches no rows. Use gte() or lt() for an open-ended range.");
                }
                params.add(range.get(0));
                String from = dialect.placeholder(params.size());
                params.add(range.get(1));
                String to = dialect.placeholder(params.size());
                yield "(" + key + " >= " + from + " AND " + key + " < " + to + ")";
            }
        };
    }

    /**
     * Builds {@code " WHERE (search1 OR search2) AND where1 AND where2"}, or {@code ""} when both lists are empty.
     * Text-search criteria are OR-ed in one group; the others are AND-ed. HAVING flags are ignored here.
     */
    public static String prepareWhereClause(List<Criteria> whereParams, List<Criteria> textSearchParams,
                                            List<Object> params, Map<String, String> columnMapper, Dialect dialect) {
        List<String> clauses = new ArrayList<>();
        if (textSearchParams != null && !textSearchParams.isEmpty()) {
            StringJoiner orGroup = new StringJoiner(" OR ", "(", ")");
            for (Criteria c : textSearchParams) {
                orGroup.add(prepareClause(c, params, columnMapper, dialect));
            }
            clauses.add(orGroup.toString());
        }
        if (whereParams != null) {
            for (Criteria c : whereParams) {
                clauses.add(prepareClause(c, params, columnMapper, dialect));
            }
        }
        return clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses);
    }

    /** Builds {@code " HAVING c1 AND c2"}, or {@code ""} when the list is empty. */
    public static String prepareHavingClause(List<Criteria> havingParams, List<Object> params,
                                             Map<String, String> columnMapper, Dialect dialect) {
        List<String> clauses = new ArrayList<>();
        if (havingParams != null) {
            for (Criteria c : havingParams) {
                clauses.add(prepareClause(c, params, columnMapper, dialect));
            }
        }
        return clauses.isEmpty() ? "" : " HAVING " + String.join(" AND ", clauses);
    }

    /**
     * Builds the select list: {@code *} when no columns are given; otherwise mapped keys become
     * {@code expr AS "key"} and other keys are quoted. {@code distinct} prefixes {@code DISTINCT}.
     */
    public static String prepareSelect(Map<String, String> columnMapper, List<String> selectColumns,
                                       boolean distinct, Dialect dialect) {
        String columns;
        if (selectColumns == null || selectColumns.isEmpty()) {
            columns = "*";
        } else {
            StringJoiner list = new StringJoiner(", ");
            for (String col : selectColumns) {
                String mapped = columnMapper == null ? null : columnMapper.get(col);
                list.add(mapped != null && !mapped.isBlank()
                        ? mapped + " AS " + dialect.quoteIdentifier(col)
                        : Identifiers.quote(col, dialect));
            }
            columns = list.toString();
        }
        return distinct ? "DISTINCT " + columns : columns;
    }

    /** Builds {@code "ORDER BY k1 ASC, k2 DESC"}, or {@code ""} when there is no sort. */
    public static String prepareOrderClause(List<Sort> sortBy, Map<String, String> columnMapper, Dialect dialect) {
        if (sortBy == null || sortBy.isEmpty()) {
            return "";
        }
        StringJoiner order = new StringJoiner(", ", "ORDER BY ", "");
        for (Sort s : sortBy) {
            order.add(Identifiers.key(columnMapper, s.key(), dialect) + " " + s.direction().name());
        }
        return order.toString();
    }

    /**
     * Builds the keyset condition that selects rows strictly after ({@code FORWARD}) or before
     * ({@code BACKWARD}) a cursor position, in {@code sortBy} order. It uses the expanded form,
     * which works on every dialect and with mixed directions:
     * <pre>
     * [createdAt DESC, id ASC], FORWARD →
     * ("createdAt" &lt; ? OR ("createdAt" = ? AND "id" &gt; ?))
     * </pre>
     * Values repeat once per branch so {@code ?} dialects work. {@code cursorValues} must hold a
     * value for every sort key.
     */
    public static String prepareCursorClause(List<Sort> sortBy, Map<String, ?> cursorValues,
                                             CursorDirection direction, List<Object> params,
                                             Map<String, String> columnMapper, Dialect dialect) {
        StringJoiner branches = new StringJoiner(" OR ", "(", ")");
        for (int i = 0; i < sortBy.size(); i++) {
            List<String> parts = new ArrayList<>();
            for (int j = 0; j < i; j++) {
                String key = sortBy.get(j).key();
                parts.add(prepareClause(Criteria.eq(key, cursorValues.get(key)), params, columnMapper, dialect));
            }
            Sort sort = sortBy.get(i);
            boolean ascending = sort.direction() == SortDirection.ASC;
            boolean greaterThan = ascending == (direction == CursorDirection.FORWARD);
            Object value = cursorValues.get(sort.key());
            parts.add(prepareClause(greaterThan ? Criteria.gt(sort.key(), value) : Criteria.lt(sort.key(), value),
                    params, columnMapper, dialect));
            branches.add(parts.size() > 1 ? "(" + String.join(" AND ", parts) + ")" : parts.get(0));
        }
        return branches.toString();
    }

    private static String bind(String prefix, Object value, List<Object> params, Dialect dialect) {
        params.add(value);
        return prefix + dialect.placeholder(params.size());
    }

    private static String like(String key, String operator, Criteria criteria, List<Object> params, Dialect dialect) {
        Object value = criteria.ignoreCase() ? dialect.lowerValue(criteria.value()) : criteria.value();
        String column = criteria.ignoreCase() ? dialect.lowerFunction(key) : key;
        return bind(column + operator, value, params, dialect);
    }

    /** The LIKE escape character. Plain in every dialect's string literals (unlike {@code \} on MySQL). */
    static final char LIKE_ESCAPE = '!';

    /** CONTAINS / STARTS_WITH / ENDS_WITH: a literal text, its wildcards escaped, wrapped in {@code %}. */
    private static String textMatch(String key, String before, String after, Criteria criteria,
                                    List<Object> params, Dialect dialect) {
        if (!(criteria.value() instanceof CharSequence text)) {
            throw new IllegalArgumentException(criteria.operation() + " operation requires a text value.");
        }
        Object value = text.toString();
        String column = key;
        if (criteria.ignoreCase()) {
            value = dialect.lowerValue(value);
            column = dialect.lowerFunction(key);
        }
        String pattern = before + escapeLike((String) value, dialect.likeWildcards()) + after;
        return bind(column + " LIKE ", pattern, params, dialect) + " ESCAPE '" + LIKE_ESCAPE + "'";
    }

    /** Prefixes the escape character and every wildcard with {@link #LIKE_ESCAPE}. */
    static String escapeLike(String text, String wildcards) {
        StringBuilder sb = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == LIKE_ESCAPE || wildcards.indexOf(c) >= 0) {
                sb.append(LIKE_ESCAPE);
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static String in(String key, Object value, List<Object> params, Dialect dialect) {
        List<Object> values = toList(value);
        if (values == null) {
            throw new IllegalArgumentException("IN operation requires an array of values.");
        }
        if (values.isEmpty()) {
            // `IN ()` is a syntax error on most databases. An empty list matches nothing; `1 = 0`
            // says so portably (SQL Server and Oracle have no boolean literals) and binds nothing.
            return "1 = 0";
        }
        StringJoiner placeholders = new StringJoiner(", ", key + " IN (", ")");
        for (Object v : values) {
            params.add(v);
            placeholders.add(dialect.placeholder(params.size()));
        }
        return placeholders.toString();
    }

    /** A collection or any array (including primitive arrays) as a list; {@code null} for anything else. */
    static List<Object> toList(Object value) {
        if (value instanceof Collection<?> collection) {
            return Collections.unmodifiableList(new ArrayList<>(collection));
        }
        if (value != null && value.getClass().isArray()) {
            int length = Array.getLength(value);
            List<Object> list = new ArrayList<>(length);
            for (int i = 0; i < length; i++) {
                list.add(Array.get(value, i));
            }
            return Collections.unmodifiableList(list);
        }
        return null;
    }
}
