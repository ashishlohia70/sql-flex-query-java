package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.Dialect;

import java.util.Map;
import java.util.Objects;

/**
 * A query set up once and shared: immutable and thread-safe, so it can live in a
 * {@code static final} field or a singleton bean. Each request calls {@link #newQuery()} for its
 * own {@link QueryBuilder}.
 *
 * <pre>
 * static final QueryDefinition USERS = new QueryBuilder("postgres")
 *     .baseQuery(TEMPLATE)
 *     .columnMapper(Map.of("createdAt", "u.created_at", "deletedAt", "u.deleted_at"))
 *     .select("id", "name", "createdAt")
 *     .where(Criteria.isNull("deletedAt"))    // applies to every request
 *     .orderBy(Sort.desc("createdAt"))        // default sort
 *     .toDefinition();
 *
 * QueryBuilder q = USERS.newQuery();
 * if (status != null) q.where(Criteria.eq("status", status));
 * QueryResult r = q.paginate(page, 20).build();
 * </pre>
 *
 * <p>On a builder from {@link #newQuery()}:
 * <ul>
 *   <li>the SQL template and column mapper are fixed: {@code baseQuery}, {@code columnMapper} and
 *       {@code mapColumn} throw {@link IllegalStateException};</li>
 *   <li>{@code where}, {@code textSearch} and {@code having} add to the definition's conditions,
 *       which always apply;</li>
 *   <li>the definition's sort is a default: the first {@code orderBy} terms replace it, and later
 *       ones add to them;</li>
 *   <li>{@code select}, {@code distinct}, {@code paginate} / {@code cursorPaginate},
 *       {@code modifyCountQuery} and {@code placeholders} replace the definition's setting;</li>
 *   <li>{@code reset()} goes back to the definition's state.</li>
 * </ul>
 *
 * <p>A request's builder can itself be frozen with {@link QueryBuilder#toDefinition()}, for a
 * variant that keeps the SQL and mapper, such as one with an extra fixed filter.
 *
 * <p>Criteria values and the {@code modifyCountQuery} function are shared by reference: don't
 * change a mutable value (such as a {@code java.util.Date}) after defining, and keep the function
 * stateless.
 */
public final class QueryDefinition {

    // A private builder that is never changed after construction and never handed out: each
    // request gets a copy. Final, so the definition is safely published to other threads.
    private final QueryBuilder snapshot;

    /** Use {@link QueryBuilder#toDefinition()}. Takes ownership of {@code snapshot}. */
    QueryDefinition(QueryBuilder snapshot) {
        this.snapshot = snapshot;
    }

    /** A new builder for one request, starting from this definition. */
    public QueryBuilder newQuery() {
        return snapshot.newQueryFor(this);
    }

    /**
     * A new builder filled from a client's {@link QueryRequest}, after checking it:
     * <ul>
     *   <li>every key must be in the column mapper and not {@linkplain QueryBuilder#hidden hidden};</li>
     *   <li>values are converted to the key's {@linkplain QueryBuilder#valueTypes value type};</li>
     *   <li>{@code LIKE} patterns aren't accepted: clients use {@code CONTAINS}, {@code STARTS_WITH}
     *       and {@code ENDS_WITH}, which escape wildcards;</li>
     *   <li>sizes and counts must be within the {@linkplain QueryBuilder#requestLimits limits}.</li>
     * </ul>
     * The request's conditions are added to the definition's, its select list and sort replace
     * the definition's, and the query is always paginated. With no select list in the request or
     * the definition, it selects every allowed key, never {@code *}.
     *
     * <p>The result is an ordinary builder: your code can add more before {@code build()}.
     *
     * @throws QueryRequestException listing every problem, if the request isn't acceptable
     * @throws IllegalStateException if the column mapper has no keys a request could use
     */
    public QueryBuilder newQuery(QueryRequest request) {
        Objects.requireNonNull(request, "request");
        return RequestBinder.bind(newQuery(), request);
    }

    /**
     * A new builder filled from query parameters, with the checks of {@link #newQuery(QueryRequest)}.
     * The syntax is in {@link QueryRequest#fromParameters}: {@code ?select=id,name&filter[age][gte]=30&sort=-createdAt}.
     * Pass the map your framework gives ({@code String}, {@code String[]} or a collection of
     * strings per name), or {@link QueryRequest#decodeQueryString} of the raw query. Problems name
     * the parameter, e.g. {@code filter[age][gte]: expected a whole number, got "x"}.
     *
     * @throws QueryRequestException listing every problem, if the parameters aren't acceptable
     * @throws IllegalArgumentException if a value isn't a string, string array or collection of strings
     * @throws IllegalStateException if the column mapper has no keys a request could use
     */
    public QueryBuilder newQuery(Map<String, ?> parameters) {
        Objects.requireNonNull(parameters, "parameters");
        QueryStrings.Parsed parsed = QueryStrings.parse(parameters);
        return RequestBinder.bind(newQuery(), parsed.request(), parsed.paths(), parsed.problems());
    }

    /**
     * What a {@link QueryRequest} may ask of this definition: the keys it can name, each key's
     * value type, operations and sorting, the default select list and sort, pagination and limits.
     * Serve it to a front end to build filter and sort controls, or use it to document an endpoint.
     * It names only what requests can use: hidden keys, SQL expressions and the definition's own
     * conditions never appear.
     *
     * <pre>
     * &#64;GetMapping("/api/users/query")
     * QueryDescription usersQuery() {
     *     return USERS.describe();
     * }
     * </pre>
     *
     * @throws IllegalStateException if the column mapper has no keys a request could use
     * @since 1.1.0
     */
    public QueryDescription describe() {
        return QueryDescription.of(snapshot);
    }

    /** The dialect this definition writes. */
    public Dialect dialect() {
        return snapshot.dialect();
    }
}
