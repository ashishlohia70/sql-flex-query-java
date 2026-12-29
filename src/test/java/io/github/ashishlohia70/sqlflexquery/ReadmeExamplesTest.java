package io.github.ashishlohia70.sqlflexquery;

import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.github.ashishlohia70.sqlflexquery.dialect.PlaceholderStyle;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.github.ashishlohia70.sqlflexquery.TestSql.squash;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Keeps the SQL shown in README.md true. */
class ReadmeExamplesTest {

    static final String USERS = """
            SELECT /*SELECT_COLUMNS*/
            FROM users u
            JOIN departments d ON d.id = u.department_id
            /*WHERE_CLAUSE*/
            /*ORDER_BY*/
            /*LIMIT_CLAUSE*/
            """;

    // ---- Top of the page and "A data-table endpoint in Spring Boot" ---------------------------
    // The definitions are FrameworkIntegrationTest's, which runs them on Spring and Hibernate.

    @Test
    void heroAndDataTableEndpoint() {
        QueryResult q = FrameworkIntegrationTest.USERS.newQuery(QueryRequest.decodeQueryString(
                        "search[name]=ann&filter[status][in]=ACTIVE,PENDING&sort=-createdAt&page=2&size=25"))
                .where(Criteria.eq("tenantId", 42L))
                .build();
        assertEquals(squash("""
                SELECT u.id AS "id", u.name AS "name", u.email AS "email", d.name AS "department",
                       u.status AS "status", u.created_at AS "createdAt"
                FROM users u
                JOIN departments d ON d.id = u.department_id
                WHERE (LOWER(u.name) LIKE ? ESCAPE '!') AND u.status IN (?, ?) AND u.tenant_id = ?
                ORDER BY u.created_at DESC, u.id DESC
                LIMIT 25 OFFSET 25
                """), squash(q.searchQuery()));
        assertEquals("[%ann%, ACTIVE, PENDING, 42]", q.params().toString());
        assertTrue(squash(q.countQuery()).startsWith("SELECT COUNT(1) AS count FROM users u JOIN departments d"));
    }

    @Test
    void offsetPageJson() throws Exception {
        QueryResult q = FrameworkIntegrationTest.USERS.newQuery(QueryRequest.decodeQueryString("page=2&size=25")).build();
        OffsetPage<Map<String, Object>> page = OffsetPage.build(List.of(Map.of("id", 42)), 26, q);
        assertEquals("{\"items\":[{\"id\":42}],\"page\":2,\"size\":25,\"total\":26,\"totalPages\":2,"
                + "\"hasNextPage\":false,\"hasPreviousPage\":true}", new ObjectMapper().writeValueAsString(page));
    }

    // "Tell the front end what it may ask for". The README orders some fields for reading, so this
    // compares JSON trees (field order ignored, everything else exact).
    @Test
    void usersDescriptionJson() throws Exception {
        ObjectMapper json = new ObjectMapper();
        assertEquals(json.readTree("""
                {
                  "keys": [
                    {"key": "createdAt", "type": "TIMESTAMP", "sortable": true, "nullable": false,
                     "operations": ["EQ", "NEQ", "GT", "LT", "GTE", "LTE", "IN", "NULL", "NOT_NULL", "BETWEEN"]},
                    {"key": "department", "type": null, "sortable": true, "nullable": false,
                     "operations": ["EQ", "NEQ", "GT", "LT", "GTE", "LTE", "IN", "NULL", "NOT_NULL", "BETWEEN", "CONTAINS", "STARTS_WITH", "ENDS_WITH"]},
                    {"key": "email", "type": null, "sortable": true, "nullable": false,
                     "operations": ["EQ", "NEQ", "GT", "LT", "GTE", "LTE", "IN", "NULL", "NOT_NULL", "BETWEEN", "CONTAINS", "STARTS_WITH", "ENDS_WITH"]},
                    {"key": "id", "type": "LONG", "sortable": true, "nullable": false,
                     "operations": ["EQ", "NEQ", "GT", "LT", "GTE", "LTE", "IN", "NULL", "NOT_NULL", "BETWEEN"]},
                    {"key": "name", "type": null, "sortable": true, "nullable": false,
                     "operations": ["EQ", "NEQ", "GT", "LT", "GTE", "LTE", "IN", "NULL", "NOT_NULL", "BETWEEN", "CONTAINS", "STARTS_WITH", "ENDS_WITH"]},
                    {"key": "status", "type": null, "sortable": true, "nullable": false,
                     "operations": ["EQ", "NEQ", "GT", "LT", "GTE", "LTE", "IN", "NULL", "NOT_NULL", "BETWEEN", "CONTAINS", "STARTS_WITH", "ENDS_WITH"]}
                  ],
                  "selectable": true,
                  "select": ["id", "name", "email", "department", "status", "createdAt"],
                  "orderBy": [{"key": "createdAt", "direction": "DESC"}],
                  "tieBreaker": "id",
                  "paging": "OFFSET",
                  "size": 20,
                  "limits": {"defaultPageSize": 20, "maxPageSize": 100, "maxConditions": 20, "maxListValues": 100,
                             "maxSortTerms": 5, "maxOffset": 10000}
                }
                """), json.readTree(json.writeValueAsString(FrameworkIntegrationTest.USERS.describe())));
    }

