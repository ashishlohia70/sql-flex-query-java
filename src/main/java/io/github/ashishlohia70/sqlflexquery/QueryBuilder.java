package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.Dialect;
import io.github.ashishlohia70.sqlflexquery.dialect.Dialects;
import io.github.ashishlohia70.sqlflexquery.dialect.Pagination;
import io.github.ashishlohia70.sqlflexquery.dialect.PlaceholderStyle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Fills a hand-written SQL template with dynamic clauses for one dialect.
 *
 * <p>The template marks where each clause goes with a comment:
 * <pre>
 * SELECT /*SELECT_COLUMNS*&#47;
 * FROM users u
 * /*WHERE_CLAUSE*&#47;
 * GROUP BY ...         -- optional, with /*HAVING_CLAUSE*&#47;
 * /*ORDER_BY*&#47;
 * /*LIMIT_CLAUSE*&#47;
 * </pre>
 * Only the first occurrence of each marker is replaced. If a clause has content but its marker is
 * missing, {@link #build()} throws instead of silently dropping a filter.
 *
 * <p>A template without {@code SELECT_COLUMNS} keeps its own select list, such as
 * {@code SELECT u.*} for a JPA entity. Its count query then counts the rows of the query in a
 * derived table, so the template's column names must be unique (MySQL and SQL Server reject
 * duplicates there): select {@code u.*} rather than {@code *} over a join.
 *
 * <pre>
 * QueryResult q = new QueryBuilder("postgres")
 *     .baseQuery(TEMPLATE)
 *     .columnMapper(Map.of("createdAt", "u.created_at"))
 *     .select("id", "name", "createdAt")
 *     .where(Criteria.eq("status", "ACTIVE"))
 *     .orderBy(Sort.desc("createdAt"))
 *     .paginate(2, 20)
 *     .build();
 * </pre>
 *
 * <p>Instances are mutable and not thread-safe: use one per request. {@link #build()} doesn't
 * change them, so it can be called repeatedly. To share a query's setup across requests and
 * threads, freeze it with {@link #toDefinition()} and call {@link QueryDefinition#newQuery()} for
 * each request.
 */
public final class QueryBuilder {

    static final String SELECT_COLUMNS = "/*SELECT_COLUMNS*/";
    static final String WHERE_CLAUSE = "/*WHERE_CLAUSE*/";
    static final String HAVING_CLAUSE = "/*HAVING_CLAUSE*/";
    static final String ORDER_BY = "/*ORDER_BY*/";
    static final String LIMIT_CLAUSE = "/*LIMIT_CLAUSE*/";

    private Dialect dialect;
    private String baseQuery;
    private final List<Criteria> where = new ArrayList<>();
    private final List<Criteria> textSearch = new ArrayList<>();
    private final List<Sort> sortBy = new ArrayList<>();
    private long page;
    private long size;
    private final Map<String, String> columnMapper = new LinkedHashMap<>();
    private final List<String> selectColumns = new ArrayList<>();
    private boolean distinct;
    private UnaryOperator<String> modifyCountQuery;
    private Cursor cursor;
    private String tieBreaker;

    // Used by QueryDefinition.newQuery(QueryRequest); valueTypes also converts cursor values.
    private final Set<String> hiddenKeys = new LinkedHashSet<>();
    private final Map<String, ValueType> valueTypes = new LinkedHashMap<>();
    private RequestLimits requestLimits = RequestLimits.DEFAULT;
    private final Set<String> sortableKeys = new LinkedHashSet<>();
    private final Map<String, Set<Operation>> filterOperations = new LinkedHashMap<>();
    private final Set<String> nullableKeys = new LinkedHashSet<>();
    private boolean requireValueTypes;

    // Set on builders from QueryDefinition.newQuery(): the SQL and column mapper are then fixed.
    private QueryDefinition definition;
    // True while sortBy still holds the definition's default sort, which the first orderBy replaces.
    private boolean sortIsDefault;

    /** A builder for a dialect name, e.g. {@code "postgres"} (see {@link Dialects}). */
    public QueryBuilder(String dialect) {
        this(Dialects.of(dialect));
    }

    /** A builder for a dialect instance, e.g. {@code Dialects.of("mssql", PlaceholderStyle.NATIVE)}. */
    public QueryBuilder(Dialect dialect) {
        this.dialect = Objects.requireNonNull(dialect, "dialect");
    }

