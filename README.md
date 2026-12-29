# sql-flex-query

**Dynamic SQL for Java, without giving up SQL.** Add search, filters, sorting, pagination and a total count to any query you write. It's injection-safe, runs on seven databases, and has zero dependencies. Use it on its own, or next to Hibernate, JPA and Spring.

[![Maven Central](https://img.shields.io/maven-central/v/io.github.ashishlohia70/sql-flex-query)](https://central.sonatype.com/artifact/io.github.ashishlohia70/sql-flex-query)
[![CI](https://github.com/ashishlohia70/sql-flex-query-java/actions/workflows/ci.yml/badge.svg)](https://github.com/ashishlohia70/sql-flex-query-java/actions/workflows/ci.yml)
![Java 17+](https://img.shields.io/badge/Java-17%2B-blue)
![Runtime dependencies: none](https://img.shields.io/badge/runtime%20dependencies-none-brightgreen)
![Databases: 7](https://img.shields.io/badge/databases-7-informational)
![License: MIT](https://img.shields.io/badge/license-MIT-green)

```
GET /api/users?search[name]=ann&filter[status][in]=ACTIVE,PENDING&sort=-createdAt&page=2&size=25
```

```java
QueryResult q = USERS.newQuery(params)               // checked against the keys you allow
    .where(Criteria.eq("tenantId", user.tenantId()))  // plus filters of your own
    .build();
```

```sql
SELECT u.id AS "id", u.name AS "name", u.email AS "email", d.name AS "department",
       u.status AS "status", u.created_at AS "createdAt"
FROM users u
JOIN departments d ON d.id = u.department_id
WHERE (LOWER(u.name) LIKE ? ESCAPE '!') AND u.status IN (?, ?) AND u.tenant_id = ?
ORDER BY u.created_at DESC, u.id DESC
LIMIT 25 OFFSET 25
```

You also get the bind values `[%ann%, ACTIVE, PENDING, 42]` and a matching `COUNT` query for the total. Run them with whatever runs your SQL today: JDBC, Spring `JdbcClient`, Hibernate, or anything else.

## Why sql-flex-query?

Almost every business application has screens like this: a table with a search box, column filters, sortable headers, pages, and a "showing 26–50 of 1,284" footer. Behind each one is a query whose shape changes with every request. The usual ways to build it each have a cost:

- **String concatenation** invites SQL injection and stray `AND`s, and every database spells pagination differently.
- **The JPA Criteria API and Specifications** are verbose, tied to entities, and awkward for joins, aggregates and reports, and you still write the count query separately.
- **A SQL DSL** means learning another API, and usually adding code generation to your build.

sql-flex-query takes a different route. **You keep writing plain SQL** and mark where the dynamic parts go. The library fills them with parameterized clauses written for your database, and returns SQL text plus bind values.

| | |
| --- | --- |
| **Your SQL stays yours** | Joins, CTEs, subqueries, window functions, vendor features: if your database runs it, it can be a template. No entity model required. |
| **Built for data tables** | Search box, filters, sorting, offset or cursor pagination and the total count, from one call. A tie-breaker key keeps pages stable, so no row repeats or goes missing between pages. |
| **Request to query, safely** | Turn URL parameters or a JSON body into a validated query, GraphQL-style. Clients can only use the keys you allow, and only the way you allow (sortable keys, operations per key, page depth), and every mistake is reported in one 400 response. `describe()` gives the front end the same rules, so its controls offer only what the server accepts. |
| **Safe by design** | Values are always bound, never concatenated. Keys are quoted or mapped, user text in `CONTAINS` is escaped, and a missing marker fails loudly instead of dropping a tenant filter. |
| **Seven databases** | PostgreSQL, MySQL, SQLite, SQL Server, Oracle, CockroachDB and Snowflake. Change one string, or detect the database from your `DataSource`. |
| **Fits your stack** | Plain JDBC, Spring `JdbcTemplate` / `JdbcClient` / `NamedParameterJdbcTemplate`, Hibernate and JPA native queries, Spring Data JPA repositories, R2DBC. |
| **Small and predictable** | No runtime dependencies, Java 17+. Query definitions are immutable and thread-safe, so they fit naturally in Spring beans. |

## Contents

- [Installation](#installation)
- [Quick start](#quick-start)
- [Works with your stack](#works-with-your-stack)
- [Use cases](#use-cases)
  - [A data-table endpoint in Spring Boot](#a-data-table-endpoint-in-spring-boot)
  - [Next to Hibernate and Spring Data JPA](#next-to-hibernate-and-spring-data-jpa)
  - [Reports and dashboards](#reports-and-dashboards)
  - [Infinite scroll and large tables](#infinite-scroll-and-large-tables)
  - [Multi-tenant and soft-delete guardrails](#multi-tenant-and-soft-delete-guardrails)
  - [Filtering inside JSON columns](#filtering-inside-json-columns)
  - [One codebase, many databases](#one-codebase-many-databases)
  - [Bulk writes](#bulk-writes)
- [Guide](#guide)
- [Supported databases](#supported-databases)
- [Building and testing](#building-and-testing)

## Installation

It's on Maven Central, needs Java 17 or later, and brings no other jars with it.

Maven:

```xml
<dependency>
  <groupId>io.github.ashishlohia70</groupId>
  <artifactId>sql-flex-query</artifactId>
  <version>1.1.0</version>
</dependency>
```

Gradle:

```kotlin
implementation("io.github.ashishlohia70:sql-flex-query:1.1.0")
```

On the module path its module name is `io.github.ashishlohia70.sqlflexquery`.

## Quick start

Write the query once, with marker comments where the dynamic parts go:

```java
static final String USERS = """
    SELECT /*SELECT_COLUMNS*/
    FROM users u
    JOIN departments d ON d.id = u.department_id
    /*WHERE_CLAUSE*/
    /*ORDER_BY*/
    /*LIMIT_CLAUSE*/
    """;
```

Then build a query for one request:

```java
QueryResult q = new QueryBuilder("postgres")
    .baseQuery(USERS)
    .columnMapper(Map.of(             // API key -> SQL expression
        "id", "u.id",
        "name", "u.name",
        "department", "d.name",
        "status", "u.status",
        "createdAt", "u.created_at"))
    .select("id", "name", "department", "createdAt")
    .textSearch(                       // OR-ed together: the search box
        Criteria.contains("name", "ann").ignoringCase(),
        Criteria.contains("department", "ann").ignoringCase())
    .where(                            // AND-ed together: the filters
        Criteria.in("status", List.of("ACTIVE", "PENDING")),
        Criteria.gte("createdAt", LocalDate.of(2024, 1, 1)))
    .orderBy(Sort.desc("createdAt"))
    .paginate(2, 20)                   // page 2, 20 rows per page
    .build();
```

`q.searchQuery()`:

```sql
SELECT u.id AS "id", u.name AS "name", d.name AS "department", u.created_at AS "createdAt"
FROM users u
JOIN departments d ON d.id = u.department_id
WHERE (LOWER(u.name) LIKE ? ESCAPE '!' OR LOWER(d.name) LIKE ? ESCAPE '!')
  AND u.status IN (?, ?) AND u.created_at >= ?
ORDER BY u.created_at DESC
LIMIT 20 OFFSET 20
```

`q.params()` is `[%ann%, %ann%, ACTIVE, PENDING, 2024-01-01]`. `q.countQuery()` is the same query as `SELECT COUNT(1) AS count ...` without the sort and the page, for the total: run it with `q.countParams()`.

Change `"postgres"` to `"mssql"` and the same code writes SQL Server's syntax:

```sql
SELECT u.id AS [id], u.name AS [name], d.name AS [department], u.created_at AS [createdAt]
FROM users u
JOIN departments d ON d.id = u.department_id
WHERE (LOWER(u.name) LIKE ? ESCAPE '!' OR LOWER(d.name) LIKE ? ESCAPE '!')
  AND u.status IN (?, ?) AND u.created_at >= ?
ORDER BY u.created_at DESC OFFSET 20 ROWS FETCH NEXT 20 ROWS ONLY
```

## Works with your stack

sql-flex-query only writes SQL. It never opens a connection, so it fits beside whatever already runs your queries:

| You run SQL with | Do this |
| --- | --- |
| Plain JDBC | `Jdbc.prepare(connection, q.searchQuery(), q.params())`, then `Jdbc.readRows(resultSet)` |
| Spring `JdbcTemplate` | `jdbcTemplate.queryForList(q.searchQuery(), q.params().toArray())` |
| Spring `JdbcClient` | `jdbcClient.sql(q.searchQuery()).params(q.params()).query(UserRow.class).list()` |
| Spring `NamedParameterJdbcTemplate` | build with `PlaceholderStyle.NAMED`, then `template.queryForList(q.searchQuery(), q.namedParams())` |
| Hibernate, JPA, Spring Data JPA | build with `PlaceholderStyle.NAMED`, then `q.namedParams().forEach(query::setParameter)` on `entityManager.createNativeQuery(...)` |
| R2DBC, Vert.x | build with `PlaceholderStyle.NATIVE` for the database's own `$1` / `@p1` / `:1` |

The query code in the Spring and Hibernate examples below runs in the test suite (`FrameworkIntegrationTest`), against Spring JDBC 7 and Hibernate 7.

**Testing on H2?** Use the `postgres` dialect with `jdbc:h2:mem:test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE`.

## Use cases

### A data-table endpoint in Spring Boot

A typical admin screen shows a table of users with a search box, status filters, sortable columns and pages. The front end sends its state as URL parameters, and one endpoint answers every combination.

Define the query once. A `QueryDefinition` is immutable and thread-safe, so a `static final` field or a singleton bean is fine:

```java
static final QueryDefinition USERS = new QueryBuilder("postgres")
    .baseQuery("""
        SELECT /*SELECT_COLUMNS*/
        FROM users u
        JOIN departments d ON d.id = u.department_id
        /*WHERE_CLAUSE*/
        /*ORDER_BY*/
        /*LIMIT_CLAUSE*/
        """)
    .columnMapper(Map.of(                  // the only keys a request may use
        "id", "u.id",
        "name", "u.name",
        "email", "u.email",
        "department", "d.name",
        "status", "u.status",
        "createdAt", "u.created_at",
        "tenantId", "u.tenant_id"))
    .hidden("tenantId")                    // mapped for your code, unknown to clients
    .valueTypes(Map.of("id", ValueType.LONG, "createdAt", ValueType.TIMESTAMP))
    .select("id", "name", "email", "department", "status", "createdAt")
    .orderBy(Sort.desc("createdAt"))       // default sort
    .tieBreaker("id")                      // ends every sort, so pages never repeat or skip rows
    .toDefinition();
```

The controller turns the parameters into a query, runs it with Spring Boot's auto-configured `JdbcClient`, and returns a page:

```java
record UserRow(long id, String name, String email, String department, String status, LocalDateTime createdAt) {}

// GET /api/users?search[name]=ann&filter[status][in]=ACTIVE,PENDING&sort=-createdAt&page=2&size=25
@GetMapping("/api/users")
OffsetPage<UserRow> users(@RequestParam MultiValueMap<String, String> params,
                          @AuthenticationPrincipal AppUser user) {
    QueryResult q = USERS.newQuery(params)
        .where(Criteria.eq("tenantId", user.tenantId()))   // always applied
        .build();

    List<UserRow> rows = jdbc.sql(q.searchQuery()).params(q.params()).query(UserRow.class).list();
    long total = jdbc.sql(q.countQuery()).params(q.countParams()).query(Long.class).single();
    return OffsetPage.build(rows, total, q);
}
```

That request runs the SQL at the [top of this page](#sql-flex-query). The selected columns are aliased to the keys, so `JdbcClient` maps them straight onto the record. `OffsetPage` serializes to what a table component needs:

```json
{
  "items": [
    {"id": 42, "name": "Ann Lee", "email": "ann@example.com", "department": "Sales",
     "status": "ACTIVE", "createdAt": "2024-01-05T09:30:00"}
  ],
  "page": 2,
  "size": 25,
  "total": 26,
  "totalPages": 2,
  "hasNextPage": false,
  "hasPreviousPage": true
}
```

Turn a bad request into a 400 once, for every endpoint:

```java
@RestControllerAdvice
class QueryRequestErrors {
    @ExceptionHandler(QueryRequestException.class)
    ProblemDetail invalidQuery(QueryRequestException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid query");
        problem.setProperty("errors", e.problems().stream().map(Object::toString).toList());
        return problem;
    }
}
```

Every problem in the request is reported at once, so `?filter[salary][gt]=1&sort=-tenantId` gets:

```
filter[salary][gt]: unknown key "salary"
sort: unknown key "tenantId"
```

The client can't reach `salary` (not mapped) or `tenantId` (hidden): not to select, filter or sort, and not to probe values. Prefer a JSON body? `@RequestBody QueryRequest request` and `USERS.newQuery(request)` accept the same query as JSON. The [request input reference](#request-input-reference) lists the syntax and the rules.

#### Tell the front end what it may ask for

The front end shouldn't have to guess which columns sort or which filters a column takes, and it shouldn't keep its own copy of those rules. Serve the definition's own description:

```java
@GetMapping("/api/users/query")
QueryDescription usersQuery() {
    return USERS.describe();
}
```

```json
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
```

Each key lists what a request may do with it:
- `operations`: what its filters accept. The text matches appear only on text keys, and `search[key]` needs `CONTAINS`.
- `type`: what values are converted to. `null` means a value binds as sent.
- `sortable` and `nullable`: these follow the [per-key rules](#per-key-rules).

The rest gives the defaults (columns, sort, page size) and the limits. If `tieBreaker` is set, `after` / `before` cursor pages work too. Operation names work as they are in URLs (`filter[name][STARTS_WITH]=ann`) as well as in JSON.

A front end can build its filter menus, sortable headers and column picker from this. API documentation can come from the same source. `tenantId`, the SQL expressions and the definition's fixed conditions never appear: the description names only what a request can use, so it's safe to serve.

### Next to Hibernate and Spring Data JPA

Keep Hibernate for what it does well: entities, relationships, writes and simple lookups. When a screen needs a search that changes shape with every request, let sql-flex-query write the SQL and let Hibernate run it. You keep the same `EntityManager`, the same transaction, and get your entities back.

Add the search to an existing Spring Data repository as a custom fragment:

```java
public interface UserRepository extends JpaRepository<User, Long>, UserSearch {}

public interface UserSearch {
    OffsetPage<User> search(Map<String, ?> params);
}

class UserSearchImpl implements UserSearch {          // found by its "Impl" suffix

    private static final QueryDefinition SEARCH = new QueryBuilder("postgres")
        .placeholders(PlaceholderStyle.NAMED)          // :p1, :p2, ... for Hibernate
        .baseQuery("""
            SELECT u.*
            FROM users u
            JOIN departments d ON d.id = u.department_id
            /*WHERE_CLAUSE*/
            /*ORDER_BY*/
            /*LIMIT_CLAUSE*/
            """)
        .columnMapper(Map.of(
            "id", "u.id",
            "name", "u.name",
            "email", "u.email",
            "department", "d.name",
            "status", "u.status",
            "createdAt", "u.created_at"))
        .valueTypes(Map.of("id", ValueType.LONG, "createdAt", ValueType.TIMESTAMP))
        .orderBy(Sort.desc("createdAt"))
        .tieBreaker("id")
        .toDefinition();

    @PersistenceContext
    private EntityManager em;

    @Override
    public OffsetPage<User> search(Map<String, ?> params) {
        QueryResult q = SEARCH.newQuery(params).build();

        Query rows = em.createNativeQuery(q.searchQuery(), User.class);
        q.namedParams().forEach(rows::setParameter);
        Query count = em.createNativeQuery(q.countQuery());
        q.namedCountParams().forEach(count::setParameter);

        @SuppressWarnings("unchecked")
        List<User> users = rows.getResultList();
        return OffsetPage.build(users, ((Number) count.getSingleResult()).longValue(), q);
    }
}
```

A controller can then return `userRepository.search(params).map(UserDto::from)`.

The template writes `SELECT u.*` itself instead of using a `/*SELECT_COLUMNS*/` marker, so Hibernate gets every column the entity maps. The keys are used only to filter and sort, and a request that tries to choose columns is rejected (`select: this query's select list is fixed`). For `?search[name]=ann&filter[createdAt][gte]=2024-02-01&size=2` it runs:

```sql
SELECT u.*
FROM users u
JOIN departments d ON d.id = u.department_id
WHERE (LOWER(u.name) LIKE :p1 ESCAPE '!') AND u.created_at >= :p2
ORDER BY u.created_at DESC, u.id DESC
LIMIT 2 OFFSET 0
```

The count query can't replace a fixed select list, so it counts the rows of the query in a derived table:

```sql
SELECT COUNT(1) AS count FROM (SELECT u.*
  FROM users u
  JOIN departments d ON d.id = u.department_id
  WHERE (LOWER(u.name) LIKE :p1 ESCAPE '!') AND u.created_at >= :p2) sfq_count
```

**Mixing in your own parameters.** Hibernate and Spring's `NamedParameterJdbcTemplate` don't allow `?` and `:name` in the same statement. With `PlaceholderStyle.NAMED`, your template can keep named parameters of its own next to the generated `:p1`, `:p2`. For example, here is a customer table with "orders in the last 90 days" columns that clients can filter and sort on:

```java
static final QueryDefinition CUSTOMERS = new QueryBuilder("postgres")
    .placeholders(PlaceholderStyle.NAMED)
    .baseQuery("""
        SELECT /*SELECT_COLUMNS*/
        FROM users u
        LEFT JOIN (SELECT user_id, COUNT(*) AS n, SUM(total) AS spent
                   FROM orders WHERE created_at >= :since GROUP BY user_id) o
          ON o.user_id = u.id
        /*WHERE_CLAUSE*/
        /*ORDER_BY*/
        /*LIMIT_CLAUSE*/
        """)
    .columnMapper(Map.of(
        "id", "u.id",
        "name", "u.name",
        "recentOrders", "COALESCE(o.n, 0)",
        "recentSpend", "COALESCE(o.spent, 0)"))
    .valueTypes(Map.of("recentOrders", ValueType.INTEGER, "recentSpend", ValueType.DECIMAL))
    .select("id", "name", "recentOrders", "recentSpend")
    .toDefinition();

// ?filter[recentOrders][gte]=2&sort=-recentSpend,id
QueryResult q = CUSTOMERS.newQuery(params).build();

Query query = em.createNativeQuery(q.searchQuery(), Tuple.class);    // Hibernate / JPA
q.namedParams().forEach(query::setParameter);
query.setParameter("since", LocalDate.now().minusDays(90));
List<Tuple> rows = query.getResultList();                          // rows.get(0).get("recentSpend")

Map<String, Object> values = new HashMap<>(q.namedParams());       // or Spring's NamedParameterJdbcTemplate
values.put("since", LocalDate.now().minusDays(90));
List<Map<String, Object>> sameRows = namedJdbc.queryForList(q.searchQuery(), values);
```

```sql
SELECT u.id AS "id", u.name AS "name", COALESCE(o.n, 0) AS "recentOrders", COALESCE(o.spent, 0) AS "recentSpend"
FROM users u
LEFT JOIN (SELECT user_id, COUNT(*) AS n, SUM(total) AS spent
           FROM orders WHERE created_at >= :since GROUP BY user_id) o
  ON o.user_id = u.id
WHERE COALESCE(o.n, 0) >= :p1
ORDER BY COALESCE(o.spent, 0) DESC, u.id ASC
LIMIT 20 OFFSET 0
```

The count query contains `:since` too, so bind it there as well. Without parameters of your own, the default `?` also works with Hibernate: bind `q.params().get(i)` to position `i + 1`.

### Reports and dashboards

Aggregates are where entity-based query builders struggle most, and where SQL templates feel natural. Add a `/*HAVING_CLAUSE*/` marker after `GROUP BY`, and map aggregate keys to their expressions:

```java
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
    .columnMapper(Map.of(
        "customerId", "o.customer_id",
        "orders", "COUNT(*)",
        "revenue", "SUM(o.amount)"))
    .select("customerId", "orders", "revenue")
    .where(Criteria.eq("status", "PAID"))
    .having(Criteria.gt("orders", 5), Criteria.gte("revenue", 1000))
    .orderBy(Sort.desc("revenue"))
    .paginate(1, 50)
    .modifyCountQuery(sql -> "SELECT COUNT(1) AS count FROM (" + sql + ") t")
    .build();
```

```sql
SELECT o.customer_id AS `customerId`, COUNT(*) AS `orders`, SUM(o.amount) AS `revenue`
FROM orders o
WHERE `status` = ?
GROUP BY o.customer_id
HAVING COUNT(*) > ? AND SUM(o.amount) >= ?
ORDER BY SUM(o.amount) DESC
LIMIT 50 OFFSET 0
```

With `GROUP BY`, a plain `COUNT(1)` would count inside each group. `modifyCountQuery` wraps the query instead (its select slot becomes `1`), giving `SELECT COUNT(1) AS count FROM (SELECT 1 FROM orders o WHERE ... GROUP BY ... HAVING ...) t`: the number of groups. Requests can filter aggregates too: `having[orders][gt]=5` in a URL, or `"having": [...]` in JSON.

### Infinite scroll and large tables

Offset pagination slows down on deep pages, because the database still reads every row it skips. Cursor (keyset) pagination seeks past the last row the client saw instead, so page 5,000 costs the same as page 1, and pages stay stable while rows are inserted. It works on every dialect, with mixed `ASC`/`DESC` sorts:

```java
static final QueryDefinition ORDERS = new QueryBuilder("postgres")
    .baseQuery("SELECT /*SELECT_COLUMNS*/ FROM orders o /*WHERE_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/")
    .columnMapper(Map.of("id", "o.id", "createdAt", "o.created_at", "total", "o.total", "status", "o.status"))
    .select("id", "createdAt", "total")
    .where(Criteria.eq("status", "PAID"))
    .orderBy(Sort.desc("createdAt"), Sort.desc("id"))   // end with a unique column
    .toDefinition();

@GetMapping("/api/orders")
CursorPage<Map<String, Object>> orders(@RequestParam(required = false) String after,
                                       @RequestParam(required = false) String before) {
    QueryResult q = ORDERS.newQuery()
        .cursorPaginate(20, Cursor.of(after, before))    // both empty: the first page
        .build();
    List<Map<String, Object>> rows = jdbcTemplate.queryForList(q.searchQuery(), q.params().toArray());
    return CursorPage.build(rows, q);
}
```

The response carries `items`, `hasNextPage`, `hasPreviousPage`, `nextCursor` and `prevCursor`. Send `nextCursor` back as `after` for the next page:

```sql
SELECT o.id AS "id", o.created_at AS "createdAt", o.total AS "total"
FROM orders o
WHERE o.status = ? AND (o.created_at < ? OR (o.created_at = ? AND o.id < ?))
ORDER BY o.created_at DESC, o.id DESC
LIMIT 21 OFFSET 0
```

[Cursor pagination in depth](#cursor-pagination-in-depth) covers the rules.

#### Cursor pages from a request body

A client can combine search and filters with cursor pages in one request. A request with `after` or `before` gets a cursor page. A request with neither keeps the definition's pagination, so call `cursorPaginate(size)` on the definition to make the first page a cursor page too.

A definition with cursor pages needs a `tieBreaker`: a unique, non-null key that ends every sort, including a sort the client sends. Without it, a client sorting on `status` would get cursors that jump over every other row with the same status. With it, that client gets `ORDER BY o.status ASC, o.id ASC` and sees every row once.

```java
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
    .tieBreaker("id")       // a unique key ends every sort: createdAt DESC, id DESC
    .cursorPaginate(20)     // the first page is a cursor page too
    .toDefinition();

@PostMapping("/api/orders/search")
CursorPage<Map<String, Object>> search(@RequestBody QueryRequest request) {
    QueryResult q = ORDER_SEARCH.newQuery(request).build();
    List<Map<String, Object>> rows = jdbcTemplate.queryForList(q.searchQuery(), q.params().toArray());
    return CursorPage.build(rows, q);
}
```

The first request has no cursor:

```json
{
  "textSearch": [{"key": "customer", "operation": "CONTAINS", "value": "acme", "ignoreCase": true}],
  "where": [
    {"key": "status", "operation": "IN", "value": ["PAID", "SHIPPED"]},
    {"key": "total", "operation": "GTE", "value": "50"}
  ],
  "size": 20
}
```

```json
{
  "items": [ ...20 rows... ],
  "hasNextPage": true,
  "hasPreviousPage": false,
  "nextCursor": "eyJjcmVhdGVkQXQiOnsiJHRpbWVzdGFtcCI6IjIwMjQtMDUtMzFUMTU6MTUifSwiaWQiOjUwMDF9",
  "prevCursor": null
}
```

For the next page, the client sends the same body with `nextCursor` as `after`:

```json
{
  "textSearch": [{"key": "customer", "operation": "CONTAINS", "value": "acme", "ignoreCase": true}],
  "where": [
    {"key": "status", "operation": "IN", "value": ["PAID", "SHIPPED"]},
    {"key": "total", "operation": "GTE", "value": "50"}
  ],
  "size": 20,
  "after": "eyJjcmVhdGVkQXQiOnsiJHRpbWVzdGFtcCI6IjIwMjQtMDUtMzFUMTU6MTUifSwiaWQiOjUwMDF9"
}
```

```sql
SELECT o.id AS "id", o.created_at AS "createdAt", c.name AS "customer", o.total AS "total", o.status AS "status"
FROM orders o
JOIN customers c ON c.id = o.customer_id
WHERE (LOWER(c.name) LIKE ? ESCAPE '!') AND o.status IN (?, ?) AND o.total >= ?
  AND (o.created_at < ? OR (o.created_at = ? AND o.id < ?))
ORDER BY o.created_at DESC, o.id DESC
LIMIT 21 OFFSET 0
```

The params are `[%acme%, PAID, SHIPPED, 50, 2024-05-31 15:15:00.0, 2024-05-31 15:15:00.0, 5001]`: the filters, then the last row's sort values from the cursor. The 21st row only tells `CursorPage.build` whether another page exists, and is dropped from `items`. The count query leaves the cursor out, so it still returns the total for the filters. To go back, send the current page's `prevCursor` as `before` instead: the comparison flips to `>`, the rows are read in ascending order, and `CursorPage.build` returns them newest first again.

- **Send the same filters and sort with every page.** A cursor holds only the last row's sort values, not the filters. Treat it as an opaque string.
- The same works as URL parameters: `?filter[status][in]=PAID,SHIPPED&size=20&after=eyJj...`.
- `size` is optional. Without it, the definition's size applies, capped at 100 by default.
- These requests are rejected with a `QueryRequestException`, which maps to a 400:

  ```
  page: can't be combined with a cursor (after or before)
  before: send either after or before, not both
  after: Cursor is missing a value for sort key "total". Was it created with a different orderBy?
  after: Invalid cursor
  after: Cursor value for sort key "id" must be a whole number.
  ```

  The third comes from sending `"orderBy": [{"key": "total", "direction": "DESC"}]` with a cursor made under the default sort. The fourth comes from a token that was truncated. The last comes from a token whose `id` was edited into text: cursor values are converted with the keys' `valueTypes`, so a tampered token is a 400, never a database error.

### Multi-tenant and soft-delete guardrails

Conditions on a definition apply to every query made from it, whatever the request adds:

```java
static final QueryDefinition USER_SEARCH = new QueryBuilder("postgres")
    .baseQuery(USERS)
    .columnMapper(Map.of(
        "id", "u.id",
        "name", "u.name",
        "department", "d.name",
        "createdAt", "u.created_at",
        "deletedAt", "u.deleted_at"))
    .select("id", "name", "department")
    .where(Criteria.isNull("deletedAt"))    // applies to every request
    .orderBy(Sort.desc("createdAt"))        // default sort
    .toDefinition();

QueryResult search(String status, String sort, int page) {
    QueryBuilder q = USER_SEARCH.newQuery();
    if (status != null) q.where(Criteria.eq("status", status));
    if (sort != null) q.orderBy(Sort.asc(sort));
    return q.paginate(page, 20).build();
}
```

`search("ACTIVE", "name", 3)` adds to the fixed filter and replaces the default sort:

```sql
SELECT u.id AS "id", u.name AS "name", d.name AS "department"
FROM users u
JOIN departments d ON d.id = u.department_id
WHERE u.deleted_at IS NULL AND "status" = ?
ORDER BY u.name ASC
LIMIT 20 OFFSET 40
```

Three more guardrails come built in:

- **`hidden("tenantId")`** keeps a key out of client requests while your code can still filter on it.
- **A missing marker fails.** If a clause has content and the template has no marker for it, `build()` throws `IllegalStateException`. It never silently drops a tenant filter.
- **Typos fail early.** `toDefinition()` throws if a key named by `hidden`, `valueTypes`, `sortable`, `filterable`, `nullable` or `tieBreaker` isn't in the column mapper, so a misspelled `hidden("tenantID")` can't leave `tenantId` exposed.

### Filtering inside JSON columns

`DialectHelpers.jsonText` and `jsonNumber` write the expression that reads one value out of a JSON column in your database's syntax. Map it to a key, and the key works everywhere: filters, search, sorting, select, `having` and cursors.

```java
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
```

```sql
SELECT u.id AS "id", (u.profile #>> '{address,city}') AS "city", (u.profile #>> '{age}')::numeric AS "age"
FROM users u
WHERE (u.profile #>> '{address,city}') = ? AND (u.profile #>> '{age}')::numeric > ?
ORDER BY (u.profile #>> '{age}')::numeric DESC
```

On MySQL it becomes `JSON_EXTRACT`, on SQL Server and Oracle `JSON_VALUE`, on Snowflake `GET_PATH`: see [JSON columns in depth](#json-columns-in-depth). For amounts, use `jsonDecimal` instead of `jsonNumber`: `jsonNumber` casts to a binary float on MySQL, SQL Server and Snowflake, so `19.99` might not equal a `BigDecimal` 19.99 there.

### One codebase, many databases

The dialect is the only thing that changes between databases. [Quick start](#quick-start) shows the same code writing PostgreSQL and SQL Server syntax. A product that ships on whatever database the customer runs can choose the dialect from configuration, or read it from the `DataSource`:

```java
@Bean
QueryDefinition userTable(DataSource dataSource) throws SQLException {
    return new QueryBuilder(Dialects.detect(dataSource))   // PostgreSQL, Oracle, SQL Server, ...
        .baseQuery(USERS)
        .columnMapper(USER_COLUMNS)
        .toDefinition();
}
```

`Dialects.detect` reads the JDBC metadata's product name. CockroachDB reports itself as PostgreSQL, and the two dialects write the same SQL. For other databases, register a dialect under the product name, such as `Dialects.register("mariadb", ...)`. After `mvn compile`, run `java -cp target/classes examples/SearchAcrossDialects.java` to see one search printed for all seven databases.

### Bulk writes

`DialectHelpers` builds `INSERT`, `UPDATE` and `DELETE` statements with the same quoting and placeholders:

```java
DialectHelpers h = DialectHelpers.of("postgres");

// INSERT, one or many rows. Use a LinkedHashMap for a stable column order.
SqlStatement insert = h.insertInto("users")
    .rows(List.of(ann, bob))
    .returning("id")
    .build();
// INSERT INTO "users" ("name", "email") VALUES (?, ?), (?, ?) RETURNING "id"

// UPDATE: params are the SET values, then the WHERE values
SqlStatement update = h.update("users")
    .set("status", "ARCHIVED")
    .set("updated_at", now)
    .where(Criteria.lt("last_login", cutoff), Criteria.neq("role", "ADMIN"))
    .build();
// UPDATE "users" SET "status" = ?, "updated_at" = ? WHERE "last_login" < ? AND "role" <> ?

// DELETE
SqlStatement delete = h.deleteFrom("sessions")
    .where(Criteria.lt("expires_at", now))
    .build();
// DELETE FROM "sessions" WHERE "expires_at" < ?

jdbcTemplate.update(update.sql(), update.params().toArray());
```

An `UPDATE` or `DELETE` without conditions throws `IllegalStateException` unless you call `.allRows()`, so a forgotten filter can't wipe a table. Oracle gets `INSERT ALL`, and SQL Server gets `OUTPUT INSERTED` instead of `RETURNING`: see [INSERT, UPDATE and DELETE in depth](#insert-update-and-delete-in-depth).

Two more rails, for rows that come from a request body and for large batches:

```java
// mappedKeysOnly(): a key that isn't in the column mapper throws instead of being written,
// so a body with "role": "ADMIN" can't promote its sender.
SqlStatement signup = h.insertInto("users")
    .columnMapper(Map.of("name", "name", "email", "email"))
    .mappedKeysOnly()
    .row(body)
    .build();

// buildBatches(maxParameters): statements that each stay under the database's parameter limit
// (2100 on SQL Server, 65,535 on PostgreSQL and MySQL) and hold at most 1000 rows.
for (SqlStatement s : h.insertInto("events").rows(events).buildBatches(2000)) {
    jdbcTemplate.update(s.sql(), s.params().toArray());
}
```

## Guide

- [Templates and markers](#templates-and-markers)
- [Filters](#filters)
- [Pagination](#pagination)
- [Cursor pagination in depth](#cursor-pagination-in-depth)
- [Query definitions](#query-definitions)
- [Request input reference](#request-input-reference)
- [JSON columns in depth](#json-columns-in-depth)
- [INSERT, UPDATE and DELETE in depth](#insert-update-and-delete-in-depth)
- [Keys, column mapping and identifier quoting](#keys-column-mapping-and-identifier-quoting)
- [Placeholders](#placeholders)
- [Custom dialects](#custom-dialects)
- [Security model](#security-model)
- [Thread safety](#thread-safety)

### Templates and markers

| Marker               | Replaced with                                   | Needed when                         |
| -------------------- | ----------------------------------------------- | ----------------------------------- |
| `/*SELECT_COLUMNS*/` | the select list, or `*`                         | `select(...)` or `distinct()`       |
| `/*WHERE_CLAUSE*/`   | `WHERE ...` or nothing                          | `where`, `textSearch` or a cursor   |
| `/*HAVING_CLAUSE*/`  | `HAVING ...` or nothing                         | `having(...)`                       |
| `/*ORDER_BY*/`       | `ORDER BY ...` (with `OFFSET/FETCH` on SQL Server and Oracle) | a sort, or pagination on SQL Server/Oracle |
| `/*LIMIT_CLAUSE*/`   | `LIMIT n OFFSET m` or nothing                   | pagination on the other dialects    |

- Only the first occurrence of each marker is replaced. If a clause has content but its marker is missing, `build()` throws `IllegalStateException`.
- The marker writes the `WHERE` keyword itself, so put conditions that never change in the definition's `where(...)`, not in a `WHERE` of the template.
- **Fixed select lists.** A template without `/*SELECT_COLUMNS*/` keeps its own columns, such as `SELECT u.*` for an entity. Its count query counts the rows of the query in a derived table, so the column names must be unique: MySQL and SQL Server reject duplicates there, so select `u.*` rather than `*` over a join, or rewrite the count with `modifyCountQuery`.
- **The count query.** By default, `COUNT(1) AS count` goes into the select slot, and the sort and page are left out. With `.distinct()` and one column it's `COUNT(DISTINCT col)`. With several columns it counts the rows of the `SELECT DISTINCT` query in a derived table, because multi-column `COUNT(DISTINCT a, b)` doesn't work on SQL Server, Oracle or SQLite. `modifyCountQuery(fn)` rewrites it.

### Filters

| Factory                                  | SQL                                | Notes                                         |
| ---------------------------------------- | ---------------------------------- | --------------------------------------------- |
| `Criteria.eq("status", "A")`             | `col = ?`                          |                                               |
| `Criteria.neq("role", "GUEST")`          | `col <> ?`                         |                                               |
| `Criteria.gt` / `gte` / `lt` / `lte`     | `col > ?` ...                      |                                               |
| `Criteria.contains("name", text)`        | `col LIKE ? ESCAPE '!'` (`%text%`) | `text` is literal: its `%` and `_` are escaped (and `[` on SQL Server). Add `.ignoringCase()`. |
| `Criteria.startsWith` / `endsWith`       | `col LIKE ? ESCAPE '!'` (`text%` / `%text`) | as `contains`                        |
| `Criteria.like("name", "%jo%")`          | `col LIKE ?`                       | a raw pattern: only for patterns you write    |
| `Criteria.likeIgnoreCase("name", "%Jo%")` | `LOWER(col) LIKE ?`               | value lower-cased; MySQL relies on collation  |
| `Criteria.notLike` / `notLikeIgnoreCase` | `col NOT LIKE ?`                   |                                               |
| `Criteria.in("role", List.of("A", "B"))` | `col IN (?, ?)`                    | collection, array or varargs                  |
| `Criteria.between("age", 18, 65)`        | `(col >= ? AND col < ?)`           | **half-open**: excludes the upper bound       |
| `Criteria.isNull("deletedAt")`           | `col IS NULL`                      |                                               |
| `Criteria.isNotNull("verifiedAt")`       | `col IS NOT NULL`                  |                                               |

- `where(...)` conditions are AND-ed. `textSearch(...)` conditions are OR-ed in one group, ahead of them: the search box.
- `BETWEEN` is half-open, so consecutive ranges such as `[2024-01-01, 2024-02-01)` never overlap. For whole numbers from 1 to 10 inclusive, pass 1 and 11.
- **Comparing with `null` throws.** `col = NULL` is never true, so `eq("managerId", null)` (or `gt`, `like`, a `between` bound, ...) throws `IllegalArgumentException` instead of silently matching nothing, or, in an `UPDATE` / `DELETE`, quietly changing nothing. Use `isNull` / `isNotNull` to match nulls.
- An empty `IN` list produces `1 = 0`, which matches no rows, instead of the `IN ()` syntax error. Inside a text-search group it contributes nothing.
- Use `contains` / `startsWith` / `endsWith` for text a user typed. `like` takes the value as a pattern, so a user's `%` would match everything.
- `Operation.from("gte")` and `SortDirection.from("desc")` parse names, ignoring case (and underscores, for operations).
- Values are bound in textual order: text search, then WHERE, then the cursor condition, then HAVING.

### Pagination

`paginate(page, size)` takes a 1-based page. A `page` or `size` of 0 means no pagination. `QueryResult.page()` and `size()` report what was applied, including a request's defaults, and `OffsetPage.build(rows, total, q)` adds `total`, `totalPages`, `hasNextPage` and `hasPreviousPage`.

- **SQL Server** requires `ORDER BY` for `OFFSET ... FETCH`. Without a sort, the builder adds `ORDER BY (SELECT NULL)`, which means "any order". Sort by a unique column if you need stable pages.
- **Oracle** doesn't require `ORDER BY`, so none is added.
- **Stable pages need a unique last sort key.** Rows with equal sort values come back in any order, so they can repeat or go missing between pages. `tieBreaker("id")` appends a unique key to every sort that lacks it, including a sort from a request, in the direction of the last term: `ORDER BY created_at DESC, id DESC`.
- Page and size are written into the SQL text, because `LIMIT` and `FETCH` can't take bind parameters on every database. They're validated as non-negative numbers first.

### Cursor pagination in depth

- The query fetches `size + 1` rows. `CursorPage.build` uses the extra row to set `hasNextPage` (or `hasPreviousPage`) and drops it.
- A `before` page is read in reverse order, and `CursorPage.build` puts its rows back in the requested order.
- The condition uses the expanded `OR` form, not row-value tuples `(a, b) < (?, ?)`, so it works on SQL Server and Oracle too.
- `countQuery()` returns the **total** and leaves the cursor condition out. Run it with `countParams()`, not `params()`.
- For rows that aren't maps, pass a function that reads a sort key: `CursorPage.build(orders, q, (order, key) -> key.equals("id") ? order.id() : order.createdAt())`. `page.map(OrderDto::from)` converts the items and keeps the cursors.

Rules:

- **End the sort with a unique column** (usually `id`). Otherwise rows that tie at a page boundary are skipped. `tieBreaker("id")` does it for every sort, including one a request sends; a definition with cursor pagination requires one, and a request can only ask for cursor pages (`after` / `before`) from a definition that has one.
- **Sort columns must be `NOT NULL`.** `NULL` can't be compared with `<` or `>`, so a cursor containing null is rejected. Declare nullable keys with `nullable(...)`: a request that sorts cursor pages on one gets a 400 (`sort: "shippedAt" can be null, so cursor pages can't sort on it`) instead of a page that fails to build.
- **Select every sort key.** `CursorPage.build` reads each key from the row by name, then by the part after the last dot (`u.id` as `id`), then ignoring case. Mapped keys in `select()` are aliased for you, and a request's select list gets the sort keys added when it reads cursor pages.
- **Sort keys must be columns, not aggregates**, because the condition goes in `WHERE`.
- **Clients can read and edit cursors.** Tokens are base64url JSON, not encrypted or signed. That's safe because cursor values are always bound as parameters, and only the sort keys are read from a cursor. Decoding accepts only scalars: strings, numbers (of at most 100 digits), booleans, `BigDecimal`, `UUID` and date/time types. Each value is then converted with its key's `valueTypes`, so an edited value is rejected like a bad request value rather than reaching the database. A malformed token throws `IllegalArgumentException("Invalid cursor")`, which you can map to HTTP 400. Still, don't sort a cursor on secret columns.
- Values keep their Java type across the round trip (a `Timestamp` comes back as a `Timestamp`), so the driver binds them exactly like the original column value.

### Query definitions

A `QueryBuilder` collects one request's filters, so it's mutable and not thread-safe: don't keep one in a `static` field or a singleton bean, where requests would add to each other's filters. Freeze the fixed parts with `toDefinition()` instead. The `QueryDefinition` is immutable and thread-safe, and each request gets its own builder from it:

| On the builder from `newQuery()` | Behavior |
| --- | --- |
| SQL template, column mapper, `hidden`, `valueTypes`, `requireValueTypes`, `requestLimits`, `sortable`, `filterable`, `nullable`, `tieBreaker` | fixed: changing them throws `IllegalStateException` |
| `where`, `textSearch`, `having` | added to the definition's conditions, which always apply |
| `orderBy` | the first call replaces the definition's sort; later calls add to it |
| `select`, `distinct`, `paginate` / `cursorPaginate`, `modifyCountQuery`, `placeholders` | replace the definition's setting |

`reset()` takes a request's builder back to the definition. Calling `toDefinition()` on a request's builder makes a variant with the same SQL and mapper, for example `USER_SEARCH.newQuery().where(Criteria.eq("status", "ACTIVE")).toDefinition()`.

### Request input reference

`definition.newQuery(QueryRequest)` takes a query described as JSON, and `definition.newQuery(Map)` takes URL parameters. **The column mapper is the allowlist**: a request may only use the mapper's keys that aren't `hidden`, so map the keys clients may use and nothing else.

**JSON.** `QueryRequest` is a plain record, so Jackson (2.12+) and Gson (2.10+) read it without annotations:

```json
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
```

With this definition:

```java
static final QueryDefinition USER_API = new QueryBuilder("postgres")
    .baseQuery(USERS)
    .columnMapper(Map.of(
        "id", "u.id",
        "name", "u.name",
        "department", "d.name",
        "age", "u.age",
        "createdAt", "u.created_at",
        "tenantId", "u.tenant_id"))
    .hidden("tenantId")
    .valueTypes(Map.of("age", ValueType.INTEGER, "createdAt", ValueType.TIMESTAMP))
    .toDefinition();

QueryResult q = USER_API.newQuery(request).where(Criteria.eq("tenantId", tenant)).build();
```

the request becomes:

```sql
SELECT u.id AS "id", u.name AS "name", d.name AS "department"
FROM users u
JOIN departments d ON d.id = u.department_id
WHERE (LOWER(u.name) LIKE ? ESCAPE '!' OR LOWER(d.name) LIKE ? ESCAPE '!')
  AND u.age >= ? AND (u.created_at >= ? AND u.created_at < ?) AND u.tenant_id = ?
ORDER BY u.created_at DESC
LIMIT 20 OFFSET 20
```

The params are `[%ann%, %ann%, 30, 2024-01-01 00:00:00.0, 2025-01-01 00:00:00.0, <tenant>]`: `valueTypes` turned `"30"` into an `Integer` and the dates into `Timestamp`s.

The JSON library reads `operation` into the `Operation` enum and `direction` into `SortDirection`, so an unknown name such as `"REGEX"` fails there, before the definition sees the request. In Jackson that's an `InvalidFormatException` (Spring answers it with a 400 on its own). Jackson matches names exactly; to accept `"gte"` too, enable `MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS`.

**URL parameters.** Pass the map your framework hands over (Spring's `@RequestParam MultiValueMap<String, String>`, `request.getParameterMap()`, JAX-RS's `MultivaluedMap`), or `QueryRequest.decodeQueryString(uri.getRawQuery())`. This is the same request as the JSON above, and gives the same SQL:

```
?select=id,name,department
&search[name]=ann&search[department]=ann
&filter[age][gte]=30
&filter[createdAt][between]=2024-01-01,2025-01-01
&sort=-createdAt
&page=2&size=20
```

| Parameter | Meaning |
| --- | --- |
| `select=id,name` | Keys to select. |
| `search[key]=text` | Text search: `CONTAINS`, ignoring case. Several are OR-ed in one group. |
| `filter[key]=value` | `EQ`. |
| `filter[key][op]=value` | Any operation, spelled `eq`, `neq`, `gt`, `gte`, `lt`, `lte`, `in`, `between`, `isNull`, `isNotNull`, `contains`, `startsWith` or `endsWith` (case and underscores ignored). Append `IgnoreCase` to a text match: `containsIgnoreCase`. |
| `filter[key][in]=A,B` | Lists are comma-separated, or the parameter is repeated. `between` takes `from,to`. |
| `filter[key][isNull]` | No value, or `=true`. |
| `having[key][op]=value` | As `filter`, in `HAVING`. |
| `sort=-createdAt,name` | `-` for descending. |
| `page`, `size`, `after`, `before` | As in JSON. `page` is 1-based. |

Other parameters are ignored, so the endpoint can have its own. A comma always separates list values, so a value containing a comma can only go in an `in` list through JSON. An empty value is the empty string: `filter[status]=` means `status = ''`. `QueryRequest.fromParameters(map)` returns the parsed `QueryRequest` without the definition's checks.

**Rules.**

| Part of the request | Rule |
| --- | --- |
| Keys | Must be in the column mapper and not `hidden`. Anything else is rejected, including real column names: a client can't filter on a column you haven't mapped, even to probe values it can't select. See [per-key rules](#per-key-rules) to narrow what each key allows. |
| `operation` | Any `Operation` except `LIKE` and `NOT_LIKE`: `EQ`, `NEQ`, `GT`, `GTE`, `LT`, `LTE`, `IN`, `BETWEEN`, `NULL`, `NOT_NULL`, `CONTAINS`, `STARTS_WITH`, `ENDS_WITH`. The text matches escape wildcards, so the client's text is literal. |
| `value` | A single value; a list for `IN`; two values for `BETWEEN` (half-open); none for `NULL` and `NOT_NULL`. Converted to the key's `valueTypes` type; a key without one binds the value as it is (`requireValueTypes()` rules that out). |
| `ignoreCase` | Only on `CONTAINS`, `STARTS_WITH` and `ENDS_WITH`. |
| `select` | Replaces the definition's select list. With neither, every allowed key is selected, in the mapper's order (use a `LinkedHashMap` or `select(...)` on the definition for a stable order), never `*`. Rejected when the template has no `/*SELECT_COLUMNS*/` marker. |
| `where`, `textSearch`, `having` | Added to the definition's conditions: `where` AND-ed, `textSearch` OR-ed in one group, `having` for aggregate keys such as `COUNT(*)`. |
| `orderBy` | Replaces the definition's sort, but the definition's `tieBreaker` still ends it. `direction` is `ASC` (default) or `DESC`. Only `sortable` keys, if the definition names them; for cursor pages, no `nullable` key. |
| `page`, `size` | The query is always paginated: `size` defaults to the definition's, then 20, and is capped at 100. A page number may skip at most 10,000 rows (page 501 at size 20); cursor pages go deeper. |
| `after`, `before` | Cursor pagination: the cursor from the last page. Needs a definition with a `tieBreaker`. To make the first page a cursor page too, call `cursorPaginate(size)` on the definition. See [cursor pages from a request body](#cursor-pages-from-a-request-body). |

**Errors.** A request that breaks any rule throws `QueryRequestException` (an `IllegalArgumentException`) listing every problem: map it to HTTP 400 and return `e.problems()`. From JSON, each problem names its place in the request:

```
where[0].key: unknown key "salary"
where[1].value: expected a whole number, got "thirty"
size: must be between 1 and 100
```

From a URL, each problem names the parameter, and operations are spelled as in the URL:

```
filter[salary][gt]: unknown key "salary"
filter[age][gte]: expected a whole number, got "thirty"
filter[name][like]: LIKE patterns aren't accepted; use contains, startsWith or endsWith
sort: unknown key "tenantId"
```

**Value types.** Request values are JSON strings, numbers and booleans, or URL strings. `valueTypes` converts them before binding, and rejects a malformed one with a 400 instead of a database error:

| `ValueType` | Accepts | Binds |
| --- | --- | --- |
| `STRING` | any single value | `String` |
| `INTEGER`, `LONG` | `42`, `"42"` | `Integer`, `Long` |
| `DECIMAL`, `DOUBLE` | `19.99`, `"19.99"` (`DECIMAL`: at most 100 digits before and after the point) | `BigDecimal`, `Double` |
| `BOOLEAN` | `true`, `"false"` | `Boolean` |
| `DATE` | `"2024-06-01"` | `java.sql.Date` |
| `TIMESTAMP` | `"2024-06-01T10:30"`, `"2024-06-01 10:30:00"`, `"2024-06-01T10:30:00Z"` (that instant), `"2024-06-01"` (midnight) | `java.sql.Timestamp` |
| `UUID` | `"123e4567-e89b-12d3-a456-426614174000"` | `java.util.UUID` |

Without a type, a date or UUID is bound as a string. MySQL, SQL Server and SQLite convert it, PostgreSQL needs `stringtype=unspecified` in the JDBC URL, and Oracle parses it with the session's date format. A malformed value then fails in the database, as a 500 rather than a 400. To rule that out, call `requireValueTypes()` on the definition: `toDefinition()` then fails for any key a request may use that has no type (use `ValueType.STRING` for text).

**Limits.** `requestLimits(RequestLimits.DEFAULT.withMaxPageSize(500))` changes the bounds: page size (default 20, at most 100), conditions per list (20), values in one `IN` (100), sort terms (5) and the rows a page number may skip (10,000, set with `withMaxOffset`). The database still reads every row an offset skips, so deep page numbers get slower and slower; past the limit, use cursor pages.

#### Per-key rules

The allowlist says which keys a request may use. On a large table you also want to say what it may do with each one, because a sort or a `CONTAINS` on an unindexed column reads the whole table:

```java
static final QueryDefinition ORDER_TABLE = new QueryBuilder("postgres")
    .baseQuery(ORDERS_SQL)
    .columnMapper(ORDER_COLUMNS)
    .valueTypes(ORDER_TYPES)
    .requireValueTypes()                              // every key a request may use has a type
    .sortable("createdAt", "total")                   // the columns with an index
    .filterable("status", Operation.EQ, Operation.IN) // other keys still accept every operation
    .nullable("shippedAt")                            // cursor pages can't sort on it
    .tieBreaker("id")                                 // ends every sort, so pages are stable
    .toDefinition();
```

Requests that break these rules get a 400, with the usual paths:

```
sort: can't sort on "email"
filter[status][startsWith]: startsWith isn't allowed on "status" (allowed: eq, in)
sort: "shippedAt" can be null, so cursor pages can't sort on it
page: must be at most 501 with size 20 (at most 10000 rows can be skipped)
```

[`describe()`](#tell-the-front-end-what-it-may-ask-for) reports the same rules per key (`sortable`, `operations`, `nullable`), so a front end can leave out the controls the server would refuse.

### JSON columns in depth

For `jsonText("c", "a", "b", 0)` / `jsonNumber(...)`:

| Dialect             | text                                        | number                                        |
| ------------------- | ------------------------------------------- | --------------------------------------------- |
| postgres, cockroach | `(c #>> '{a,b,0}')`                         | `(c #>> '{a,b,0}')::numeric`                  |
| mysql               | `JSON_UNQUOTE(JSON_EXTRACT(c, '$.a.b[0]'))` (\*) | `CAST(... AS DOUBLE)` (8.0.17+)          |
| sqlite              | `CAST(json_extract(c, '$.a.b[0]') AS TEXT)` | `CAST(json_extract(c, '$.a.b[0]') AS NUMERIC)` |
| mssql               | `JSON_VALUE(c, '$.a.b[0]')`                 | `CAST(JSON_VALUE(c, '$.a.b[0]') AS FLOAT)`    |
| oracle              | `JSON_VALUE(c, '$.a.b[0]')`                 | `JSON_VALUE(c, '$.a.b[0]' RETURNING NUMBER)`  |
| snowflake           | `GET_PATH(c, 'a.b[0]')::STRING`             | `GET_PATH(c, 'a.b[0]')::FLOAT`                |

(\*) Wrapped in a `CASE` on `JSON_TYPE`, so a JSON `null` becomes SQL `NULL` instead of the string `'null'`.

- Use `jsonNumber` for numeric comparison and sorting. As text, `"9"` sorts after `"30"`.
- Use `jsonDecimal` for amounts. It casts to an exact type where `jsonNumber` casts to a float: `DECIMAL(65,30)` on MySQL, `DECIMAL(38,18)` on SQL Server, `NUMBER(38,18)` on Snowflake (at most 20 digits before the point there). On the other databases it writes the same as `jsonNumber`, which is already exact.
- **The path is written into the SQL text**, because Oracle doesn't accept a bound path. It's validated first: keys may contain only letters, digits and underscores, and indexes must be non-negative integers. For a key such as `first-name`, write the expression yourself in the mapper.
- **The column is raw SQL.** Define it in code, never from client input.
- A JSON `null` and a missing key are both SQL `NULL`, so `isNull` / `isNotNull` work on them.
- The column must be JSON-typed where the database requires it: `json`/`jsonb` on PostgreSQL, `VARIANT` on Snowflake (wrap a `VARCHAR` in `PARSE_JSON(...)`).
- A filter on a JSON path needs an expression index (or a generated column) on the same expression to avoid a full scan.

### INSERT, UPDATE and DELETE in depth

| | multi-row INSERT | `returning(...)` |
|---|---|---|
| postgres, cockroach, sqlite | `VALUES (...), (...)` | `... RETURNING "id"` |
| mssql | `VALUES (...), (...)` (max 1000 rows) | `OUTPUT INSERTED.[id]` / `OUTPUT DELETED.[id]` |
| oracle | `INSERT ALL INTO t ... INTO t ... SELECT 1 FROM DUAL` | not supported: throws `UnsupportedOperationException` |
| mysql, snowflake | `VALUES (...), (...)` | not supported: throws `UnsupportedOperationException` |

- Where `returning` isn't supported, use JDBC `getGeneratedKeys()`.
- `mappedKeysOnly()` makes `build()` throw for any key (written column, `where` key or `returning` column) that isn't in the column mapper. Without it, unmapped keys are quoted and used as column names.
- `buildBatches(maxParameters)` splits the rows into statements that each bind at most `maxParameters` values and hold at most 1000 rows. Run them in one transaction if the insert must be all or nothing.
- SQL Server's `OUTPUT` without `INTO` fails on tables with enabled triggers.
- Oracle's `INSERT ALL` can't reference a sequence (`seq.NEXTVAL`). Use identity columns or a single-row insert.
- `Jdbc.prepare(connection, statement)` prepares and binds a `SqlStatement`, and `statement.namedParams()` gives the values by name for `PlaceholderStyle.NAMED`.

To compose statements yourself, use the lower-level building blocks: `buildInsertValues`, `buildSetClause`, `buildWhereClause` (with `existingParams` to continue placeholder numbering), `buildClause`, `placeholder`, `quoteIdentifier`, `getKey` and `paginationClause`.

```java
DialectHelpers pg = DialectHelpers.of("postgres", PlaceholderStyle.NATIVE);
DialectHelpers.SetClause set = pg.buildSetClause(data, mapper, 1);
List<Object> params = new ArrayList<>(set.params());
DialectHelpers.WhereClause where = pg.buildWhereClause(List.of(Criteria.eq("id", 42)), List.of(), mapper, params);
String sql = "UPDATE users SET " + set.setClause() + where.clause();
// UPDATE users SET first_name = $1 WHERE "id" = $2      params: [Jo, 42]
```

### Keys, column mapping and identifier quoting

Every `Criteria`, `Sort` and `select` key goes through the same lookup:

1. **Mapped keys** become the mapped SQL expression, verbatim: `"createdAt" -> "u.created_at"`, `"total" -> "SUM(o.amount)"`. In `select` they're aliased to the key: `u.created_at AS "createdAt"`. Mapper values are raw SQL, so define them in code.
2. **Plain names** are quoted for the dialect: `status` becomes `"status"`, `` `status` ``, `[status]`, or `"STATUS"` on Oracle and Snowflake.
3. **Qualified names** keep their plain parts unquoted: `u.status`, `u.*`, `u."Status"`.
4. **Already-quoted names** in any style (`"Status"`, `` `Status` ``, `[Status]`) are re-quoted exactly, in the dialect's own style.
5. **Anything else** (spaces, operators, parentheses, semicolons) is quoted as one identifier, with embedded quotes escaped. A key that came from a request can't inject SQL; at worst it names a column that doesn't exist.

These rules keep any key safe from injection, but an unmapped key can still name any real column the template reaches. When clients choose the keys, use [`newQuery(request)`](#request-input-reference), which accepts only mapped keys.

**Oracle and Snowflake** store unquoted names in upper case, and a quoted name is case-sensitive, so `"status"` wouldn't match a column created as `status`. Their dialects upper-case plain keys before quoting (`status` becomes `"STATUS"`). For a case-sensitive column, pass the key already quoted (`"\"status\""`) or change the folding:

```java
Dialect exact = Dialects.of("oracle").withIdentifierCase(IdentifierCase.AS_IS);
```

Aliases in `select` (`AS "createdAt"`) are always kept exactly, so result labels match your keys.

### Placeholders

| `PlaceholderStyle` | Writes | Use with |
| --- | --- | --- |
| `JDBC` (default) | `?` | JDBC, Spring `JdbcTemplate` and `JdbcClient`, Hibernate positional parameters |
| `NAMED` | `:p1`, `:p2`, ... on every database | Hibernate and JPA native queries, Spring `NamedParameterJdbcTemplate` and `JdbcClient`; lets a template keep named parameters of its own |
| `NATIVE` | `$1` (PostgreSQL, CockroachDB), `@p1` (SQL Server), `:1` (Oracle), `?` (MySQL, SQLite, Snowflake) | R2DBC, Vert.x and other clients that don't go through JDBC |

```java
new QueryBuilder("postgres").placeholders(PlaceholderStyle.NAMED)       // per builder or definition
new QueryBuilder(Dialects.of("mssql", PlaceholderStyle.NATIVE))         // or on the dialect
DialectHelpers.of("postgres", PlaceholderStyle.NAMED)                   // INSERT / UPDATE / DELETE
```

`params()` always lists the values in placeholder order, and `namedParams()` / `namedCountParams()` give the same values by name (`p1`, `p2`, ...). Give your own template parameters other names, such as `:since`, so they can't collide with the generated ones. `Jdbc` is a small optional helper for plain JDBC: `prepare` binds with `setObject` (and binds `Instant` and plain `java.util.Date` as `Timestamp`), and `readRows` returns each row as a label-to-value map.

### Custom dialects

Implement four methods; everything else has a standard-SQL default that you can override. `nativePlaceholder` is used only with `PlaceholderStyle.NATIVE`.

```java
Dialects.register("h2", () -> new Dialect() {
    public String name() { return "h2"; }
    public String nativePlaceholder(int position) { return "?" + position; }
    public String openQuote() { return "\""; }
    public String closeQuote() { return "\""; }
});

QueryResult q = new QueryBuilder("h2").baseQuery(TEMPLATE)...build();
```

A registered name takes precedence over a built-in one, so `register("mysql", ...)` replaces the MySQL dialect for the whole JVM, and `Dialects.detect` uses a dialect registered under the database's product name. To support JSON paths, override `jsonExtract` and build the path with a `JsonPaths` formatter, which validates it.

### Security model

| Bound as a parameter          | Written into the SQL text (validated or developer-supplied)                    |
| ----------------------------- | ------------------------------------------------------------------------------ |
| every `Criteria` value        | page and size (non-negative numbers only)                                      |
| cursor values                 | JSON paths (letters, digits, underscores, indexes)                             |
| INSERT / UPDATE values        | keys (quoted and escaped, or mapped)                                           |
|                               | column mapper values, JSON column expressions, templates (yours: never client input) |

- Client requests can only use mapped, non-hidden keys, and `LIKE` patterns from clients are refused in favor of escaped text matches. `describe()` names only those keys, never hidden ones, SQL expressions or the definition's fixed conditions.
- A missing marker throws instead of dropping a clause, and `UPDATE` / `DELETE` without conditions throw unless you call `allRows()`.
- Cursor tokens are readable by clients, but only sort keys are read from them, their values are converted with the keys' `valueTypes`, and they are always bound.
- A malformed client value is a 400, not a database error, for every key with a `valueTypes` type; `requireValueTypes()` makes sure every key has one.
- Cost controls: `sortable(...)`, `filterable(key, operations...)`, a page size cap and a cap on the rows a page number may skip (`maxOffset`) keep a client from asking for full-table sorts, scans or deep offsets.
- `mappedKeysOnly()` on `INSERT` / `UPDATE` / `DELETE` stops a request body from writing a column the code didn't list.

### Thread safety

`QueryDefinition`, dialects, `DialectHelpers`, `QueryResult`, `SqlStatement`, `OffsetPage` and `CursorPage` are immutable and thread-safe: share them freely. `QueryBuilder` and the `INSERT` / `UPDATE` / `DELETE` builders are mutable, for one request on one thread: get them from a `QueryDefinition` or a `DialectHelpers`. `build()` doesn't change a builder, so it can be called repeatedly, and `copy()` makes an independent copy.

A definition shares criteria values and the `modifyCountQuery` function by reference, so don't change a mutable value (such as a `java.util.Date`) after defining, and keep the function stateless.

## Supported databases

| Dialect name | Database                | Native placeholders (opt-in) | Quoting    | Pagination                                 | RETURNING                  |
| ------------ | ----------------------- | ---------------------------- | ---------- | ------------------------------------------ | -------------------------- |
| `postgres`   | PostgreSQL              | `$1, $2`                     | `"col"`    | `LIMIT n OFFSET m`                         | `RETURNING`                |
| `cockroach`  | CockroachDB             | `$1, $2`                     | `"col"`    | `LIMIT n OFFSET m`                         | `RETURNING`                |
| `mysql`      | MySQL 8                 | `?`                          | `` `col` `` | `LIMIT n OFFSET m`                        | none                       |
| `sqlite`     | SQLite                  | `?`                          | `"col"`    | `LIMIT n OFFSET m`                         | `RETURNING` (3.35+)        |
| `mssql`      | SQL Server 2012+        | `@p1, @p2`                   | `[col]`    | `OFFSET m ROWS FETCH NEXT n ROWS ONLY`     | `OUTPUT INSERTED.` / `DELETED.` |
| `oracle`     | Oracle 12c+             | `:1, :2`                     | `"COL"`    | `OFFSET m ROWS FETCH NEXT n ROWS ONLY`     | none                       |
| `snowflake`  | Snowflake               | `?`                          | `"COL"`    | `LIMIT n OFFSET m`                         | none                       |

Every dialect writes JDBC's `?` by default, and `:p1` with `PlaceholderStyle.NAMED`. Names are case-insensitive, and `postgresql`, `sqlserver` and `cockroachdb` work as aliases. Oracle and Snowflake fold unquoted keys to upper case, as those databases do (see [identifier quoting](#keys-column-mapping-and-identifier-quoting)).

On MySQL, `ignoringCase()` adds no `LOWER()`: it relies on the column's collation, which is case-insensitive by default, so an index on the column still works. On a case-sensitive collation (`utf8mb4_bin`, `*_as_cs`) it becomes case-sensitive; the `MySQLDialect` Javadoc shows a subclass that restores `LOWER()`.

## Building and testing

```bash
mvn test                                             # unit, SQLite and Spring/Hibernate (H2) tests
mvn test -Dtest=CursorPaginationTest                 # one class
mvn test -Dtest='QueryBuilderTest#emptyIn*'          # matching methods
scripts/run-integration.sh                           # + PostgreSQL, CockroachDB, MySQL, SQL Server, Oracle in containers
scripts/run-integration.sh postgres mysql            # just these
```

- The unit tests check the exact SQL and parameters for every dialect. `ReadmeExamplesTest` keeps the SQL in this README true.
- `FrameworkIntegrationTest` runs the Spring (`JdbcTemplate`, `JdbcClient`, `NamedParameterJdbcTemplate`) and Hibernate recipes above on H2. Spring, Hibernate and H2 are test dependencies only.
- `DatabaseIntegrationTest` runs the generated SQL on real databases and compares the rows with results computed in Java. SQLite always runs, in memory. The server databases run when `scripts/run-integration.sh` starts them in Docker or Podman, or when you pass a JDBC URL yourself:

  ```bash
  mvn test -Pintegration -Dtest=DatabaseIntegrationTest \
    "-Dsfq.it.postgres.url=jdbc:postgresql://localhost:5432/postgres?user=postgres&password=...&stringtype=unspecified"
  ```

  The URL keys are `sfq.it.postgres.url`, `sfq.it.cockroach.url`, `sfq.it.mysql.url`, `sfq.it.mssql.url` and `sfq.it.oracle.url`. Snowflake has no local server, so it's covered by the SQL-string tests only.
- Examples: `mvn compile`, then `java -cp target/classes examples/<Name>.java` for `SearchAcrossDialects`, `CursorPagination`, `RequestQueries` or `WriteStatements`.

## License

MIT