    // ---- "Next to Hibernate and Spring Data JPA" ------------------------------------------------

    @Test
    void hibernateEntitySearch() {
        QueryResult q = FrameworkIntegrationTest.SEARCH.newQuery(QueryRequest.decodeQueryString(
                "search[name]=ann&filter[createdAt][gte]=2024-02-01&size=2")).build();
        assertEquals(squash("""
                SELECT u.*
                FROM users u
                JOIN departments d ON d.id = u.department_id
                WHERE (LOWER(u.name) LIKE :p1 ESCAPE '!') AND u.created_at >= :p2
                ORDER BY u.created_at DESC, u.id DESC
                LIMIT 2 OFFSET 0
                """), squash(q.searchQuery()));
        assertEquals(squash("""
                SELECT COUNT(1) AS count FROM (SELECT u.*
                  FROM users u
                  JOIN departments d ON d.id = u.department_id
                  WHERE (LOWER(u.name) LIKE :p1 ESCAPE '!') AND u.created_at >= :p2) sfq_count
                """), squash(q.countQuery()));
        assertEquals(List.of("p1", "p2"), List.copyOf(q.namedCountParams().keySet()));
    }

    @Test
    void templatesKeepTheirOwnNamedParameters() {
        QueryResult q = FrameworkIntegrationTest.CUSTOMERS.newQuery(QueryRequest.decodeQueryString(
                "filter[recentOrders][gte]=2&sort=-recentSpend,id")).build();
        assertEquals(squash("""
                SELECT u.id AS "id", u.name AS "name", COALESCE(o.n, 0) AS "recentOrders", COALESCE(o.spent, 0) AS "recentSpend"
                FROM users u
                LEFT JOIN (SELECT user_id, COUNT(*) AS n, SUM(total) AS spent
                           FROM orders WHERE created_at >= :since GROUP BY user_id) o
                  ON o.user_id = u.id
                WHERE COALESCE(o.n, 0) >= :p1
                ORDER BY COALESCE(o.spent, 0) DESC, u.id ASC
                LIMIT 20 OFFSET 0
                """), squash(q.searchQuery()));
        assertEquals(Map.of("p1", 2), q.namedParams());
        assertTrue(q.countQuery().contains(":since"));
    }

    // ---- Quick start -----------------------------------------------------------------------------

    private static QueryResult quickStart(String dialect) {
        return new QueryBuilder(dialect)
                .baseQuery(USERS)
                .columnMapper(Map.of("id", "u.id", "name", "u.name", "department", "d.name", "status", "u.status",
                        "createdAt", "u.created_at"))
                .select("id", "name", "department", "createdAt")
                .textSearch(Criteria.contains("name", "ann").ignoringCase(),
                        Criteria.contains("department", "ann").ignoringCase())
                .where(Criteria.in("status", List.of("ACTIVE", "PENDING")),
                        Criteria.gte("createdAt", LocalDate.of(2024, 1, 1)))
                .orderBy(Sort.desc("createdAt"))
                .paginate(2, 20)
                .build();
    }