    /**
     * The SQL template with marker comments.
     *
     * @throws IllegalStateException on a builder from a {@link QueryDefinition}, whose SQL is fixed
     */
    public QueryBuilder baseQuery(String template) {
        requireNoDefinition("baseQuery()");
        this.baseQuery = template;
        return this;
    }

    /**
     * Maps keys to SQL expressions, e.g. {@code createdAt -> u.created_at}, added to any existing
     * mappings. Values are raw SQL inserted verbatim: define them in code, never from client input.
     *
     * @throws IllegalStateException on a builder from a {@link QueryDefinition}, whose mapper is fixed
     */
    public QueryBuilder columnMapper(Map<String, String> mapper) {
        requireNoDefinition("columnMapper()");
        this.columnMapper.putAll(mapper);
        return this;
    }

    /**
     * Maps one key to a SQL expression (see {@link #columnMapper(Map)}).
     *
     * @throws IllegalStateException on a builder from a {@link QueryDefinition}, whose mapper is fixed
     */
    public QueryBuilder mapColumn(String key, String sqlExpression) {
        requireNoDefinition("mapColumn()");
        this.columnMapper.put(key, sqlExpression);
        return this;
    }

    /**
     * Keeps mapped keys out of {@link QueryRequest}s: a request naming one is rejected as if the
     * key didn't exist. Use it for keys the server needs in the mapper but clients mustn't select,
     * filter or sort on, such as {@code tenantId}. Your own code can still use them.
     *
     * @throws IllegalStateException on a builder from a {@link QueryDefinition}
     */
    public QueryBuilder hidden(String... keys) {
        requireNoDefinition("hidden()");
        hiddenKeys.addAll(Arrays.asList(keys));
        return this;
    }

    /**
     * Declares the types that {@link QueryRequest} values and cursor values for these keys are
     * converted to before binding, e.g.
     * {@code Map.of("createdAt", ValueType.TIMESTAMP, "id", ValueType.LONG)}. Keys without a type
     * bind the request value as it is (a string, number or boolean), so a value the column can't
     * take fails in the database: type every key that isn't text, or call
     * {@link #requireValueTypes()}.
     *
     * @throws IllegalStateException on a builder from a {@link QueryDefinition}
     */
    public QueryBuilder valueTypes(Map<String, ValueType> types) {
        requireNoDefinition("valueTypes()");
        valueTypes.putAll(types);
        return this;
    }

    /** Declares the request value type of one key (see {@link #valueTypes(Map)}). */
    public QueryBuilder valueType(String key, ValueType type) {
        return valueTypes(Map.of(key, type));
    }

    /**
     * Makes {@link #toDefinition()} fail if a key that a {@link QueryRequest} may use (a mapped key
     * that isn't {@link #hidden}) has no {@link #valueTypes value type}. Every client value is then
     * converted, and a malformed one is a {@link QueryRequestException} rather than a database error.
     *
     * @throws IllegalStateException on a builder from a {@link QueryDefinition}
     */
    public QueryBuilder requireValueTypes() {
        requireNoDefinition("requireValueTypes()");
        this.requireValueTypes = true;
        return this;
    }

    /**
     * The keys a {@link QueryRequest} may sort on. Without this call, a request may sort on every
     * key it may use. Sorting on an unindexed column of a large table is expensive, so name the
     * keys a screen really sorts on.
     *
     * @throws IllegalStateException on a builder from a {@link QueryDefinition}
     */
    public QueryBuilder sortable(String... keys) {
        requireNoDefinition("sortable()");
        sortableKeys.addAll(Arrays.asList(keys));
        return this;
    }

    /**
     * The operations a {@link QueryRequest} may use on one key, in textSearch, where and having,
     * e.g. {@code filterable("status", Operation.EQ, Operation.IN)}. Keys not named here accept
     * every operation. {@code CONTAINS} and the other text matches can't use an ordinary index, so
     * leave them out for large unindexed columns.
     *
     * @throws IllegalArgumentException if no operation is given, or one is {@code LIKE} / {@code NOT_LIKE}
     *                                  (requests never accept those)
     * @throws IllegalStateException    on a builder from a {@link QueryDefinition}
     */
    public QueryBuilder filterable(String key, Operation... operations) {
        requireNoDefinition("filterable()");
        Objects.requireNonNull(key, "key");
        if (operations.length == 0) {
            throw new IllegalArgumentException("filterable(\"" + key + "\") needs at least one operation.");
        }
        Set<Operation> ops = new LinkedHashSet<>(Arrays.asList(operations));
        if (ops.contains(Operation.LIKE) || ops.contains(Operation.NOT_LIKE)) {
            throw new IllegalArgumentException("Requests never accept LIKE patterns: name CONTAINS, STARTS_WITH"
                    + " or ENDS_WITH instead.");
        }
        filterOperations.put(key, Collections.unmodifiableSet(ops));
        return this;
    }

