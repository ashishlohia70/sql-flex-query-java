package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.QueryRequestException.Problem;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Checks a {@link QueryRequest} against a definition and fills a fresh builder from it.
 *
 * <p>This is the boundary for client-chosen keys: a request may only name keys of the column
 * mapper that aren't hidden. Unlike keys in developer code, an unmapped key is never quoted and
 * used as a column, because a client could then filter or sort on any column the template can
 * reach (say, a password hash) even without selecting it. For the same reason a request with no
 * select list selects the allowed keys, never {@code *}.
 */
final class RequestBinder {

    private static final int ECHO_LIMIT = 40;
    private static final Object INVALID = new Object();

    private final QueryBuilder q;
    private final Set<String> allowed;
    private final Map<String, ValueType> types;
    private final RequestLimits limits;
    private final RequestPaths paths;
    private final List<Problem> problems = new ArrayList<>();
    // Whether the request reads cursor pages; decided as paginate() decides it.
    private boolean cursorMode;

    private RequestBinder(QueryBuilder q, RequestPaths paths) {
        this.q = q;
        this.paths = paths;
        Set<String> keys = allowedKeys(q);
        if (keys.isEmpty()) {
            throw new IllegalStateException("newQuery(request) needs a column mapper: its keys, except hidden ones,"
                    + " are what a request may select, filter and sort on.");
        }
        this.allowed = keys;
        this.types = q.valueTypes();
        this.limits = q.requestLimits();
    }

    /** Fills {@code q}, a fresh builder from a definition, or throws with every problem found. */
    static QueryBuilder bind(QueryBuilder q, QueryRequest request) {
        return bind(q, request, RequestPaths.RECORD, List.of());
    }

    /**
     * As {@link #bind(QueryBuilder, QueryRequest)}, naming problems with {@code paths} and
     * reporting {@code earlier} ones (from parsing the request) first.
     */
    static QueryBuilder bind(QueryBuilder q, QueryRequest request, RequestPaths paths, List<Problem> earlier) {
        RequestBinder binder = new RequestBinder(q, paths);
        binder.problems.addAll(earlier);
        binder.apply(request);
        return q;
    }

    private void apply(QueryRequest r) {
        cursorMode = present(r.after()) || present(r.before()) || (r.page() == null && q.cursor() != null);
        List<String> select = select(r.select());
        List<Criteria> textSearch = conditions(r.textSearch(), "textSearch");
        List<Criteria> where = conditions(r.where(), "where");
        List<Criteria> having = conditions(r.having(), "having");
        List<Sort> sorts = sorts(r.orderBy());
        checkPaging(r);
        throwIfProblems();

        if (!select.isEmpty()) {
            q.select(select);
        } else if (q.selectColumns().isEmpty() && hasSelectMarker(q)) {
            q.select(new ArrayList<>(allowed));
        }
        q.textSearch(textSearch).where(where).having(having).orderBy(sorts);
        paginate(r);
        selectSortKeys();
        checkCursor(r);
        throwIfProblems();
    }

    /**
     * CursorPage.build() reads the sort keys from every row, so a cursor page selects them even if
     * the request's select list leaves them out.
     */
    private void selectSortKeys() {
        if (q.cursor() == null || q.selectColumns().isEmpty() || !hasSelectMarker(q)) {
            return;
        }
        List<String> columns = new ArrayList<>(q.selectColumns());
        for (Sort s : q.orderTerms()) {
            if (!columns.contains(s.key()) && allowed.contains(s.key())) {
                columns.add(s.key());
            }
        }
        if (columns.size() > q.selectColumns().size()) {
            q.select(columns);
        }
    }

    private void throwIfProblems() {
        if (!problems.isEmpty()) {
            throw new QueryRequestException(problems);
        }
    }

    // ---- select and keys --------------------------------------------------------------------

