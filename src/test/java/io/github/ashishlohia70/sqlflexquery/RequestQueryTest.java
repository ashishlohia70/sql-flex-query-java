package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.QueryRequest.Condition;
import io.github.ashishlohia70.sqlflexquery.QueryRequest.SortTerm;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static io.github.ashishlohia70.sqlflexquery.Operation.BETWEEN;
import static io.github.ashishlohia70.sqlflexquery.Operation.CONTAINS;
import static io.github.ashishlohia70.sqlflexquery.Operation.EQ;
import static io.github.ashishlohia70.sqlflexquery.Operation.GT;
import static io.github.ashishlohia70.sqlflexquery.Operation.GTE;
import static io.github.ashishlohia70.sqlflexquery.Operation.IN;
import static io.github.ashishlohia70.sqlflexquery.Operation.LIKE;
import static io.github.ashishlohia70.sqlflexquery.Operation.LT;
import static io.github.ashishlohia70.sqlflexquery.Operation.NEQ;
import static io.github.ashishlohia70.sqlflexquery.Operation.NOT_LIKE;
import static io.github.ashishlohia70.sqlflexquery.Operation.NULL;
import static io.github.ashishlohia70.sqlflexquery.Operation.STARTS_WITH;
import static io.github.ashishlohia70.sqlflexquery.SortDirection.ASC;
import static io.github.ashishlohia70.sqlflexquery.SortDirection.DESC;