    /**
     * Keys whose values can be NULL. A cursor can't point past a NULL, so a {@link QueryRequest}
     * for cursor pages can't sort on these keys, and a definition with cursor pagination can't have
     * them in its sort.
     *
     * @throws IllegalStateException on a builder from a {@link QueryDefinition}
     */
    public QueryBuilder nullable(String... keys) {
        requireNoDefinition("nullable()");
        nullableKeys.addAll(Arrays.asList(keys));
        return this;
    }

    /**
     * A unique, non-null key, such as {@code id}, that fixes the order of rows whose sort values
     * are equal. Whenever the query is sorted or paginated and its sort doesn't include this key,
     * {@link #build()} appends it, in the direction of the last sort term (ascending when there is
     * no sort). Offset pages then don't repeat or skip rows, and cursor pages don't skip them.
     *
     * <p>A {@link QueryRequest}'s sort replaces the definition's sort, but the tie-breaker stays, so
     * a client sorting on {@code status} gets {@code ORDER BY status, id}. A {@link QueryDefinition}
     * with cursor pagination requires one, and a request can only ask for cursor pages from a
     * definition that has one.
     *
     * @throws IllegalStateException on a builder from a {@link QueryDefinition}
     */
    public QueryBuilder tieBreaker(String key) {
        requireNoDefinition("tieBreaker()");
        this.tieBreaker = Objects.requireNonNull(key, "key");
        return this;
    }

    /**
     * Bounds on {@link QueryRequest}s: page size, list lengths, number of conditions and sort
     * terms. The default is {@link RequestLimits#DEFAULT}.
     *
     * @throws IllegalStateException on a builder from a {@link QueryDefinition}
     */
    public QueryBuilder requestLimits(RequestLimits limits) {
        requireNoDefinition("requestLimits()");
        this.requestLimits = Objects.requireNonNull(limits, "limits");
        return this;
    }

    private void requireNoDefinition(String method) {
        if (definition != null) {
            throw new IllegalStateException(method + " can't be called on a query from a QueryDefinition:"
                    + " its SQL and column mapper are fixed. Build another definition instead.");
        }
    }

    /**
     * Select list keys, replacing earlier ones (including a {@link QueryDefinition}'s). Mapped keys
     * are aliased: {@code u.created_at AS "createdAt"}.
     */
    public QueryBuilder select(String... columns) {
        return select(Arrays.asList(columns));
    }

    /** Select list keys, replacing earlier ones. */
    public QueryBuilder select(List<String> columns) {
        this.selectColumns.clear();
        this.selectColumns.addAll(columns);
        return this;
    }

    /**
     * AND-ed conditions, added to earlier ones (including a {@link QueryDefinition}'s, which always
     * apply). Criteria marked {@link Criteria#forHaving()} go to HAVING.
     */
    public QueryBuilder where(Criteria... criteria) {
        return where(Arrays.asList(criteria));
    }

    public QueryBuilder where(List<Criteria> criteria) {
        this.where.addAll(criteria);
        return this;
    }

    /** OR-ed conditions, grouped in parentheses ahead of the WHERE conditions. */
    public QueryBuilder textSearch(Criteria... criteria) {
        return textSearch(Arrays.asList(criteria));
    }

    public QueryBuilder textSearch(List<Criteria> criteria) {
        this.textSearch.addAll(criteria);
        return this;
    }

    /** AND-ed HAVING conditions (the template needs a HAVING_CLAUSE marker). */
    public QueryBuilder having(Criteria... criteria) {
        return having(Arrays.asList(criteria));
    }

    public QueryBuilder having(List<Criteria> criteria) {
        for (Criteria c : criteria) {
            this.where.add(c.having() ? c : c.forHaving());
        }
        return this;
    }

    /**
     * Appends sort terms. On a builder from a {@link QueryDefinition}, the definition's sort is a
     * default: the first terms given here replace it (an empty call keeps it).
     */
    public QueryBuilder orderBy(Sort... sorts) {
        return orderBy(Arrays.asList(sorts));
    }

