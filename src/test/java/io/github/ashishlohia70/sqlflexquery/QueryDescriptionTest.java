package io.github.ashishlohia70.sqlflexquery;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.ashishlohia70.sqlflexquery.QueryDescription.Key;
import io.github.ashishlohia70.sqlflexquery.QueryDescription.Paging;
import io.github.ashishlohia70.sqlflexquery.QueryRequest.Condition;
import io.github.ashishlohia70.sqlflexquery.QueryRequest.SortTerm;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.github.ashishlohia70.sqlflexquery.Operation.BETWEEN;
import static io.github.ashishlohia70.sqlflexquery.Operation.CONTAINS;
import static io.github.ashishlohia70.sqlflexquery.Operation.ENDS_WITH;
import static io.github.ashishlohia70.sqlflexquery.Operation.EQ;
import static io.github.ashishlohia70.sqlflexquery.Operation.GT;
import static io.github.ashishlohia70.sqlflexquery.Operation.GTE;
import static io.github.ashishlohia70.sqlflexquery.Operation.IN;
import static io.github.ashishlohia70.sqlflexquery.Operation.LIKE;
import static io.github.ashishlohia70.sqlflexquery.Operation.LT;
import static io.github.ashishlohia70.sqlflexquery.Operation.LTE;
import static io.github.ashishlohia70.sqlflexquery.Operation.NEQ;
import static io.github.ashishlohia70.sqlflexquery.Operation.NOT_LIKE;
import static io.github.ashishlohia70.sqlflexquery.Operation.NOT_NULL;
import static io.github.ashishlohia70.sqlflexquery.Operation.NULL;
import static io.github.ashishlohia70.sqlflexquery.Operation.STARTS_WITH;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueryDescriptionTest {

    private static final List<Operation> ALL =
            List.of(EQ, NEQ, GT, LT, GTE, LTE, IN, NULL, NOT_NULL, BETWEEN, CONTAINS, STARTS_WITH, ENDS_WITH);
    private static final List<Operation> NOT_TEXT = List.of(EQ, NEQ, GT, LT, GTE, LTE, IN, NULL, NOT_NULL, BETWEEN);

    /** Every per-key rule, a hidden key in the select list and sort, and a fixed condition. */
    static final QueryDefinition ORDERS = new QueryBuilder("postgres")
            .baseQuery("SELECT /*SELECT_COLUMNS*/ FROM orders o /*WHERE_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/")
            .mapColumn("id", "o.id")
            .mapColumn("status", "o.status")
            .mapColumn("customer", "o.customer_name")
            .mapColumn("total", "o.total")
            .mapColumn("shippedAt", "o.shipped_at")
            .mapColumn("tenantId", "o.tenant_id")
            .hidden("tenantId")
            .valueTypes(Map.of("id", ValueType.LONG, "status", ValueType.STRING, "total", ValueType.DECIMAL,
                    "shippedAt", ValueType.TIMESTAMP))
            .filterable("status", IN, EQ)
            .filterable("total", GTE, LTE, CONTAINS)   // CONTAINS never applies to a number
            .sortable("id", "total", "shippedAt")
            .nullable("shippedAt")
            .where(Criteria.eq("tenantId", 7))
            .select("id", "status", "tenantId", "total")
            .orderBy(Sort.desc("tenantId"), Sort.desc("total"))
            .tieBreaker("id")
            .requestLimits(RequestLimits.DEFAULT.withMaxPageSize(50))
            .toDefinition();

    /** Cursor pages by default, a select list without the sort keys, a nullable key. */
    static final QueryDefinition FEED = new QueryBuilder("postgres")
            .baseQuery("SELECT /*SELECT_COLUMNS*/ FROM posts p /*WHERE_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/")
            .mapColumn("id", "p.id")
            .mapColumn("title", "p.title")
            .mapColumn("createdAt", "p.created_at")
            .valueTypes(Map.of("id", ValueType.LONG, "createdAt", ValueType.TIMESTAMP))
            .nullable("title")
            .select("title")
            .orderBy(Sort.desc("createdAt"))
            .tieBreaker("id")
            .cursorPaginate(10)
            .toDefinition();

    /** A template that keeps its own select list, with a page size of its own. */
    static final QueryDefinition ENTITIES = new QueryBuilder("postgres")
            .baseQuery("SELECT o.* FROM orders o /*WHERE_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/")
            .columnMapper(Map.of("id", "o.id", "status", "o.status"))
            .paginate(1, 50)
            .toDefinition();

    /** No select list: every key, in mapper order. */
    static final QueryDefinition PLAIN = new QueryBuilder("postgres")
            .baseQuery("SELECT /*SELECT_COLUMNS*/ FROM t /*WHERE_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/")
            .mapColumn("b", "t.b")
            .mapColumn("a", "t.a")
            .mapColumn("c", "t.c")
            .toDefinition();

    private static final List<QueryDefinition> DEFINITIONS = List.of(ORDERS, FEED, ENTITIES, PLAIN);

    @Test
    void describesEveryPerKeyRule() {
        QueryDescription d = ORDERS.describe();
        assertEquals(List.of(
                new Key("customer", null, ALL, false, false),
                new Key("id", ValueType.LONG, NOT_TEXT, true, false),
                new Key("shippedAt", ValueType.TIMESTAMP, NOT_TEXT, true, true),
                new Key("status", ValueType.STRING, List.of(EQ, IN), false, false),
                new Key("total", ValueType.DECIMAL, List.of(GTE, LTE), true, false)), d.keys());
        assertTrue(d.selectable());
        assertEquals(List.of("id", "status", "total"), d.select());
        assertEquals(List.of(SortTerm.desc("total")), d.orderBy());
        assertEquals("id", d.tieBreaker());
        assertEquals(Paging.OFFSET, d.paging());
        assertEquals(20, d.size());
        assertEquals(RequestLimits.DEFAULT.withMaxPageSize(50), d.limits());
        assertEquals(ValueType.LONG, d.key("id").orElseThrow().type());
        assertEquals(Optional.empty(), d.key("tenantId"));
    }

    @Test
    void describesPagingAndTheDefaultSelectList() {
        QueryDescription feed = FEED.describe();
        assertEquals(Paging.CURSOR, feed.paging());
        assertEquals(10, feed.size());
        assertEquals(List.of("title", "createdAt", "id"), feed.select()); // cursor pages read the sort keys

        QueryDescription entities = ENTITIES.describe();
        assertFalse(entities.selectable());
        assertEquals(List.of(), entities.select());
        assertEquals(50, entities.size());
        assertEquals(null, entities.tieBreaker());

        QueryDescription plain = PLAIN.describe();
        assertEquals(List.of("a", "b", "c"), plain.keys().stream().map(Key::key).toList());
        assertEquals(List.of("b", "a", "c"), plain.select());
        assertEquals(List.of(), plain.orderBy());
    }

    @Test
    void theJsonNamesNothingARequestCantUse() throws Exception {
        String json = new ObjectMapper().writeValueAsString(ORDERS.describe());
        assertTrue(json.contains("{\"key\":\"status\",\"type\":\"STRING\",\"operations\":[\"EQ\",\"IN\"],"
                + "\"sortable\":false,\"nullable\":false}"), json);
        for (String secret : List.of("tenant", "o.", "customer_name", "orders", "postgres")) {
            assertFalse(json.contains(secret), secret + " in " + json);
        }
    }

    @Test
    void aDefinitionWithoutRequestKeysCantBeDescribed() {
        QueryDefinition noKeys = new QueryBuilder("postgres").baseQuery("SELECT * FROM t /*WHERE_CLAUSE*/")
                .mapColumn("secret", "t.secret").hidden("secret").toDefinition();
        IllegalStateException e = assertThrows(IllegalStateException.class, noKeys::describe);
        assertEquals("describe() needs a column mapper: its keys, except hidden ones, are what a request may"
                + " select, filter and sort on.", e.getMessage());
    }

    @Test
    void theDescriptionIsImmutable() {
        QueryDescription d = ORDERS.describe();
        assertThrows(UnsupportedOperationException.class, () -> d.keys().clear());
        assertThrows(UnsupportedOperationException.class, () -> d.keys().get(0).operations().clear());
        assertThrows(UnsupportedOperationException.class, () -> d.select().clear());
    }

    // ---- the description agrees with what newQuery(request) accepts ----------------------------

    @Test
    void everyDescribedOperationIsAcceptedAndNoOther() {
        for (QueryDefinition def : DEFINITIONS) {
            for (Key key : def.describe().keys()) {
                for (Operation op : Operation.values()) {
                    QueryRequest request = request(List.of(), List.of(
                            Condition.of(key.key(), op, value(key.type(), op))), List.of());
                    assertEquals(key.operations().contains(op), accepts(def, request), key.key() + " " + op);
                }
                assertFalse(key.operations().contains(LIKE) || key.operations().contains(NOT_LIKE));
            }
        }
    }

    @Test
    void sortingAndSelectingAreAcceptedAsDescribed() {
        for (QueryDefinition def : DEFINITIONS) {
            QueryDescription d = def.describe();
            for (Key key : d.keys()) {
                boolean sortable = key.sortable() && !(d.paging() == Paging.CURSOR && key.nullable());
                assertEquals(sortable, accepts(def, request(List.of(), List.of(), List.of(SortTerm.asc(key.key())))),
                        "sort " + key.key());
                assertEquals(d.selectable(), accepts(def, request(List.of(key.key()), List.of(), List.of())),
                        "select " + key.key());
            }
        }
    }

    @Test
    void theDefaultsAreWhatAnEmptyRequestGets() {
        for (QueryDefinition def : DEFINITIONS) {
            QueryDescription d = def.describe();
            QueryBuilder q = def.newQuery(request(List.of(), List.of(), List.of()));
            List<String> keys = d.keys().stream().map(Key::key).toList();
            assertEquals(q.selectColumns().stream().filter(keys::contains).toList(), d.select());
            assertEquals(q.sortBy().stream().filter(s -> keys.contains(s.key()))
                    .map(s -> new SortTerm(s.key(), s.direction())).toList(), d.orderBy());
            assertEquals(q.size(), d.size());
            assertEquals(q.cursor() != null, d.paging() == Paging.CURSOR);
        }
    }

    private static QueryRequest request(List<String> select, List<Condition> where, List<SortTerm> orderBy) {
        return new QueryRequest(select, List.of(), where, List.of(), orderBy, null, null, null, null);
    }

    private static boolean accepts(QueryDefinition def, QueryRequest request) {
        try {
            def.newQuery(request);
            return true;
        } catch (QueryRequestException e) {
            return false;
        }
    }

    /** A value the key's type accepts, shaped for the operation. */
    private static Object value(ValueType type, Operation op) {
        Object one = type == null || type == ValueType.STRING ? "a" : switch (type) {
            case LONG -> 1;
            case DECIMAL -> "1.5";
            case TIMESTAMP -> "2024-06-01T10:30:00";
            default -> throw new IllegalArgumentException("no sample value for " + type);
        };
        return switch (op) {
            case NULL, NOT_NULL -> null;
            case IN -> List.of(one);
            case BETWEEN -> List.of(one, one);
            default -> one;
        };
    }
}
