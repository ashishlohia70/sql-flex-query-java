package io.github.ashishlohia70.sqlflexquery;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * A query described by a client: what to select, filter and sort, and which page. Pass it to
 * {@link QueryDefinition#newQuery(QueryRequest)}, which checks every key against the definition's
 * column mapper and fills a {@link QueryBuilder}.
 *
 * <p>It is a plain record with no annotations, so JSON libraries such as Jackson (2.12+) and Gson
 * (2.10+) read it as is. Operations and directions are enum names:
 * <pre>{@code
 * {
 *   "select": ["id", "name", "createdAt"],
 *   "textSearch": [{"key": "name", "operation": "CONTAINS", "value": "ann", "ignoreCase": true}],
 *   "where": [{"key": "status", "operation": "IN", "value": ["ACTIVE", "PENDING"]}],
 *   "having": [],
 *   "orderBy": [{"key": "createdAt", "direction": "DESC"}],
 *   "page": 2, "size": 20
 * }
 * }</pre>
 * For cursor pagination send {@code "after"} or {@code "before"} (a cursor from the previous page)
 * instead of {@code "page"}. Missing lists are empty and missing numbers are {@code null}. An
 * unknown operation or direction name fails in the JSON library, before this class sees it.
 *
 * <p>From a URL, use {@link #fromParameters} or, better, {@link QueryDefinition#newQuery(Map)}.
 *
 * @param select     keys to select; empty for the definition's select list
 * @param textSearch conditions OR-ed together in one group
 * @param where      conditions AND-ed together, after the definition's own
 * @param having     conditions AND-ed together in HAVING
 * @param orderBy    sort terms; empty for the definition's sort
 * @param page       1-based page number (offset pagination)
 * @param size       rows per page
 * @param after      cursor for the page after it
 * @param before     cursor for the page before it
 */
public record QueryRequest(List<String> select, List<Condition> textSearch, List<Condition> where,
                           List<Condition> having, List<SortTerm> orderBy, Integer page, Integer size,
                           String after, String before) {

    public QueryRequest {
        select = copy(select);
        textSearch = copy(textSearch);
        where = copy(where);
        having = copy(having);
        orderBy = copy(orderBy);
    }

    /**
     * One condition. In JSON the operation is the enum name: {@code "EQ"}, {@code "IN"},
     * {@code "STARTS_WITH"}, ...
     *
     * @param key        a key of the definition's column mapper
     * @param operation  any {@link Operation} except {@code LIKE} and {@code NOT_LIKE}, which take
     *                   raw patterns: clients use {@code CONTAINS}, {@code STARTS_WITH} and {@code ENDS_WITH}
     * @param value      a scalar; a list for {@code IN}; two values for {@code BETWEEN}; none for
     *                   {@code NULL} and {@code NOT_NULL}
     * @param ignoreCase for the text matches: compare case-insensitively
     */
    public record Condition(String key, Operation operation, Object value, Boolean ignoreCase) {

        /** A case-sensitive condition. */
        public static Condition of(String key, Operation operation, Object value) {
            return new Condition(key, operation, value, null);
        }

        /** A case-insensitive text match: {@code CONTAINS}, {@code STARTS_WITH} or {@code ENDS_WITH}. */
        public static Condition ignoringCase(String key, Operation operation, String text) {
            return new Condition(key, operation, text, true);
        }
    }

    /**
     * One sort term. In JSON the direction is {@code "ASC"} or {@code "DESC"}.
     *
     * @param key       a key of the definition's column mapper
     * @param direction the direction; {@code null} means ascending
     */
    public record SortTerm(String key, SortDirection direction) {

        public static SortTerm asc(String key) {
            return new SortTerm(key, SortDirection.ASC);
        }

        public static SortTerm desc(String key) {
            return new SortTerm(key, SortDirection.DESC);
        }
    }

    /**
     * Reads a request from query parameters, as a web framework hands them over: values may be
     * {@code String}, {@code String[]} (servlet {@code getParameterMap()}) or a collection of
     * strings (Spring's {@code MultiValueMap}, JAX-RS's {@code MultivaluedMap}). The syntax:
     * <pre>
     * select=id,name,createdAt
     * search[name]=ann                  text search: CONTAINS, ignoring case; several are OR-ed
     * filter[status]=ACTIVE             EQ
     * filter[age][gte]=30               any operation: eq, neq, gt, gte, lt, lte, contains, ...
     * filter[role][in]=ADMIN,EDITOR     lists are comma-separated, or the parameter repeated
     * filter[createdAt][between]=2024-01-01,2025-01-01
     * filter[deletedAt][isNull]
     * filter[name][containsIgnoreCase]=ann
     * having[orders][gt]=5
     * sort=-createdAt,name              "-" for descending
     * page=2&amp;size=20                    or after=CURSOR / before=CURSOR
     * </pre>
     * Other parameters are ignored, so an endpoint can have its own. Prefer
     * {@link QueryDefinition#newQuery(Map)}: it does this and the definition's checks in one step,
     * and every problem it reports names the parameter.
     *
     * @throws QueryRequestException if a parameter is malformed, e.g. an unknown operation name
     * @throws IllegalArgumentException if a value isn't a string, string array or collection of strings
     */
    public static QueryRequest fromParameters(Map<String, ?> parameters) {
        QueryStrings.Parsed parsed = QueryStrings.parse(parameters);
        if (!parsed.problems().isEmpty()) {
            throw new QueryRequestException(parsed.problems());
        }
        return parsed.request();
    }

    /**
     * Splits and URL-decodes a raw query string, such as {@code URI.getRawQuery()}, into the
     * parameter map {@link #fromParameters} and {@link QueryDefinition#newQuery(Map)} take. A
     * leading {@code ?} is skipped, {@code +} is a space, and parameters keep their order.
     *
     * @throws QueryRequestException if the percent-encoding is malformed
     */
    public static Map<String, List<String>> decodeQueryString(String rawQuery) {
        return QueryStrings.decode(rawQuery);
    }

    // Unmodifiable, tolerating null elements so the binder can report them with their position.
    private static <T> List<T> copy(List<T> list) {
        return list == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(list));
    }
}