    public QueryBuilder orderBy(List<Sort> sorts) {
        if (!sorts.isEmpty()) {
            if (sortIsDefault) {
                this.sortBy.clear();
                this.sortIsDefault = false;
            }
            this.sortBy.addAll(sorts);
        }
        return this;
    }

    /** Appends one sort term (see {@link #orderBy(Sort...)}). */
    public QueryBuilder orderBy(String key, SortDirection direction) {
        return orderBy(List.of(new Sort(key, direction)));
    }

    /**
     * Page/offset pagination with a 1-based page. {@code page} or {@code size} of 0 means no
     * pagination. Replaces any earlier {@link #cursorPaginate}.
     */
    public QueryBuilder paginate(long page, long size) {
        this.page = Pagination.check(page, "page");
        this.size = Pagination.check(size, "size");
        this.cursor = null;
        return this;
    }

    /** Cursor (keyset) pagination from the first page. See {@link #cursorPaginate(int, Cursor)}. */
    public QueryBuilder cursorPaginate(int size) {
        return cursorPaginate(size, Cursor.first());
    }

    /**
     * Cursor (keyset) pagination: seeks past a cursor instead of skipping rows, so every page costs
     * the same and stays stable while rows are inserted. Replaces any earlier {@link #paginate}.
     *
     * <p>Requires {@link #orderBy} or a {@link #tieBreaker}; end the sort with a unique, non-null
     * column such as {@code id} (a tie-breaker does that for you). The search query fetches
     * {@code size + 1} rows: pass them to {@link CursorPage#build} with the result.
     */
    public QueryBuilder cursorPaginate(int size, Cursor cursor) {
        this.page = 0;
        this.size = size;
        this.cursor = Objects.requireNonNull(cursor, "cursor");
        return this;
    }

    /** Adds DISTINCT to the select list (and counts distinct rows). */
    public QueryBuilder distinct() {
        return distinct(true);
    }

    public QueryBuilder distinct(boolean enabled) {
        this.distinct = enabled;
        return this;
    }

    /**
     * Rewrites the count query, e.g. for GROUP BY templates:
     * {@code q -> "SELECT COUNT(1) AS count FROM (" + q + ") t"}. With this set, the
     * {@code SELECT_COLUMNS} marker of the count query becomes {@code 1}.
     */
    public QueryBuilder modifyCountQuery(UnaryOperator<String> fn) {
        this.modifyCountQuery = fn;
        return this;
    }

    /**
     * Switches placeholder style. The default is {@code ?} (JDBC); {@link PlaceholderStyle#NATIVE}
     * writes {@code $1} / {@code @p1} / {@code :1}, for clients such as R2DBC and Vert.x;
     * {@link PlaceholderStyle#NAMED} writes {@code :p1}, for JPA / Hibernate native queries and
     * Spring's named-parameter templates (bind with {@link QueryResult#namedParams()}).
     */
    public QueryBuilder placeholders(PlaceholderStyle style) {
        this.dialect = dialect.withPlaceholders(style);
        return this;
    }

    /** The dialect this builder writes. */
    public Dialect dialect() {
        return dialect;
    }