import static io.github.ashishlohia70.sqlflexquery.TestSql.squash;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestQueryTest {

    static final String SQL = "SELECT /*SELECT_COLUMNS*/ FROM users u /*WHERE_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/";

    static Map<String, String> mapper() {
        Map<String, String> m = new LinkedHashMap<>(); // ordered, so the default select list is stable
        m.put("id", "u.id");
        m.put("name", "u.name");
        m.put("email", "u.email");
        m.put("status", "u.status");
        m.put("age", "u.age");
        m.put("createdAt", "u.created_at");
        m.put("tenantId", "u.tenant_id");
        return m;
    }

    static QueryBuilder setup() {
        return new QueryBuilder("postgres")
                .baseQuery(SQL)
                .columnMapper(mapper())
                .where(Criteria.isNull("u.deleted_at"))
                .hidden("tenantId")
                .valueTypes(Map.of("id", ValueType.LONG, "age", ValueType.INTEGER, "createdAt", ValueType.TIMESTAMP));
    }

    static final QueryDefinition USERS = setup().toDefinition();

    /** A request built step by step, as a JSON library would fill the record. */
    static final class Req {
        final List<String> select = new ArrayList<>();
        final List<Condition> textSearch = new ArrayList<>();
        final List<Condition> where = new ArrayList<>();
        final List<Condition> having = new ArrayList<>();
        final List<SortTerm> orderBy = new ArrayList<>();
        Integer page;
        Integer size;
        String after;
        String before;

        Req select(String... keys) {
            select.addAll(Arrays.asList(keys));
            return this;
        }

        Req search(String key, Operation operation, Object value) {
            textSearch.add(new Condition(key, operation, value, true));
            return this;
        }

        Req where(String key, Operation operation, Object value) {
            where.add(new Condition(key, operation, value, null));
            return this;
        }

        Req where(Condition condition) {
            where.add(condition);
            return this;
        }

        Req having(String key, Operation operation, Object value) {
            having.add(new Condition(key, operation, value, null));
            return this;
        }

        Req sort(String key, SortDirection direction) {
            orderBy.add(new SortTerm(key, direction));
            return this;
        }

        Req page(Integer page, Integer size) {
            this.page = page;
            this.size = size;
            return this;
        }

        Req after(String cursor) {
            this.after = cursor;
            return this;
        }

        Req before(String cursor) {
            this.before = cursor;
            return this;
        }

        QueryRequest build() {
            return new QueryRequest(select, textSearch, where, having, orderBy, page, size, after, before);
        }
    }

    static Req req() {
        return new Req();
    }

    static List<String> problems(QueryDefinition definition, Req request) {
        QueryRequestException e = assertThrows(QueryRequestException.class, () -> definition.newQuery(request.build()));
        return e.problems().stream().map(QueryRequestException.Problem::toString).toList();
    }

    // ---- what a request does --------------------------------------------------------------

    @Test
    void aFullRequest() {
        QueryResult q = USERS.newQuery(req()
                        .select("id", "name")
                        .search("name", CONTAINS, "Ann")
                        .search("email", CONTAINS, "Ann")
                        .where("status", IN, List.of("ACTIVE", "PENDING"))
                        .where("age", GTE, "30")
                        .where("createdAt", GTE, "2024-06-01")
                        .sort("createdAt", DESC)
                        .sort("name", null)
                        .page(2, 10)
                        .build())
                .build();
        assertEquals("SELECT u.id AS \"id\", u.name AS \"name\" FROM users u"
                + " WHERE (LOWER(u.name) LIKE ? ESCAPE '!' OR LOWER(u.email) LIKE ? ESCAPE '!')"
                + " AND u.deleted_at IS NULL AND u.status IN (?, ?) AND u.age >= ? AND u.created_at >= ?"
                + " ORDER BY u.created_at DESC, u.name ASC LIMIT 10 OFFSET 10", squash(q.searchQuery()));
        assertEquals(List.of("%ann%", "%ann%", "ACTIVE", "PENDING", 30, Timestamp.valueOf("2024-06-01 00:00:00")),
                q.params());
        assertEquals("SELECT COUNT(1) AS count FROM users u"
                + " WHERE (LOWER(u.name) LIKE ? ESCAPE '!' OR LOWER(u.email) LIKE ? ESCAPE '!')"
                + " AND u.deleted_at IS NULL AND u.status IN (?, ?) AND u.age >= ? AND u.created_at >= ?",
                squash(q.countQuery()));
    }

    @Test
    void anEmptyRequestSelectsTheAllowedKeysAndIsPaginated() {
        QueryResult q = USERS.newQuery(new QueryRequest(null, null, null, null, null, null, null, null, null)).build();
        assertEquals("SELECT u.id AS \"id\", u.name AS \"name\", u.email AS \"email\", u.status AS \"status\","
                + " u.age AS \"age\", u.created_at AS \"createdAt\" FROM users u WHERE u.deleted_at IS NULL"
                + " LIMIT 20 OFFSET 0", squash(q.searchQuery()));
    }

    @Test
    void theDefinitionsSelectSortAndPageAreDefaults() {
        QueryDefinition users = setup().select("id").orderBy(Sort.desc("createdAt")).paginate(1, 50).toDefinition();
        assertEquals("SELECT u.id AS \"id\" FROM users u WHERE u.deleted_at IS NULL ORDER BY u.created_at DESC"
                + " LIMIT 50 OFFSET 0", squash(users.newQuery(req().build()).build().searchQuery()));
        assertEquals("SELECT u.name AS \"name\" FROM users u WHERE u.deleted_at IS NULL ORDER BY u.name DESC"
                        + " LIMIT 50 OFFSET 50",
                squash(users.newQuery(req().select("name").sort("name", DESC).page(2, null).build()).build().searchQuery()));
        assertEquals("SELECT u.id AS \"id\" FROM users u WHERE u.deleted_at IS NULL ORDER BY u.created_at DESC"
                + " LIMIT 5 OFFSET 0", squash(users.newQuery(req().page(null, 5).build()).build().searchQuery()));
    }

    @Test
    void hiddenKeysAreRejectedLikeUnknownOnesButServerCodeCanUseThem() {
        assertEquals(List.of(
                        "select[0]: unknown key \"password\"",
                        "select[1]: unknown key \"tenantId\"",
                        "where[0].key: unknown key \"tenantId\"",
                        "orderBy[0].key: unknown key \"tenantId\""),
                problems(USERS, req().select("password", "tenantId").where("tenantId", EQ, 5).sort("tenantId", ASC)));

        QueryResult q = USERS.newQuery(req().select("id").build()).where(Criteria.eq("tenantId", 7)).build();
        assertEquals("SELECT u.id AS \"id\" FROM users u WHERE u.deleted_at IS NULL AND u.tenant_id = ?"
                + " LIMIT 20 OFFSET 0", squash(q.searchQuery()));
        assertEquals(List.of(7), q.params());
    }

    @Test
    void unmappedColumnsAreNeverReachable() {
        // Developer code quotes an unmapped key as a column; a request must not.
        assertEquals(List.of("where[0].key: unknown key \"u.password_hash\"", "where[1].key: unknown key \"deleted_at\""),
                problems(USERS, req().where("u.password_hash", STARTS_WITH, "a").where("deleted_at", NULL, null)));
    }

    @Test
    void everyProblemIsReported() {
        Req request = req()
                .where("name", LIKE, "%a%")
                .where("name", NOT_LIKE, "%a%")
                .where("status", IN, "ACTIVE")
                .where("age", BETWEEN, List.of(1))
                .where("name", EQ, null)
                .where("name", NULL, "x")
                .where("status", EQ, List.of("A"))
                .where("age", CONTAINS, "3")
                .where(new Condition("status", EQ, "A", true))
                .where("name", CONTAINS, 5)
                .where(null, EQ, 1)
                .where("name", null, 1)
                .where(null)
                .where("status", EQ, Map.of("a", 1));
        assertEquals(List.of(
                "where[0].operation: LIKE patterns aren't accepted; use CONTAINS, STARTS_WITH or ENDS_WITH",
                "where[1].operation: LIKE patterns aren't accepted; use CONTAINS, STARTS_WITH or ENDS_WITH",
                "where[2].value: IN needs a list of values",
                "where[3].value: BETWEEN needs two values: from (included) and to (excluded)",
                "where[4].value: missing value (use NULL to match nulls)",
                "where[5].value: NULL takes no value",
                "where[6].value: must be a single value",
                "where[7].operation: CONTAINS only works on text; \"age\" holds a whole number",
                "where[8].ignoreCase: ignoreCase only applies to CONTAINS, STARTS_WITH and ENDS_WITH",
                "where[9].value: CONTAINS needs text, got 5",
                "where[10].key: missing key",
                "where[11].operation: missing operation",
                "where[12]: missing condition",
                "where[13].value: must be a single value"), problems(USERS, request));
    }

    @Test
    void valuesAreConvertedToTheDeclaredTypes() {
        QueryResult q = USERS.newQuery(req()
                .where("id", EQ, "42")
                .where("age", IN, List.of("30", 31, 32.0))
                .where("createdAt", BETWEEN, List.of("2024-06-01", "2024-06-02T10:30:00Z"))
                .where("createdAt", NEQ, "2024-06-01 10:30")
                .where("status", EQ, 5) // untyped: bound as it came
                .build()).build();
        assertEquals(List.of(42L, 30, 31, 32, Timestamp.valueOf("2024-06-01 00:00:00"),
                        Timestamp.from(Instant.parse("2024-06-02T10:30:00Z")), Timestamp.valueOf("2024-06-01 10:30:00"), 5),
                q.params());

        assertEquals(List.of(
                        "where[0].value: expected a whole number, got \"4x\"",
                        "where[1].value: expected a whole number, got 1.5",
                        "where[2].value: expected a date-time like 2024-06-01T10:30:00, got \"yesterday\"",
                        "where[3].value[1]: expected a whole number, got \"x\"",
                        "where[4].value[0]: missing value (use NULL to match nulls)"),
                problems(USERS, req()
                        .where("id", EQ, "4x")
                        .where("age", LT, 1.5)
                        .where("createdAt", GTE, "yesterday")
                        .where("age", IN, List.of("1", "x"))
                        .where("age", IN, Arrays.asList(null, 1))));
    }

    @Test
    void valueTypeConversions() {
        assertEquals("5", ValueType.STRING.convert(5));
        assertEquals(5, ValueType.INTEGER.convert(5L));
        assertEquals(5, ValueType.INTEGER.convert(5.0));
        assertEquals(-7, ValueType.INTEGER.convert(" -7 "));
        assertThrows(IllegalArgumentException.class, () -> ValueType.INTEGER.convert("2147483648"));
        assertThrows(IllegalArgumentException.class, () -> ValueType.INTEGER.convert(true));
        assertEquals(2147483648L, ValueType.LONG.convert("2147483648"));
        assertEquals(new BigDecimal("19.99"), ValueType.DECIMAL.convert("19.99"));
        assertEquals(new BigDecimal("1.5"), ValueType.DECIMAL.convert(1.5));
        assertThrows(IllegalArgumentException.class, () -> ValueType.DECIMAL.convert(Double.NaN));
        assertEquals(1.5, ValueType.DOUBLE.convert("1.5"));
        assertThrows(IllegalArgumentException.class, () -> ValueType.DOUBLE.convert("Infinity"));
        assertEquals(true, ValueType.BOOLEAN.convert("TRUE"));
        assertEquals(false, ValueType.BOOLEAN.convert(false));
        assertThrows(IllegalArgumentException.class, () -> ValueType.BOOLEAN.convert("yes"));
        assertThrows(IllegalArgumentException.class, () -> ValueType.BOOLEAN.convert(1));
        assertEquals(java.sql.Date.valueOf("2024-06-01"), ValueType.DATE.convert("2024-06-01"));
        assertThrows(IllegalArgumentException.class, () -> ValueType.DATE.convert("2024-06-01T10:00"));
        assertEquals(Timestamp.valueOf("2024-06-01 10:30:15.5"), ValueType.TIMESTAMP.convert("2024-06-01T10:30:15.5"));
        assertEquals(Timestamp.from(Instant.parse("2024-06-01T05:00:00Z")),
                ValueType.TIMESTAMP.convert("2024-06-01T10:30:00+05:30"));
        assertThrows(IllegalArgumentException.class, () -> ValueType.TIMESTAMP.convert(1717200000000L));
        UUID uuid = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        assertEquals(uuid, ValueType.UUID.convert("123E4567-E89B-12D3-A456-426614174000"));
        assertThrows(IllegalArgumentException.class, () -> ValueType.UUID.convert("1-2-3-4-5"));
    }

    @Test
    void textSearchAndHaving() {
        QueryDefinition orders = new QueryBuilder("mysql")
                .baseQuery("SELECT /*SELECT_COLUMNS*/ FROM orders o /*WHERE_CLAUSE*/ GROUP BY o.customer_id"
                        + " /*HAVING_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/")
                .columnMapper(Map.of("customerId", "o.customer_id", "orders", "COUNT(*)", "status", "o.status"))
                .select("customerId", "orders")
                .toDefinition();
        QueryResult q = orders.newQuery(req()
                .search("status", STARTS_WITH, "PA")
                .having("orders", GT, 5)
                .sort("orders", DESC)
                .build()).build();
        assertEquals("SELECT o.customer_id AS `customerId`, COUNT(*) AS `orders` FROM orders o"
                + " WHERE (o.status LIKE ? ESCAPE '!') GROUP BY o.customer_id HAVING COUNT(*) > ?"
                + " ORDER BY COUNT(*) DESC LIMIT 20 OFFSET 0", squash(q.searchQuery()));
        assertEquals(List.of("PA%", 5), q.params());
    }

    @Test
    void sortAndPagingAreChecked() {
        assertEquals(List.of(
                        "orderBy[1].key: duplicate key \"name\"",
                        "orderBy[2].key: missing key",
                        "before: send either after or before, not both",
                        "page: can't be combined with a cursor (after or before)",
                        "page: must be 1 or more",
                        "size: must be between 1 and 100"),
                problems(USERS, req().sort("name", ASC).sort("name", DESC)
                        .sort(null, null).after("x").before("y").page(0, 101)));
        Req nullTerm = req();
        nullTerm.orderBy.add(null);
        assertEquals(List.of("orderBy[0]: missing sort term"), problems(USERS, nullTerm));

        Req tooManySorts = req();
        for (String key : List.of("id", "name", "email", "status", "age", "createdAt")) {
            tooManySorts.sort(key, ASC);
        }
        assertEquals(List.of("orderBy: too many sort terms: 6 (at most 5)"), problems(USERS, tooManySorts));
    }

    @Test
    void cursorPagesFromARequest() {
        QueryDefinition users = setup().select("id", "createdAt")
                .orderBy(Sort.desc("createdAt"), Sort.desc("id"))
                .tieBreaker("id")
                .cursorPaginate(10)
                .toDefinition();
        QueryResult first = users.newQuery(req().build()).build();
        assertTrue(squash(first.searchQuery()).endsWith("ORDER BY u.created_at DESC, u.id DESC LIMIT 11 OFFSET 0"));

        Map<String, Object> last = new LinkedHashMap<>();
        last.put("createdAt", Timestamp.valueOf("2024-06-01 10:00:00"));
        last.put("id", 7L);
        String after = CursorCodec.encode(last);
        QueryResult next = users.newQuery(req().after(after).page(null, 5).build()).build();
        assertEquals("SELECT u.id AS \"id\", u.created_at AS \"createdAt\" FROM users u WHERE u.deleted_at IS NULL"
                + " AND (u.created_at < ? OR (u.created_at = ? AND u.id < ?))"
                + " ORDER BY u.created_at DESC, u.id DESC LIMIT 6 OFFSET 0", squash(next.searchQuery()));

        assertEquals(List.of("after: Invalid cursor"), problems(users, req().after("not-a-cursor")));
        // A cursor from another sort order doesn't fit this one.
        assertEquals(List.of("after: Cursor is missing a value for sort key \"name\". Was it created with a different orderBy?"),
                problems(users, req().after(after).sort("name", ASC)));
        // Cursor pagination needs a sort.
        QueryDefinition unsorted = setup().toDefinition();
        assertEquals("after", problems(unsorted, req().after(after)).get(0).split(":")[0]);
    }

    @Test
    void limitsAreEnforcedAndConfigurable() {
        Req many = req();
        IntStream.range(0, 21).forEach(i -> many.where("age", GT, i));
        assertEquals(List.of("where: too many conditions: 21 (at most 20)"), problems(USERS, many));
        assertEquals(List.of("where[0].value: too many values: 101 (at most 100)"),
                problems(USERS, req().where("id", IN, Collections.nCopies(101, 1))));

        QueryDefinition big = setup().requestLimits(RequestLimits.DEFAULT.withMaxPageSize(500).withDefaultPageSize(50))
                .toDefinition();
        assertTrue(squash(big.newQuery(req().build()).build().searchQuery()).endsWith("LIMIT 50 OFFSET 0"));
        assertTrue(squash(big.newQuery(req().page(1, 500).build()).build().searchQuery()).endsWith("LIMIT 500 OFFSET 0"));
        assertThrows(IllegalArgumentException.class, () -> RequestLimits.DEFAULT.withDefaultPageSize(101));
        assertThrows(IllegalArgumentException.class, () -> RequestLimits.DEFAULT.withMaxSortTerms(0));
    }

    @Test
    void aFixedSelectListCantBeChanged() {
        QueryDefinition fixed = new QueryBuilder("postgres").baseQuery("SELECT u.id FROM users u /*WHERE_CLAUSE*/ /*LIMIT_CLAUSE*/")
                .columnMapper(mapper()).toDefinition();
        assertEquals(List.of("select: this query's select list is fixed"), problems(fixed, req().select("id")));
        assertEquals("SELECT u.id FROM users u WHERE u.status = ? LIMIT 20 OFFSET 0",
                squash(fixed.newQuery(req().where("status", EQ, "A").build()).build().searchQuery()));
    }

    @Test
    void theDefinitionIsCheckedForTypos() {
        IllegalStateException hidden = assertThrows(IllegalStateException.class,
                () -> setup().hidden("tenantID").toDefinition());
        assertEquals("hidden() names keys that aren't in the column mapper: [tenantID]", hidden.getMessage());
        assertThrows(IllegalStateException.class, () -> setup().valueType("created_at", ValueType.TIMESTAMP).toDefinition());

        QueryBuilder perRequest = USERS.newQuery();
        assertThrows(IllegalStateException.class, () -> perRequest.hidden("name"));
        assertThrows(IllegalStateException.class, () -> perRequest.valueType("name", ValueType.STRING));
        assertThrows(IllegalStateException.class, () -> perRequest.requestLimits(RequestLimits.DEFAULT));

        QueryDefinition noKeys = new QueryBuilder("postgres").baseQuery(SQL).mapColumn("secret", "u.secret")
                .hidden("secret").toDefinition();
        assertThrows(IllegalStateException.class, () -> noKeys.newQuery(req().build()));
    }

    @Test
    void messagesShortenClientText() {
        String longKey = "x".repeat(60) + "\n";
        assertEquals(List.of("select[0]: unknown key \"" + "x".repeat(40) + "...\"", "select[1]: unknown key \"a?b\""),
                problems(USERS, req().select(longKey, "a\u0000b")));
    }

    @Test
    void theRequestRecordCopiesItsLists() {
        List<String> select = new ArrayList<>(List.of("id"));
        QueryRequest r = new QueryRequest(select, null, null, null, null, null, null, null, null);
        select.add("name");
        assertEquals(List.of("id"), r.select());
        assertEquals(List.of(), r.where());
        assertThrows(UnsupportedOperationException.class, () -> r.select().add("x"));
    }

    // ---- tie-breaker, per-key controls, limits ----------------------------------------------

    @Test
    void aTieBreakerEndsEveryClientSort() {
        QueryDefinition users = setup().select("id", "name").orderBy(Sort.desc("createdAt")).tieBreaker("id")
                .toDefinition();
        assertTrue(squash(users.newQuery(req().build()).build().searchQuery())
                .endsWith("ORDER BY u.created_at DESC, u.id DESC LIMIT 20 OFFSET 0"));
        // A client sort replaces the default; the tie-breaker stays, in the last term's direction.
        assertTrue(squash(users.newQuery(req().sort("status", ASC).build()).build().searchQuery())
                .endsWith("ORDER BY u.status ASC, u.id ASC LIMIT 20 OFFSET 0"));
        // A sort that already has the key isn't extended.
        assertTrue(squash(users.newQuery(req().sort("id", DESC).sort("name", ASC).build()).build().searchQuery())
                .endsWith("ORDER BY u.id DESC, u.name ASC LIMIT 20 OFFSET 0"));
        // Unsorted and unpaginated: nothing to break ties in. Paginated: the tie-breaker alone.
        assertEquals("SELECT u.id AS \"id\" FROM users u WHERE u.deleted_at IS NULL",
                squash(setup().select("id").tieBreaker("id").build().searchQuery()));
        assertTrue(squash(setup().select("id").tieBreaker("id").paginate(2, 10).build().searchQuery())
                .endsWith("ORDER BY u.id ASC LIMIT 10 OFFSET 10"));
    }

    @Test
    void cursorPagesSortedByAClientKeepEveryRow() {
        QueryDefinition users = setup().select("id", "name").orderBy(Sort.desc("createdAt")).tieBreaker("id")
                .cursorPaginate(10).toDefinition();
        Map<String, Object> last = new LinkedHashMap<>();
        last.put("status", "PAID");
        last.put("id", 7L);
        // The request selects only the name: the sort keys are added, since the cursor is made of them.
        QueryResult q = users.newQuery(req().select("name").sort("status", ASC).after(CursorCodec.encode(last)).build())
                .build();
        assertEquals("SELECT u.name AS \"name\", u.status AS \"status\", u.id AS \"id\" FROM users u"
                + " WHERE u.deleted_at IS NULL AND (u.status > ? OR (u.status = ? AND u.id > ?))"
                + " ORDER BY u.status ASC, u.id ASC LIMIT 11 OFFSET 0", squash(q.searchQuery()));
        assertEquals(List.of("PAID", "PAID", 7L), q.params());
        assertEquals(List.of(Sort.asc("status"), Sort.asc("id")), q.cursorMeta().sortBy());
    }

    @Test
    void theNewSettingsAreCheckedWhenTheDefinitionIsMade() {
        IllegalStateException noTieBreaker = assertThrows(IllegalStateException.class,
                () -> setup().orderBy(Sort.desc("createdAt"), Sort.desc("id")).cursorPaginate(10).toDefinition());
        assertEquals("Cursor pagination on a QueryDefinition needs tieBreaker(...), a unique, non-null key such as id:"
                + " a request can replace the sort, and cursor pages skip rows unless the sort ends with a unique key.",
                noTieBreaker.getMessage());
        assertEquals("tieBreaker() names keys that aren't in the column mapper: [ID]",
                assertThrows(IllegalStateException.class, () -> setup().tieBreaker("ID").toDefinition()).getMessage());
        assertTrue(assertThrows(IllegalStateException.class, () -> setup().tieBreaker("tenantId").toDefinition())
                .getMessage().endsWith("It is hidden."));
        assertTrue(assertThrows(IllegalStateException.class, () -> setup().nullable("id").tieBreaker("id").toDefinition())
                .getMessage().endsWith("It is nullable."));
        assertEquals("Cursor pagination can't sort on nullable keys: [age]", assertThrows(IllegalStateException.class,
                () -> setup().nullable("age").orderBy(Sort.asc("age")).tieBreaker("id").cursorPaginate(10)
                        .toDefinition()).getMessage());
        assertEquals("sortable() names keys that aren't in the column mapper: [salary]",
                assertThrows(IllegalStateException.class, () -> setup().sortable("salary").toDefinition()).getMessage());
        assertThrows(IllegalStateException.class, () -> setup().filterable("salary", EQ).toDefinition());
        assertThrows(IllegalStateException.class, () -> setup().nullable("salary").toDefinition());
        assertThrows(IllegalArgumentException.class, () -> setup().filterable("status"));
        assertThrows(IllegalArgumentException.class, () -> setup().filterable("status", EQ, LIKE));

        assertEquals("requireValueTypes(): these keys have no value type: [name, email, status]. Declare them with"
                + " valueTypes(...), using ValueType.STRING for text.", assertThrows(IllegalStateException.class,
                () -> setup().requireValueTypes().toDefinition()).getMessage());
        setup().requireValueTypes().valueTypes(Map.of("name", ValueType.STRING, "email", ValueType.STRING,
                "status", ValueType.STRING)).toDefinition();

        QueryBuilder perRequest = USERS.newQuery();
        assertThrows(IllegalStateException.class, () -> perRequest.tieBreaker("id"));
        assertThrows(IllegalStateException.class, () -> perRequest.sortable("id"));
        assertThrows(IllegalStateException.class, () -> perRequest.filterable("id", EQ));
        assertThrows(IllegalStateException.class, () -> perRequest.nullable("age"));
        assertThrows(IllegalStateException.class, perRequest::requireValueTypes);
    }

    @Test
    void sortableAndFilterableLimitWhatARequestMayDo() {
        QueryDefinition users = setup().sortable("createdAt", "name").filterable("status", EQ, IN)
                .filterable("name", STARTS_WITH, EQ).toDefinition();
        assertEquals(List.of("orderBy[0].key: can't sort on \"email\""), problems(users, req().sort("email", ASC)));
        assertEquals(List.of("textSearch[0].operation: CONTAINS isn't allowed on \"name\" (allowed: STARTS_WITH, EQ)",
                        "where[0].operation: NEQ isn't allowed on \"status\" (allowed: EQ, IN)"),
                problems(users, req().where("status", NEQ, "A").search("name", CONTAINS, "ann")));
        // Allowed operations, and keys that filterable() doesn't name, work as before.
        QueryResult q = users.newQuery(req().search("name", STARTS_WITH, "an").where("status", IN, List.of("A"))
                .where("email", CONTAINS, "@x").sort("name", DESC).build()).build();
        assertEquals("SELECT u.id AS \"id\", u.name AS \"name\", u.email AS \"email\", u.status AS \"status\","
                + " u.age AS \"age\", u.created_at AS \"createdAt\" FROM users u WHERE (LOWER(u.name) LIKE ? ESCAPE '!')"
                + " AND u.deleted_at IS NULL AND u.status IN (?) AND u.email LIKE ? ESCAPE '!'"
                + " ORDER BY u.name DESC LIMIT 20 OFFSET 0", squash(q.searchQuery()));
    }

    @Test
    void cursorPagesCantSortOnNullableKeys() {
        QueryDefinition users = setup().select("id", "createdAt").nullable("age").orderBy(Sort.desc("createdAt"))
                .tieBreaker("id").cursorPaginate(10).toDefinition();
        assertEquals(List.of("orderBy[0].key: \"age\" can be null, so cursor pages can't sort on it"),
                problems(users, req().sort("age", ASC)));
        // Page numbers may sort on it.
        assertTrue(squash(users.newQuery(req().sort("age", ASC).page(1, 10).build()).build().searchQuery())
                .endsWith("ORDER BY u.age ASC, u.id ASC LIMIT 10 OFFSET 0"));
    }

    @Test
    void cursorValuesMustFitTheirKeysTypes() {
        QueryDefinition users = setup().select("id", "createdAt").orderBy(Sort.desc("createdAt")).tieBreaker("id")
                .cursorPaginate(10).toDefinition();
        Timestamp t = Timestamp.valueOf("2024-06-01 10:00:00");
        Map<String, Object> wrongId = new LinkedHashMap<>();
        wrongId.put("createdAt", t);
        wrongId.put("id", "x' OR 1=1");
        assertEquals(List.of("after: Cursor value for sort key \"id\" must be a whole number."),
                problems(users, req().after(CursorCodec.encode(wrongId))));
        Map<String, Object> wrongTime = new LinkedHashMap<>();
        wrongTime.put("createdAt", "yesterday");
        wrongTime.put("id", 3);
        assertEquals(List.of("before: Cursor value for sort key \"createdAt\" must be a date-time like"
                + " 2024-06-01T10:30:00."), problems(users, req().before(CursorCodec.encode(wrongTime))));
    }

    @Test
    void cursorsNeedATieBreaker() {
        Map<String, Object> last = new LinkedHashMap<>();
        last.put("createdAt", Timestamp.valueOf("2024-06-01 10:00:00"));
        last.put("id", 7L);
        String after = CursorCodec.encode(last);
        QueryDefinition pagesOnly = setup().orderBy(Sort.desc("createdAt"), Sort.desc("id")).toDefinition();
        assertEquals(List.of("after: this query has no cursor pages; use page"), problems(pagesOnly, req().after(after)));
        assertEquals(List.of("before: this query has no cursor pages; use page"), problems(pagesOnly, req().before(after)));
        // With a tie-breaker, a definition with page numbers takes cursors too.
        QueryDefinition both = setup().select("id").orderBy(Sort.desc("createdAt")).tieBreaker("id").toDefinition();
        assertTrue(squash(both.newQuery(req().after(after).build()).build().searchQuery())
                .endsWith("(u.created_at < ? OR (u.created_at = ? AND u.id < ?)) ORDER BY u.created_at DESC, u.id DESC"
                        + " LIMIT 21 OFFSET 0"));
    }

    @Test
    void pageNumbersCanOnlySkipSoManyRows() {
        assertEquals(List.of("page: must be at most 501 with size 20 (at most 10000 rows can be skipped)"),
                problems(USERS, req().page(502, null)));
        assertTrue(squash(USERS.newQuery(req().page(501, null).build()).build().searchQuery())
                .endsWith("LIMIT 20 OFFSET 10000"));
        assertEquals(List.of("page: must be at most 101 with size 100 (at most 10000 rows can be skipped)"),
                problems(USERS, req().page(Integer.MAX_VALUE, 100)));

        QueryDefinition firstOnly = setup().requestLimits(RequestLimits.DEFAULT.withMaxOffset(0)).toDefinition();
        assertEquals(List.of("page: must be at most 1 with size 20 (at most 0 rows can be skipped)"),
                problems(firstOnly, req().page(2, null)));
        assertThrows(IllegalArgumentException.class, () -> RequestLimits.DEFAULT.withMaxOffset(-1));
        assertEquals(new RequestLimits(20, 100, 20, 100, 5, 10_000), RequestLimits.DEFAULT);
    }

    @Test
    void decimalsAreCappedAndDatesAcceptWhatRowsHold() {
        QueryDefinition amounts = setup().valueType("age", ValueType.DECIMAL).toDefinition();
        assertEquals(List.of("where[0].value: expected a number with at most 100 digits before and after the decimal"
                + " point, got \"1e999999999\""), problems(amounts, req().where("age", GT, "1e999999999")));
        assertThrows(IllegalArgumentException.class, () -> ValueType.DECIMAL.convert(new BigDecimal("1e-101")));
        assertEquals(new BigDecimal("19.99"), ValueType.DECIMAL.convert("19.99"));

        Timestamp midnight = Timestamp.valueOf("2024-06-01 00:00:00");
        assertEquals(midnight, ValueType.TIMESTAMP.convert(java.time.LocalDate.of(2024, 6, 1)));
        assertEquals(midnight, ValueType.TIMESTAMP.convert(new java.util.Date(midnight.getTime())));
        assertEquals(midnight, ValueType.TIMESTAMP.convert(midnight.toLocalDateTime().atZone(java.time.ZoneId.systemDefault())));
        assertEquals(java.sql.Date.valueOf("2024-06-01"), ValueType.DATE.convert(midnight));
        assertThrows(IllegalArgumentException.class, () -> ValueType.UUID.convert("1-1-1-1-1"));
    }
}
