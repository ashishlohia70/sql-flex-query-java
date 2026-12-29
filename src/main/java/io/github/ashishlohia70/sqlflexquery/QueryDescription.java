package io.github.ashishlohia70.sqlflexquery;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What a {@link QueryRequest} may ask of a {@link QueryDefinition}, from
 * {@link QueryDefinition#describe()}: the keys it can name, the operations and sorting each key
 * accepts, the select list and sort it gets by default, pagination and limits. A front end can
 * build its filter, sort and column controls from it, and API documentation can be generated from
 * it, without either repeating the definition's rules.
 *
 * <p>It names only what a request can use. Hidden keys, the SQL expressions keys map to and the
 * definition's own conditions never appear, so it is safe to send to clients. Operations and
 * directions are enum names, which JSON requests and URL parameters both accept
 * ({@code filter[name][STARTS_WITH]=a} works as well as {@code startsWith}).
 *
 * <p>It is a plain record, so JSON libraries serialize it as is:
 * <pre>{@code
 * {
 *   "keys": [
 *     {"key": "id", "type": "LONG", "operations": ["EQ", "NEQ", ..., "BETWEEN"], "sortable": true, "nullable": false},
 *     {"key": "name", "type": null, "operations": ["EQ", ..., "ENDS_WITH"], "sortable": true, "nullable": false}
 *   ],
 *   "selectable": true,
 *   "select": ["id", "name"],
 *   "orderBy": [{"key": "name", "direction": "ASC"}],
 *   "tieBreaker": "id",
 *   "paging": "OFFSET",
 *   "size": 20,
 *   "limits": {"defaultPageSize": 20, "maxPageSize": 100, "maxConditions": 20, "maxListValues": 100,
 *              "maxSortTerms": 5, "maxOffset": 10000}
 * }
 * }</pre>
 *
 * @param keys       the keys a request may name, sorted by name
 * @param selectable whether a request may send a select list: false when the template has no
 *                   {@code SELECT_COLUMNS} marker and keeps its own select list
 * @param select     the keys selected when a request sends no select list, in order; empty when
 *                   the select list isn't {@code selectable}. Without {@link QueryBuilder#select} on
 *                   the definition this is every key, in the column mapper's order (unspecified
 *                   for {@code Map.of}).
 * @param orderBy    the sort when a request sends none
 * @param tieBreaker the key every sort ends with ({@link QueryBuilder#tieBreaker}), or {@code null}.
 *                   A request may ask for cursor pages ({@code after} / {@code before}) only when
 *                   there is one.
 * @param paging     what a request with neither {@code page} nor a cursor gets
 * @param size       the page size when a request sends none: the definition's size, or
 *                   {@code limits.defaultPageSize()}
 * @param limits     the bounds a request must stay within
 * @since 1.1.0
 */
public record QueryDescription(List<Key> keys, boolean selectable, List<String> select,
                               List<QueryRequest.SortTerm> orderBy, String tieBreaker, Paging paging, int size,
                               RequestLimits limits) {

    public QueryDescription {
        keys = List.copyOf(keys);
        select = List.copyOf(select);
        orderBy = List.copyOf(orderBy);
        Objects.requireNonNull(paging, "paging");
        Objects.requireNonNull(limits, "limits");
    }

    /**
     * One key a request may name.
     *
     * @param key        the name requests use
     * @param type       the {@link ValueType} request and cursor values are converted to, or
     *                   {@code null} if they bind as sent
     * @param operations the operations its conditions may use, in textSearch, where and having, in
     *                   declaration order. Never {@code LIKE} or {@code NOT_LIKE}; the text matches
     *                   only on untyped and {@code STRING} keys; only those named by
     *                   {@link QueryBuilder#filterable} when it names this key. A URL's
     *                   {@code search[key]} needs {@code CONTAINS}.
     * @param sortable   whether a request may sort on it ({@link QueryBuilder#sortable}); cursor
     *                   pages also refuse {@code nullable} keys
     * @param nullable   whether its values can be null ({@link QueryBuilder#nullable})
     */
    public record Key(String key, ValueType type, List<Operation> operations, boolean sortable, boolean nullable) {
        public Key {
            Objects.requireNonNull(key, "key");
            operations = List.copyOf(operations);
        }
    }

    /** How a request is paginated when it sends neither {@code page} nor a cursor. */
    public enum Paging {
        /** Page numbers: the first page, then whatever {@code page} asks for. */
        OFFSET,
        /** Cursor (keyset) pages: the first page, then {@code after} / {@code before}. */
        CURSOR
    }

    /** The description of one key, or empty if a request can't name it. */
    public Optional<Key> key(String name) {
        return keys.stream().filter(k -> k.key().equals(name)).findFirst();
    }

    /** Describes a definition's snapshot. Applies the rules {@link RequestBinder} enforces. */
    static QueryDescription of(QueryBuilder q) {
        Set<String> allowed = RequestBinder.allowedKeys(q);
        if (allowed.isEmpty()) {
            throw new IllegalStateException("describe() needs a column mapper: its keys, except hidden ones, are"
                    + " what a request may select, filter and sort on.");
        }
        List<Key> keys = allowed.stream().sorted()
                .map(k -> new Key(k, q.valueTypes().get(k), new ArrayList<>(RequestBinder.operations(q, k)),
                        RequestBinder.sortable(q, k), q.nullableKeys().contains(k)))
                .toList();

        Paging paging = q.cursor() != null ? Paging.CURSOR : Paging.OFFSET;
        boolean selectable = RequestBinder.hasSelectMarker(q);
        List<String> select = new ArrayList<>();
        if (selectable) {
            if (q.selectColumns().isEmpty()) {
                select.addAll(allowed);
            } else {
                q.selectColumns().stream().filter(allowed::contains).forEach(select::add);
            }
            if (paging == Paging.CURSOR) {
                // As the binder does: cursor pages read the sort keys from every row.
                for (Sort s : q.orderTerms(true)) {
                    if (allowed.contains(s.key()) && !select.contains(s.key())) {
                        select.add(s.key());
                    }
                }
            }
        }
        List<QueryRequest.SortTerm> orderBy = q.sortBy().stream()
                .filter(s -> allowed.contains(s.key()))
                .map(s -> new QueryRequest.SortTerm(s.key(), s.direction()))
                .toList();
        return new QueryDescription(keys, selectable, select, orderBy, q.tieBreaker(), paging,
                RequestBinder.pageSize(q, null), q.requestLimits());
    }
}