    /**
     * Freezes this builder's current state into an immutable, thread-safe {@link QueryDefinition}.
     * Later changes to this builder don't affect it.
     *
     * @throws IllegalStateException if there is no base query; if a key named by {@link #hidden},
     *                               {@link #valueTypes}, {@link #sortable}, {@link #filterable},
     *                               {@link #nullable} or {@link #tieBreaker} isn't in the column
     *                               mapper (a typo there would silently expose or skip a key); if
     *                               the tie-breaker is hidden or nullable; if there is cursor
     *                               pagination without a tie-breaker, or with a nullable key in the
     *                               sort; or if {@link #requireValueTypes()} finds an untyped key
     */
    public QueryDefinition toDefinition() {
        if (baseQuery == null || baseQuery.isBlank()) {
            throw new IllegalStateException("baseQuery() must be called before toDefinition()");
        }
        requireMapped("hidden()", hiddenKeys);
        requireMapped("valueTypes()", valueTypes.keySet());
        requireMapped("sortable()", sortableKeys);
        requireMapped("filterable()", filterOperations.keySet());
        requireMapped("nullable()", nullableKeys);
        if (tieBreaker != null) {
            requireMapped("tieBreaker()", Set.of(tieBreaker));
            if (hiddenKeys.contains(tieBreaker) || nullableKeys.contains(tieBreaker)) {
                throw new IllegalStateException("tieBreaker(\"" + tieBreaker + "\") must be a unique, non-null key"
                        + " that requests can see: cursor pages write its value into the cursor. It is "
                        + (hiddenKeys.contains(tieBreaker) ? "hidden." : "nullable."));
            }
        }
        if (cursor != null) {
            if (tieBreaker == null) {
                throw new IllegalStateException("Cursor pagination on a QueryDefinition needs tieBreaker(...), a"
                        + " unique, non-null key such as id: a request can replace the sort, and cursor pages"
                        + " skip rows unless the sort ends with a unique key.");
            }
            List<String> nullableSort = sortBy.stream().map(Sort::key).filter(nullableKeys::contains).toList();
            if (!nullableSort.isEmpty()) {
                throw new IllegalStateException("Cursor pagination can't sort on nullable keys: " + nullableSort);
            }
        }
        if (requireValueTypes) {
            List<String> untyped = columnMapper.keySet().stream()
                    .filter(k -> !hiddenKeys.contains(k) && !valueTypes.containsKey(k)).toList();
            if (!untyped.isEmpty()) {
                throw new IllegalStateException("requireValueTypes(): these keys have no value type: " + untyped
                        + ". Declare them with valueTypes(...), using ValueType.STRING for text.");
            }
        }
        return new QueryDefinition(copy());
    }

    private void requireMapped(String method, Set<String> keys) {
        List<String> unknown = keys.stream().filter(k -> !columnMapper.containsKey(k)).toList();
        if (!unknown.isEmpty()) {
            throw new IllegalStateException(method + " names keys that aren't in the column mapper: " + unknown);
        }
    }

    // ---- Read by RequestBinder --------------------------------------------------------------

    Map<String, String> columnMapper() {
        return Collections.unmodifiableMap(columnMapper);
    }

    Set<String> hiddenKeys() {
        return Collections.unmodifiableSet(hiddenKeys);
    }

    Map<String, ValueType> valueTypes() {
        return Collections.unmodifiableMap(valueTypes);
    }

    RequestLimits requestLimits() {
        return requestLimits;
    }

    Set<String> sortableKeys() {
        return Collections.unmodifiableSet(sortableKeys);
    }

    Map<String, Set<Operation>> filterOperations() {
        return Collections.unmodifiableMap(filterOperations);
    }

    Set<String> nullableKeys() {
        return Collections.unmodifiableSet(nullableKeys);
    }

    String tieBreaker() {
        return tieBreaker;
    }

    /**
     * The sort {@link #build()} writes: {@code sortBy}, plus the tie-breaker when there is one, the
     * sort doesn't include it, and the query is sorted or paginated.
     */
    List<Sort> orderTerms() {
        return orderTerms(cursor != null || (page > 0 && size > 0));
    }

    /** As {@link #orderTerms()}, for a query that is or isn't paginated (request queries always are). */
    List<Sort> orderTerms(boolean paginated) {
        if (tieBreaker == null || (sortBy.isEmpty() && !paginated)
                || sortBy.stream().anyMatch(s -> s.key().equals(tieBreaker))) {
            return Collections.unmodifiableList(sortBy);
        }
        List<Sort> terms = new ArrayList<>(sortBy);
        SortDirection direction = sortBy.isEmpty() ? SortDirection.ASC : sortBy.get(sortBy.size() - 1).direction();
        terms.add(new Sort(tieBreaker, direction));
        return Collections.unmodifiableList(terms);
    }

    String baseQuery() {
        return baseQuery;
    }

    List<String> selectColumns() {
        return Collections.unmodifiableList(selectColumns);
    }

    List<Sort> sortBy() {
        return Collections.unmodifiableList(sortBy);
    }

    long page() {
        return page;
    }

    long size() {
        return size;
    }

    Cursor cursor() {
        return cursor;
    }

    /** An independent copy of this builder's current state, still tied to its definition if it has one. */
    public QueryBuilder copy() {
        QueryBuilder c = new QueryBuilder(dialect);
        c.load(this);
        c.definition = definition;
        c.sortIsDefault = sortIsDefault;
        return c;
    }

    /** A new builder for one request, starting from this builder's state (a definition's snapshot). */
    QueryBuilder newQueryFor(QueryDefinition owner) {
        QueryBuilder b = new QueryBuilder(dialect);
        b.load(this);
        b.definition = owner;
        b.sortIsDefault = true;
        return b;
    }