    @Test
    void quickStart() {
        QueryResult pg = quickStart("postgres");
        assertEquals(squash("""
                SELECT u.id AS "id", u.name AS "name", d.name AS "department", u.created_at AS "createdAt"
                FROM users u
                JOIN departments d ON d.id = u.department_id
                WHERE (LOWER(u.name) LIKE ? ESCAPE '!' OR LOWER(d.name) LIKE ? ESCAPE '!')
                  AND u.status IN (?, ?) AND u.created_at >= ?
                ORDER BY u.created_at DESC
                LIMIT 20 OFFSET 20
                """), squash(pg.searchQuery()));
        assertEquals("[%ann%, %ann%, ACTIVE, PENDING, 2024-01-01]", pg.params().toString());
        assertEquals(squash("""
                SELECT COUNT(1) AS count
                FROM users u
                JOIN departments d ON d.id = u.department_id
                WHERE (LOWER(u.name) LIKE ? ESCAPE '!' OR LOWER(d.name) LIKE ? ESCAPE '!')
                  AND u.status IN (?, ?) AND u.created_at >= ?
                """), squash(pg.countQuery()));
        assertEquals(pg.params(), pg.countParams());

        assertEquals(squash("""
                SELECT u.id AS [id], u.name AS [name], d.name AS [department], u.created_at AS [createdAt]
                FROM users u
                JOIN departments d ON d.id = u.department_id
                WHERE (LOWER(u.name) LIKE ? ESCAPE '!' OR LOWER(d.name) LIKE ? ESCAPE '!')
                  AND u.status IN (?, ?) AND u.created_at >= ?
                ORDER BY u.created_at DESC OFFSET 20 ROWS FETCH NEXT 20 ROWS ONLY
                """), squash(quickStart("mssql").searchQuery()));
    }

    // ---- "Filtering inside JSON columns" ---------------------------------------------------------

    @Test
    void jsonColumns() {
        DialectHelpers h = DialectHelpers.of("postgres");
        QueryResult q = new QueryBuilder("postgres")
                .baseQuery("SELECT /*SELECT_COLUMNS*/ FROM users u /*WHERE_CLAUSE*/ /*ORDER_BY*/")
                .columnMapper(Map.of(
                        "id", "u.id",
                        "city", h.jsonText("u.profile", "address", "city"),
                        "age", h.jsonNumber("u.profile", "age")))
                .select("id", "city", "age")
                .where(Criteria.eq("city", "Pune"), Criteria.gt("age", 30))
                .orderBy(Sort.desc("age"))
                .build();
        assertEquals(squash("""
                SELECT u.id AS "id", (u.profile #>> '{address,city}') AS "city", (u.profile #>> '{age}')::numeric AS "age"
                FROM users u
                WHERE (u.profile #>> '{address,city}') = ? AND (u.profile #>> '{age}')::numeric > ?
                ORDER BY (u.profile #>> '{age}')::numeric DESC
                """), squash(q.searchQuery()));
        assertEquals(List.of("Pune", 30), q.params());
    }

    static final QueryDefinition USER_SEARCH = new QueryBuilder("postgres")
            .baseQuery(USERS)
            .columnMapper(Map.of("id", "u.id", "name", "u.name", "department", "d.name", "createdAt", "u.created_at",
                    "deletedAt", "u.deleted_at"))
            .select("id", "name", "department")
            .where(Criteria.isNull("deletedAt"))
            .orderBy(Sort.desc("createdAt"))
            .toDefinition();

    static QueryResult search(String status, String sort, int page) {
        QueryBuilder q = USER_SEARCH.newQuery();
        if (status != null) q.where(Criteria.eq("status", status));
        if (sort != null) q.orderBy(Sort.asc(sort));
        return q.paginate(page, 20).build();
    }

    @Test
    void sharedDefinition() {
        QueryResult q = search("ACTIVE", "name", 3);
        assertEquals(squash("""
                SELECT u.id AS "id", u.name AS "name", d.name AS "department"
                FROM users u
                JOIN departments d ON d.id = u.department_id
                WHERE u.deleted_at IS NULL AND "status" = ?
                ORDER BY u.name ASC
                LIMIT 20 OFFSET 40
                """), squash(q.searchQuery()));
        assertEquals(List.of("ACTIVE"), q.params());
        assertTrue(search(null, null, 1).searchQuery().contains("ORDER BY u.created_at DESC"));
    }

