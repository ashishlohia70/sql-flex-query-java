package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.PlaceholderStyle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The output of {@link QueryBuilder#build()}.
 *
 * @param searchQuery the filled template: filters, sort and pagination
 * @param countQuery  the same template counting the matching rows (no ORDER BY or pagination)
 * @param params      bind values for {@code searchQuery}, in placeholder order
 * @param countParams bind values for {@code countQuery}. Equal to {@code params} unless a cursor is
 *                    applied: the count reports the total, so it leaves the cursor condition out.
 * @param cursorMeta  present only with cursor pagination; pass the result to {@link CursorPage#build}
 * @param page        the 1-based page of offset pagination, after any request defaults; 0 when the
 *                    query isn't offset-paginated
 * @param size        rows per page, for offset or cursor pagination; 0 when the query isn't paginated
 */
public record QueryResult(String searchQuery, String countQuery, List<Object> params,
                          List<Object> countParams, CursorMeta cursorMeta, long page, long size) {

    public QueryResult {
        // Copies that allow null values (a bound NULL is legal), unlike List.copyOf.
        params = Collections.unmodifiableList(new ArrayList<>(params));
        countParams = Collections.unmodifiableList(new ArrayList<>(countParams));
    }

    /**
     * {@link #params()} by name, for SQL built with {@link PlaceholderStyle#NAMED}: {@code p1}
     * holds the first value, {@code p2} the second, and so on.
     *
     * <pre>{@code
     * Query query = entityManager.createNativeQuery(q.searchQuery(), User.class);
     * q.namedParams().forEach(query::setParameter);
     * }</pre>
     */
    public Map<String, Object> namedParams() {
        return named(params);
    }

    /** {@link #countParams()} by name, for SQL built with {@link PlaceholderStyle#NAMED}. */
    public Map<String, Object> namedCountParams() {
        return named(countParams);
    }

    static Map<String, Object> named(List<Object> values) {
        // LinkedHashMap keeps placeholder order and allows null values.
        Map<String, Object> named = new LinkedHashMap<>();
        for (int i = 0; i < values.size(); i++) {
            named.put(PlaceholderStyle.parameterName(i + 1), values.get(i));
        }
        return Collections.unmodifiableMap(named);
    }
}