    /**
     * Replaces this builder's state with {@code from}'s, except the dialect and the definition
     * link. Every new field must be added here: copy(), reset() and QueryDefinition rely on it.
     */
    private void load(QueryBuilder from) {
        baseQuery = from.baseQuery;
        where.clear();
        where.addAll(from.where);
        textSearch.clear();
        textSearch.addAll(from.textSearch);
        sortBy.clear();
        sortBy.addAll(from.sortBy);
        page = from.page;
        size = from.size;
        columnMapper.clear();
        columnMapper.putAll(from.columnMapper);
        selectColumns.clear();
        selectColumns.addAll(from.selectColumns);
        distinct = from.distinct;
        modifyCountQuery = from.modifyCountQuery;
        cursor = from.cursor;
        tieBreaker = from.tieBreaker;
        hiddenKeys.clear();
        hiddenKeys.addAll(from.hiddenKeys);
        valueTypes.clear();
        valueTypes.putAll(from.valueTypes);
        requestLimits = from.requestLimits;
        sortableKeys.clear();
        sortableKeys.addAll(from.sortableKeys);
        filterOperations.clear();
        filterOperations.putAll(from.filterOperations);
        nullableKeys.clear();
        nullableKeys.addAll(from.nullableKeys);
        requireValueTypes = from.requireValueTypes;
    }

    /**
     * Clears everything except the dialect. A builder from a {@link QueryDefinition} goes back to
     * the definition's state instead.
     */
    public QueryBuilder reset() {
        if (definition != null) {
            load(definition.newQuery());
            sortIsDefault = true;
            return this;
        }
        baseQuery = null;
        where.clear();
        textSearch.clear();
        sortBy.clear();
        page = 0;
        size = 0;
        columnMapper.clear();
        selectColumns.clear();
        distinct = false;
        modifyCountQuery = null;
        cursor = null;
        tieBreaker = null;
        hiddenKeys.clear();
        valueTypes.clear();
        requestLimits = RequestLimits.DEFAULT;
        sortableKeys.clear();
        filterOperations.clear();
        nullableKeys.clear();
        requireValueTypes = false;
        return this;
    }

    /**
     * Builds the search and count queries.
     *
     * <p>Placeholders are numbered in textual order: text search, WHERE, cursor, HAVING.
     *
     * @throws IllegalStateException    if there is no base query, or a clause has content but no marker
     * @throws IllegalArgumentException for invalid criteria, pagination or cursors
     */
    public QueryResult build() {
        if (baseQuery == null || baseQuery.isBlank()) {
            throw new IllegalStateException("baseQuery() must be called before build()");
        }

        List<Sort> sort = orderTerms();
        Cursors.Resolved resolved = cursor == null ? null : Cursors.resolve(cursor, sort, size, valueTypes);

        List<Criteria> havingCriteria = new ArrayList<>();
        List<Criteria> whereCriteria = new ArrayList<>();
        for (Criteria c : where) {
            (c.having() ? havingCriteria : whereCriteria).add(c);
        }

        List<Object> params = new ArrayList<>();
        String filterWhere = Clauses.prepareWhereClause(whereCriteria, textSearch, params, columnMapper, dialect);
        String cursorClause = resolved != null && resolved.values() != null
                ? Clauses.prepareCursorClause(sort, resolved.values(), resolved.direction(), params, columnMapper, dialect)
                : "";
        String whereClause = cursorClause.isEmpty() ? filterWhere
                : filterWhere.isEmpty() ? " WHERE " + cursorClause
                : filterWhere + " AND " + cursorClause;
        String havingClause = Clauses.prepareHavingClause(havingCriteria, params, columnMapper, dialect);

        // The count reports the total, so it leaves out the cursor condition, which shifts the
        // placeholder positions: build its clauses again into their own params.
        String countWhere = whereClause;
        String countHaving = havingClause;
        List<Object> countParams = new ArrayList<>(params);
        if (!cursorClause.isEmpty()) {
            countParams = new ArrayList<>();
            countWhere = Clauses.prepareWhereClause(whereCriteria, textSearch, countParams, columnMapper, dialect);
            countHaving = Clauses.prepareHavingClause(havingCriteria, countParams, columnMapper, dialect);
        }

        // Backward pages read in reverse order; CursorPage.build() flips the rows back.
        List<Sort> effectiveSort = resolved != null && resolved.direction() == CursorDirection.BACKWARD
                ? Cursors.reverse(sort) : sort;
        String orderClause = Clauses.prepareOrderClause(effectiveSort, columnMapper, dialect);

        // Cursor mode always reads from the seek position: first page, size + 1 rows (the extra
        // row tells CursorPage.build() whether another page exists).
        long pageNumber = resolved != null ? 1 : page;
        long pageSize = resolved != null ? size + 1 : size;

        String orderAndPagination;
        String limitClause;
        if (dialect.mergesPaginationWithOrderBy()) {
            orderAndPagination = dialect.orderByWithPagination(orderClause, pageNumber, pageSize);
            limitClause = "";
        } else {
            orderAndPagination = orderClause;
            limitClause = dialect.paginationClause(pageNumber, pageSize);
        }

        String selectList = Clauses.prepareSelect(columnMapper, selectColumns, distinct, dialect);
        boolean selectRequested = !selectColumns.isEmpty() || distinct;

        String searchQuery = new Template(baseQuery)
                .fill(SELECT_COLUMNS, selectList, selectRequested, "select columns")
                .fill(WHERE_CLAUSE, whereClause, !whereClause.isEmpty(), "WHERE conditions")
                .fill(HAVING_CLAUSE, havingClause, !havingClause.isEmpty(), "HAVING conditions")
                .fill(ORDER_BY, orderAndPagination, !orderAndPagination.isEmpty(), "ORDER BY / pagination")
                .fill(LIMIT_CLAUSE, limitClause.isEmpty() ? "" : " " + limitClause, !limitClause.isEmpty(), "pagination")
                .toString();

        String countQuery = buildCountQuery(countWhere, countHaving);

        CursorMeta meta = resolved == null ? null
                : new CursorMeta(sort, (int) size, resolved.direction(), resolved.values() != null);
        return new QueryResult(searchQuery, countQuery, params, countParams, meta, page, size);
    }