    private List<String> select(List<String> keys) {
        List<String> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < keys.size(); i++) {
            String path = paths.select(i);
            String key = keys.get(i);
            if (!key(path, key)) {
                continue;
            }
            if (!seen.add(key)) {
                problem(path, "duplicate key " + echo(key));
            } else {
                result.add(key);
            }
        }
        if (!result.isEmpty() && !hasSelectMarker(q)) {
            problem(paths.field("select"), "this query's select list is fixed");
        }
        return result;
    }

    /** Whether {@code key} is an allowed key; records a problem if not. */
    private boolean key(String path, String key) {
        if (key == null || key.isBlank()) {
            problem(path, "missing key");
            return false;
        }
        if (!allowed.contains(key)) {
            problem(path, "unknown key " + echo(key)); // the same for hidden keys: don't reveal them
            return false;
        }
        return true;
    }

    // ---- conditions -------------------------------------------------------------------------

    private List<Criteria> conditions(List<QueryRequest.Condition> list, String name) {
        if (list.size() > limits.maxConditions()) {
            problem(paths.field(name), "too many conditions: " + list.size()
                    + " (at most " + limits.maxConditions() + ")");
            return List.of();
        }
        List<Criteria> result = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Criteria c = condition(list.get(i), paths.condition(name, i));
            if (c != null) {
                result.add(c);
            }
        }
        return result;
    }

    private Criteria condition(QueryRequest.Condition c, String path) {
        if (c == null) {
            problem(path, "missing condition");
            return null;
        }
        boolean keyOk = key(paths.part(path, "key"), c.key());
        Operation op = operation(paths.part(path, "operation"), c.operation());
        if (!keyOk || op == null) {
            return null;
        }
        Set<Operation> allowedOps = q.filterOperations().get(c.key());
        if (allowedOps != null && !allowedOps.contains(op)) {
            StringJoiner names = new StringJoiner(", ");
            allowedOps.forEach(o -> names.add(paths.name(o)));
            problem(paths.part(path, "operation"), paths.name(op) + " isn't allowed on " + echo(c.key())
                    + " (allowed: " + names + ")");
            return null;
        }
        ValueType type = types.get(c.key());
        boolean ignoreCase = Boolean.TRUE.equals(c.ignoreCase());
        if (ignoreCase && !op.matchesText()) {
            problem(paths.part(path, "ignoreCase"), "ignoreCase only applies to " + textMatches("and"));
            return null;
        }
        if (op.matchesText() && type != null && type != ValueType.STRING) {
            problem(paths.part(path, "operation"), paths.name(op) + " only works on text; " + echo(c.key())
                    + " holds " + type.expected());
            return null;
        }
        Object value = value(paths.part(path, "value"), op, c.value(), type);
        return value == INVALID ? null : new Criteria(c.key(), op, value, ignoreCase, false);
    }

    private Operation operation(String path, Operation op) {
        if (op == null) {
            problem(path, "missing operation");
            return null;
        }
        if (op == Operation.LIKE || op == Operation.NOT_LIKE) {
            problem(path, "LIKE patterns aren't accepted; use " + textMatches("or"));
            return null;
        }
        return op;
    }

    /** "CONTAINS, STARTS_WITH and ENDS_WITH", spelled as the request spells operations. */
    private String textMatches(String conjunction) {
        return paths.name(Operation.CONTAINS) + ", " + paths.name(Operation.STARTS_WITH) + " " + conjunction
                + " " + paths.name(Operation.ENDS_WITH);
    }

    private Object value(String path, Operation op, Object raw, ValueType type) {
        switch (op) {
            case NULL, NOT_NULL -> {
                if (raw != null) {
                    problem(path, paths.name(op) + " takes no value");
                    return INVALID;
                }
                return null;
            }
            case IN -> {
                List<Object> list = Clauses.toList(raw);
                if (list == null) {
                    problem(path, paths.name(op) + " needs a list of values");
                    return INVALID;
                }
                if (list.size() > limits.maxListValues()) {
                    problem(path, "too many values: " + list.size() + " (at most " + limits.maxListValues() + ")");
                    return INVALID;
                }
                List<Object> values = new ArrayList<>(list.size());
                boolean ok = true;
                for (int i = 0; i < list.size(); i++) {
                    Object v = scalar(paths.element(path, i), list.get(i), type);
                    ok &= v != INVALID;
                    values.add(v);
                }
                return ok ? Collections.unmodifiableList(values) : INVALID;
            }
            case BETWEEN -> {
                List<Object> list = Clauses.toList(raw);
                if (list == null || list.size() != 2) {
                    problem(path, paths.name(op) + " needs two values: from (included) and to (excluded)");
                    return INVALID;
                }
                Object from = scalar(paths.element(path, 0), list.get(0), type);
                Object to = scalar(paths.element(path, 1), list.get(1), type);
                return from == INVALID || to == INVALID ? INVALID
                        : Collections.unmodifiableList(Arrays.asList(from, to));
            }
            case CONTAINS, STARTS_WITH, ENDS_WITH -> {
                Object v = scalar(path, raw, type);
                if (v != INVALID && !(v instanceof String)) {
                    problem(path, paths.name(op) + " needs text, got " + echo(raw));
                    return INVALID;
                }
                return v;
            }
            default -> {
                return scalar(path, raw, type);
            }
        }
    }

    /** One non-null scalar, converted to the key's type if it has one. */
    private Object scalar(String path, Object raw, ValueType type) {
        if (raw == null) {
            problem(path, "missing value (use " + paths.name(Operation.NULL) + " to match nulls)");
            return INVALID;
        }
        if (raw instanceof Collection || raw instanceof Map || raw.getClass().isArray()) {
            problem(path, "must be a single value");
            return INVALID;
        }
        if (type == null) {
            return raw;
        }
        try {
            return type.convert(raw);
        } catch (IllegalArgumentException e) {
            problem(path, e.getMessage() + ", got " + echo(raw));
            return INVALID;
        }
    }

    // ---- sort and pagination ----------------------------------------------------------------

    private List<Sort> sorts(List<QueryRequest.SortTerm> terms) {
        if (terms.size() > limits.maxSortTerms()) {
            problem(paths.field("orderBy"), "too many sort terms: " + terms.size()
                    + " (at most " + limits.maxSortTerms() + ")");
            return List.of();
        }
        List<Sort> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < terms.size(); i++) {
            String path = paths.sort(i);
            QueryRequest.SortTerm term = terms.get(i);
            if (term == null) {
                problem(path, "missing sort term");
                continue;
            }
            String keyPath = paths.part(path, "key");
            if (!key(keyPath, term.key())) {
                continue;
            }
            if (!seen.add(term.key())) {
                problem(keyPath, "duplicate key " + echo(term.key()));
                continue;
            }
            if (!sortable(q, term.key())) {
                problem(keyPath, "can't sort on " + echo(term.key()));
                continue;
            }
            if (cursorMode && q.nullableKeys().contains(term.key())) {
                problem(keyPath, echo(term.key()) + " can be null, so cursor pages can't sort on it");
                continue;
            }
            result.add(new Sort(term.key(), term.direction() == null ? SortDirection.ASC : term.direction()));
        }
        return result;
    }

    private void checkPaging(QueryRequest r) {
        boolean after = present(r.after());
        boolean before = present(r.before());
        if (after && before) {
            problem("before", "send either after or before, not both");
        }
        if ((after || before) && r.page() != null) {
            problem("page", "can't be combined with a cursor (after or before)");
        }
        if (after != before && q.tieBreaker() == null) {
            // Without a unique last sort term, cursor pages skip rows (see QueryBuilder.tieBreaker).
            problem(after ? "after" : "before", "this query has no cursor pages; use page");
        }
        if (r.page() != null && r.page() < 1) {
            problem("page", "must be 1 or more");
        }
        boolean sizeOk = r.size() == null || (r.size() >= 1 && r.size() <= limits.maxPageSize());
        if (!sizeOk) {
            problem("size", "must be between 1 and " + limits.maxPageSize());
        }
        if (r.page() != null && r.page() > 1 && sizeOk && !(after || before)) {
            long size = pageSize(q, r.size());
            if ((r.page() - 1L) * size > limits.maxOffset()) {
                problem("page", "must be at most " + (limits.maxOffset() / size + 1) + " with size " + size
                        + " (at most " + limits.maxOffset() + " rows can be skipped)");
            }
        }
    }

    /**
     * A cursor in the request means cursor pagination and a page means offset pagination. With
     * neither, the definition's pagination stays (with the request's size, if any). A request
     * query is always paginated: with no size anywhere, {@link RequestLimits#defaultPageSize()}.
     */
    private void paginate(QueryRequest r) {
        int size = pageSize(q, r.size());
        if (present(r.after()) || present(r.before())) {
            q.cursorPaginate(size, Cursor.of(present(r.after()) ? r.after() : null,
                    present(r.before()) ? r.before() : null));
        } else if (r.page() != null) {
            q.paginate(r.page(), size);
        } else if (q.cursor() != null) {
            q.cursorPaginate(size, q.cursor());
        } else {
            q.paginate(q.page() > 0 ? q.page() : 1, size);
        }
    }

    /** Decodes the cursor now, so a bad or stale one is a request problem rather than a build() error. */
    private void checkCursor(QueryRequest r) {
        if (q.cursor() == null) {
            return;
        }
        try {
            Cursors.resolve(q.cursor(), q.orderTerms(), q.size(), types);
        } catch (IllegalArgumentException | IllegalStateException e) {
            String path = present(r.before()) ? "before" : present(r.after()) ? "after" : paths.field("orderBy");
            problem(path, e.getMessage());
        }
    }

    // ---- the rules, shared with QueryDescription ----------------------------------------------
    // QueryDefinition.describe() reports these to clients, so a rule changed here changes the
    // description too. A rule added elsewhere in this class must be added here and to
    // QueryDescription; QueryDescriptionTest checks that the two agree.

    /** The keys a request may name: the column mapper's, except hidden ones, in mapper order. */
    static Set<String> allowedKeys(QueryBuilder q) {
        Set<String> keys = new LinkedHashSet<>(q.columnMapper().keySet());
        keys.removeAll(q.hiddenKeys());
        return keys;
    }

    /** The operations {@link #condition} accepts on an allowed key, in declaration order. */
    static Set<Operation> operations(QueryBuilder q, String key) {
        Set<Operation> ops = EnumSet.allOf(Operation.class);
        ops.remove(Operation.LIKE);
        ops.remove(Operation.NOT_LIKE);
        Set<Operation> filterable = q.filterOperations().get(key);
        if (filterable != null) {
            ops.retainAll(filterable);
        }
        ValueType type = q.valueTypes().get(key);
        if (type != null && type != ValueType.STRING) {
            ops.removeIf(Operation::matchesText);
        }
        return ops;
    }

    /** Whether {@link #sorts} accepts an allowed key (cursor pages also refuse nullable keys). */
    static boolean sortable(QueryBuilder q, String key) {
        return q.sortableKeys().isEmpty() || q.sortableKeys().contains(key);
    }

    /** Whether a request may send a select list: the template has the marker. */
    static boolean hasSelectMarker(QueryBuilder q) {
        return q.baseQuery().contains(QueryBuilder.SELECT_COLUMNS);
    }

    /** The page size the query will use: the request's, the definition's, or the default. */
    static int pageSize(QueryBuilder q, Integer requested) {
        return requested != null ? requested
                : q.size() > 0 ? (int) Math.min(q.size(), Integer.MAX_VALUE)
                : q.requestLimits().defaultPageSize();
    }

    // ---- helpers ----------------------------------------------------------------------------

    private void problem(String path, String message) {
        problems.add(new Problem(path, message));
    }

    private static boolean present(String s) {
        return s != null && !s.isBlank();
    }

    /** Client text for a message: shortened, control characters replaced, strings quoted. */
    static String echo(Object value) {
        String s = String.valueOf(value);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length() && i < ECHO_LIMIT; i++) {
            char c = s.charAt(i);
            sb.append(Character.isISOControl(c) ? '?' : c);
        }
        if (s.length() > ECHO_LIMIT) {
            sb.append("...");
        }
        return value instanceof String ? "\"" + sb + "\"" : sb.toString();
    }
}