    static final QueryDefinition USER_API = new QueryBuilder("postgres")
            .baseQuery(USERS)
            .columnMapper(Map.of("id", "u.id", "name", "u.name", "department", "d.name", "age", "u.age",
                    "createdAt", "u.created_at", "tenantId", "u.tenant_id"))
            .hidden("tenantId")
            .valueTypes(Map.of("age", ValueType.INTEGER, "createdAt", ValueType.TIMESTAMP))
            .toDefinition();

    static final String REQUEST_JSON = """
            {
              "select": ["id", "name", "department"],
              "textSearch": [
                {"key": "name", "operation": "CONTAINS", "value": "ann", "ignoreCase": true},
                {"key": "department", "operation": "CONTAINS", "value": "ann", "ignoreCase": true}
              ],
              "where": [
                {"key": "age", "operation": "GTE", "value": "30"},
                {"key": "createdAt", "operation": "BETWEEN", "value": ["2024-01-01", "2025-01-01"]}
              ],
              "orderBy": [{"key": "createdAt", "direction": "DESC"}],
              "page": 2,
              "size": 20
            }
            """;

    @Test
    void requestInputReadByJackson() throws Exception {
        QueryRequest request = new ObjectMapper().readValue(REQUEST_JSON, QueryRequest.class);
        QueryResult q = USER_API.newQuery(request).where(Criteria.eq("tenantId", 7L)).build();
        assertEquals(squash("""
                SELECT u.id AS "id", u.name AS "name", d.name AS "department"
                FROM users u
                JOIN departments d ON d.id = u.department_id
                WHERE (LOWER(u.name) LIKE ? ESCAPE '!' OR LOWER(d.name) LIKE ? ESCAPE '!')
                  AND u.age >= ? AND (u.created_at >= ? AND u.created_at < ?) AND u.tenant_id = ?
                ORDER BY u.created_at DESC
                LIMIT 20 OFFSET 20
                """), squash(q.searchQuery()));
        assertEquals(List.of("%ann%", "%ann%", 30, Timestamp.valueOf("2024-01-01 00:00:00"),
                Timestamp.valueOf("2025-01-01 00:00:00"), 7L), q.params());
        assertEquals("[%ann%, %ann%, 30, 2024-01-01 00:00:00.0, 2025-01-01 00:00:00.0, 7]", q.params().toString());

        QueryRequest bad = new ObjectMapper().readValue("""
                {"where": [{"key": "salary", "operation": "GT", "value": 1},
                           {"key": "age", "operation": "GTE", "value": "thirty"}],
                 "size": 500}
                """, QueryRequest.class);
        QueryRequestException e = assertThrows(QueryRequestException.class, () -> USER_API.newQuery(bad));
        assertEquals(List.of("where[0].key: unknown key \"salary\"",
                        "where[1].value: expected a whole number, got \"thirty\"",
                        "size: must be between 1 and 100"),
                e.problems().stream().map(QueryRequestException.Problem::toString).toList());

        // Enum names are read by Jackson: an unknown one fails there, and lower case needs a flag.
        String lowerCase = "{\"where\": [{\"key\": \"age\", \"operation\": \"gte\", \"value\": 30}]}";
        assertThrows(InvalidFormatException.class, () -> new ObjectMapper().readValue(lowerCase, QueryRequest.class));
        ObjectMapper lenient = JsonMapper.builder().enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS).build();
        assertEquals(Operation.GTE, lenient.readValue(lowerCase, QueryRequest.class).where().get(0).operation());
    }

    @Test
    void requestInputFromAUrl() throws Exception {
        // Spring: @RequestParam MultiValueMap<String, String>; servlets: request.getParameterMap().
        QueryResult fromUrl = USER_API.newQuery(QueryRequest.decodeQueryString(
                        "select=id,name,department&search[name]=ann&search[department]=ann&filter[age][gte]=30"
                        + "&filter[createdAt][between]=2024-01-01,2025-01-01&sort=-createdAt&page=2&size=20"))
                .where(Criteria.eq("tenantId", 7L))
                .build();
        QueryResult fromJson = USER_API.newQuery(new ObjectMapper().readValue(REQUEST_JSON, QueryRequest.class))
                .where(Criteria.eq("tenantId", 7L))
                .build();
        assertEquals(fromJson.searchQuery(), fromUrl.searchQuery());
        assertEquals(fromJson.params(), fromUrl.params());

        QueryRequestException e = assertThrows(QueryRequestException.class, () -> USER_API.newQuery(
                QueryRequest.decodeQueryString("filter[salary][gt]=1&filter[age][gte]=thirty&filter[name][like]=a%25"
                        + "&sort=-tenantId&size=500")));
        assertEquals(List.of("filter[salary][gt]: unknown key \"salary\"",
                        "filter[age][gte]: expected a whole number, got \"thirty\"",
                        "filter[name][like]: LIKE patterns aren't accepted; use contains, startsWith or endsWith",
                        "sort: unknown key \"tenantId\"",
                        "size: must be between 1 and 100"),
                e.problems().stream().map(QueryRequestException.Problem::toString).toList());
    }

    @Test
    void groupByHaving() {
        QueryResult q = new QueryBuilder("mysql")
                .baseQuery("""
                        SELECT /*SELECT_COLUMNS*/
                        FROM orders o
                        /*WHERE_CLAUSE*/
                        GROUP BY o.customer_id
                        /*HAVING_CLAUSE*/
                        /*ORDER_BY*/
                        /*LIMIT_CLAUSE*/
                        """)
                .columnMapper(Map.of("customerId", "o.customer_id", "orders", "COUNT(*)", "revenue", "SUM(o.amount)"))
                .select("customerId", "orders", "revenue")
                .where(Criteria.eq("status", "PAID"))
                .having(Criteria.gt("orders", 5), Criteria.gte("revenue", 1000))
                .orderBy(Sort.desc("revenue"))
                .paginate(1, 50)
                .modifyCountQuery(sql -> "SELECT COUNT(1) AS count FROM (" + sql + ") t")
                .build();
        assertEquals(squash("""
                SELECT o.customer_id AS `customerId`, COUNT(*) AS `orders`, SUM(o.amount) AS `revenue`
                FROM orders o
                WHERE `status` = ?
                GROUP BY o.customer_id
                HAVING COUNT(*) > ? AND SUM(o.amount) >= ?
                ORDER BY SUM(o.amount) DESC
                LIMIT 50 OFFSET 0
                """), squash(q.searchQuery()));
        assertEquals("SELECT COUNT(1) AS count FROM (SELECT 1 FROM orders o WHERE `status` = ? GROUP BY o.customer_id"
                + " HAVING COUNT(*) > ? AND SUM(o.amount) >= ?) t", squash(q.countQuery()));
    }

    @Test
    void writeStatements() {
        DialectHelpers h = DialectHelpers.of("postgres");
        Map<String, Object> ann = new LinkedHashMap<>();
        ann.put("name", "Ann");
        ann.put("email", "ann@example.com");
        Map<String, Object> bob = new LinkedHashMap<>();
        bob.put("name", "Bob");
        bob.put("email", "bob@example.com");

        assertEquals("INSERT INTO \"users\" (\"name\", \"email\") VALUES (?, ?), (?, ?) RETURNING \"id\"",
                h.insertInto("users").rows(List.of(ann, bob)).returning("id").build().sql());
        assertEquals("UPDATE \"users\" SET \"status\" = ?, \"updated_at\" = ? WHERE \"last_login\" < ? AND \"role\" <> ?",
                h.update("users").set("status", "ARCHIVED").set("updated_at", "now")
                        .where(Criteria.lt("last_login", "cutoff"), Criteria.neq("role", "ADMIN")).build().sql());
        assertEquals("DELETE FROM \"sessions\" WHERE \"expires_at\" < ?",
                h.deleteFrom("sessions").where(Criteria.lt("expires_at", "now")).build().sql());

        DialectHelpers pg = DialectHelpers.of("postgres", PlaceholderStyle.NATIVE);
        Map<String, String> mapper = Map.of("firstName", "first_name");
        DialectHelpers.SetClause set = pg.buildSetClause(Map.of("firstName", "Jo"), mapper, 1);
        List<Object> params = new ArrayList<>(set.params());
        DialectHelpers.WhereClause where = pg.buildWhereClause(List.of(Criteria.eq("id", 42)), List.of(), mapper, params);
        assertEquals("UPDATE users SET first_name = $1 WHERE \"id\" = $2", "UPDATE users SET " + set.setClause() + where.clause());
        assertEquals(List.of("Jo", 42), params);
    }

    static final QueryDefinition ORDERS = new QueryBuilder("postgres")
            .baseQuery("SELECT /*SELECT_COLUMNS*/ FROM orders o /*WHERE_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/")
            .columnMapper(Map.of("id", "o.id", "createdAt", "o.created_at", "total", "o.total", "status", "o.status"))
            .select("id", "createdAt", "total")
            .where(Criteria.eq("status", "PAID"))
            .orderBy(Sort.desc("createdAt"), Sort.desc("id"))
            .toDefinition();

    @Test
    void cursorSecondPage() {
        String after = CursorCodec.encode(Map.of("createdAt", "2024-06-01", "id", 3));
        QueryResult q = ORDERS.newQuery()
                .cursorPaginate(20, Cursor.of(after, null))
                .build();
        assertEquals(squash("""
                SELECT o.id AS "id", o.created_at AS "createdAt", o.total AS "total"
                FROM orders o
                WHERE o.status = ? AND (o.created_at < ? OR (o.created_at = ? AND o.id < ?))
                ORDER BY o.created_at DESC, o.id DESC
                LIMIT 21 OFFSET 0
                """), squash(q.searchQuery()));
    }

    // ---- "Cursor pages from a request body" -----------------------------------------------------

    static final QueryDefinition ORDER_SEARCH = new QueryBuilder("postgres")
            .baseQuery("""
                    SELECT /*SELECT_COLUMNS*/
                    FROM orders o
                    JOIN customers c ON c.id = o.customer_id
                    /*WHERE_CLAUSE*/
                    /*ORDER_BY*/
                    /*LIMIT_CLAUSE*/
                    """)
            .columnMapper(Map.of("id", "o.id", "createdAt", "o.created_at", "total", "o.total",
                    "status", "o.status", "customer", "c.name"))
            .valueTypes(Map.of("id", ValueType.LONG, "total", ValueType.DECIMAL, "createdAt", ValueType.TIMESTAMP))
            .select("id", "createdAt", "customer", "total", "status")
            .orderBy(Sort.desc("createdAt"))
            .tieBreaker("id")
            .cursorPaginate(20)
            .toDefinition();

    static final String FIRST_PAGE_BODY = """
            {
              "textSearch": [{"key": "customer", "operation": "CONTAINS", "value": "acme", "ignoreCase": true}],
              "where": [
                {"key": "status", "operation": "IN", "value": ["PAID", "SHIPPED"]},
                {"key": "total", "operation": "GTE", "value": "50"}
              ],
              "size": 20
            }
            """;

    static final String NEXT_CURSOR = "eyJjcmVhdGVkQXQiOnsiJHRpbWVzdGFtcCI6IjIwMjQtMDUtMzFUMTU6MTUifSwiaWQiOjUwMDF9";

    static final String NEXT_PAGE_BODY = """
            {
              "textSearch": [{"key": "customer", "operation": "CONTAINS", "value": "acme", "ignoreCase": true}],
              "where": [
                {"key": "status", "operation": "IN", "value": ["PAID", "SHIPPED"]},
                {"key": "total", "operation": "GTE", "value": "50"}
              ],
              "size": 20,
              "after": "eyJjcmVhdGVkQXQiOnsiJHRpbWVzdGFtcCI6IjIwMjQtMDUtMzFUMTU6MTUifSwiaWQiOjUwMDF9"
            }
            """;

    private static QueryResult orderSearch(String body) throws Exception {
        return ORDER_SEARCH.newQuery(new ObjectMapper().readValue(body, QueryRequest.class)).build();
    }

    @Test
    void cursorPagesFromARequestBody() throws Exception {
        // First page: no cursor, but a cursor page because the definition calls cursorPaginate(20).
        QueryResult first = orderSearch(FIRST_PAGE_BODY);
        assertTrue(squash(first.searchQuery()).endsWith("ORDER BY o.created_at DESC, o.id DESC LIMIT 21 OFFSET 0"));
        assertEquals("[%acme%, PAID, SHIPPED, 50]", first.params().toString());

        // 21 rows, newest first, one an hour: the 20th (id 5001, 2024-05-31 15:15) becomes nextCursor.
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", 5020L - i);
            row.put("createdAt", Timestamp.valueOf(LocalDate.of(2024, 6, 1).atTime(10, 15).minusHours(i)));
            rows.add(row);
        }
        CursorPage<Map<String, Object>> page = CursorPage.build(rows, first);
        assertEquals(20, page.items().size());
        assertTrue(page.hasNextPage());
        assertEquals(false, page.hasPreviousPage());
        assertEquals(null, page.prevCursor());
        assertEquals(NEXT_CURSOR, page.nextCursor());
        assertTrue(NEXT_PAGE_BODY.contains("\"after\": \"" + page.nextCursor() + "\""));

        QueryResult next = orderSearch(NEXT_PAGE_BODY);
        assertEquals(squash("""
                SELECT o.id AS "id", o.created_at AS "createdAt", c.name AS "customer", o.total AS "total", o.status AS "status"
                FROM orders o
                JOIN customers c ON c.id = o.customer_id
                WHERE (LOWER(c.name) LIKE ? ESCAPE '!') AND o.status IN (?, ?) AND o.total >= ?
                  AND (o.created_at < ? OR (o.created_at = ? AND o.id < ?))
                ORDER BY o.created_at DESC, o.id DESC
                LIMIT 21 OFFSET 0
                """), squash(next.searchQuery()));
        assertEquals("[%acme%, PAID, SHIPPED, 50, 2024-05-31 15:15:00.0, 2024-05-31 15:15:00.0, 5001]",
                next.params().toString());
        // The count leaves the cursor out: the total for the filters.
        assertTrue(!next.countQuery().contains("o.created_at <"));
        assertEquals("[%acme%, PAID, SHIPPED, 50]", next.countParams().toString());

        // Back a page: before flips the comparison and reads ascending.
        QueryResult back = orderSearch(NEXT_PAGE_BODY.replace("\"after\"", "\"before\""));
        assertTrue(squash(back.searchQuery()).contains("AND (o.created_at > ? OR (o.created_at = ? AND o.id > ?))"
                + " ORDER BY o.created_at ASC, o.id ASC LIMIT 21 OFFSET 0"), back.searchQuery());
    }

    @Test
    void cursorRequestBodyErrors() throws Exception {
        assertEquals("page: can't be combined with a cursor (after or before)",
                cursorProblem("{\"after\": \"" + NEXT_CURSOR + "\", \"page\": 2}"));
        assertEquals("before: send either after or before, not both",
                cursorProblem("{\"after\": \"" + NEXT_CURSOR + "\", \"before\": \"" + NEXT_CURSOR + "\"}"));
        assertEquals("after: Cursor is missing a value for sort key \"total\". Was it created with a different orderBy?",
                cursorProblem("{\"after\": \"" + NEXT_CURSOR + "\", \"orderBy\": [{\"key\": \"total\", \"direction\": \"DESC\"}]}"));
        assertEquals("after: Invalid cursor", cursorProblem("{\"after\": \"" + NEXT_CURSOR.substring(0, 20) + "\"}"));
        String editedId = CursorCodec.encode(Map.of("createdAt", Timestamp.valueOf("2024-05-31 15:15:00"), "id", "abc"));
        assertEquals("after: Cursor value for sort key \"id\" must be a whole number.",
                cursorProblem("{\"after\": \"" + editedId + "\"}"));
    }

    private static String cursorProblem(String body) throws Exception {
        QueryRequest request = new ObjectMapper().readValue(body, QueryRequest.class);
        QueryRequestException e = assertThrows(QueryRequestException.class, () -> ORDER_SEARCH.newQuery(request));
        assertEquals(1, e.problems().size(), e.problems().toString());
        return e.problems().get(0).toString();
    }
}