    private String buildCountQuery(String countWhere, String countHaving) {
        String countSelect;
        String wrapAlias = null;
        if (modifyCountQuery != null) {
            countSelect = "1";
        } else if (!baseQuery.contains(SELECT_COLUMNS)) {
            // The template fixes its own select list (say SELECT u.* for an entity), which the
            // count can't replace without parsing SQL: count the rows of the query instead.
            countSelect = "";
            wrapAlias = "sfq_count";
        } else if (distinct && selectColumns.size() == 1) {
            countSelect = "COUNT(DISTINCT " + Identifiers.key(columnMapper, selectColumns.get(0), dialect) + ") AS count";
        } else if (distinct && selectColumns.size() > 1) {
            // Multi-column COUNT(DISTINCT a, b) is not portable (SQL Server, Oracle and SQLite take
            // one expression), so count the rows of the DISTINCT query instead.
            countSelect = Clauses.prepareSelect(columnMapper, selectColumns, true, dialect);
            wrapAlias = "sfq_distinct";
        } else {
            countSelect = "COUNT(1) AS count";
        }

        String query = new Template(baseQuery)
                .fill(SELECT_COLUMNS, countSelect, false, "select columns")
                .fill(WHERE_CLAUSE, countWhere, false, "WHERE conditions")
                .fill(HAVING_CLAUSE, countHaving, false, "HAVING conditions")
                .fill(ORDER_BY, "", false, "ORDER BY")
                .fill(LIMIT_CLAUSE, "", false, "pagination")
                .toString();

        if (wrapAlias != null) {
            query = "SELECT COUNT(1) AS count FROM (" + query + ") " + wrapAlias;
        }
        return modifyCountQuery != null ? modifyCountQuery.apply(query) : query;
    }

    /** Replaces the first occurrence of each marker, by index (no regex, so {@code $1} is literal). */
    private static final class Template {
        private String sql;

        Template(String sql) {
            this.sql = sql;
        }

        Template fill(String marker, String replacement, boolean required, String what) {
            int at = sql.indexOf(marker);
            if (at < 0) {
                if (required) {
                    throw new IllegalStateException("The base query has no " + marker + " marker, so the " + what
                            + " would be lost. Add the marker to the template.");
                }
                return this;
            }
            sql = sql.substring(0, at) + replacement + sql.substring(at + marker.length());
            return this;
        }

        @Override
        public String toString() {
            return sql.trim();
        }
    }
}
