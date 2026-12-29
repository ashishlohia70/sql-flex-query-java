# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

A dependency-free Java 17 port of the `sql-flex-query` npm package (sibling repo `../../nodejs/sql-flex-query`, https://github.com/ashishlohia70/sql-flex-query). It fills hand-written SQL templates containing marker comments with parameterized WHERE / HAVING / ORDER BY / pagination / select columns for seven dialects (postgres, mysql, sqlite, mssql, oracle, cockroach, snowflake), and builds INSERT / UPDATE / DELETE statements. It is not an ORM, and it is pitched as working beside one: Spring JDBC, Hibernate / JPA native queries, Spring Data JPA fragments.

The README presents the library on its own terms: it doesn't mention or compare with the Node.js package (the owner asked for that). Intentional divergences from Node, for keeping the two in sync:
- Fixes: Oracle pagination adds no `ORDER BY (SELECT NULL)`; Oracle/Snowflake upper-case unquoted keys; multi-column DISTINCT counts use a derived table; dotted keys are raw only if every part is an identifier; embedded quotes in keys are escaped; pre-quoted keys are re-quoted in the dialect's style; `SortDirection` is an enum; a missing marker throws; a comparison with a null value (`eq(k, null)`, `gt`, `like`, a `between` bound) throws instead of writing `= NULL`.
- Additions: full INSERT / UPDATE / DELETE builders with `returning` and multi-row INSERT; `QueryDefinition`; `QueryRequest` from JSON or URL parameters with `hidden` and `valueTypes`; escaped `CONTAINS` / `STARTS_WITH` / `ENDS_WITH`; `?` placeholders by default (native and `NAMED` `:p1` on request); `OffsetPage`; `Dialects.detect`; a derived-table count for templates without `SELECT_COLUMNS`; `tieBreaker`; per-key `sortable` / `filterable` / `nullable`; `requireValueTypes`; `RequestLimits.maxOffset`; cursor values converted with `valueTypes`; `mappedKeysOnly` and `buildBatches` on the statement builders; `JsonType.DECIMAL` / `jsonDecimal`; `QueryDefinition.describe()` (1.1.0).

## Commands

```bash
mvn test                                    # unit tests, DatabaseIntegrationTest on SQLite, FrameworkIntegrationTest on H2
mvn test -Dtest=CursorPaginationTest        # one class
mvn test -Dtest='QueryBuilderTest#emptyIn*' # matching methods
scripts/run-integration.sh [postgres cockroach mysql mssql oracle]   # real DBs in docker/podman
java -cp target/classes examples/SearchAcrossDialects.java           # after mvn compile
mvn verify -Prelease -Dgpg.skip             # sources + javadoc jars, as the release builds them
```

- The build runs `javac -Xlint:all`; keep it warning-free. The release profile's javadoc runs doclint without the `missing` group, so broken `{@link}`s and bad HTML fail the release.
- The library must stay free of runtime dependencies (only the JDK's `java.sql`). JUnit, sqlite-jdbc, jackson-databind (which checks that `QueryRequest` deserializes and `OffsetPage` serializes as documented) and spring-jdbc + hibernate-core + h2 (for `FrameworkIntegrationTest`) are test scope. The other JDBC drivers live in the `integration` Maven profile.
- Server databases are tested only when `-Dsfq.it.<dialect>.url=...` is set (surefire forwards `-D` properties to the test JVM). PostgreSQL and CockroachDB URLs need `stringtype=unspecified` so JSON strings bind to JSONB. Snowflake has no local server, so it is covered by string tests only.
- CI (`.github/workflows/ci.yml`) runs `mvn verify` on Java 17, 21 and 25, plus `scripts/run-integration.sh postgres`; run that workflow by hand to pick other databases. `release.yml` publishes to Maven Central on a `v*` tag that matches the pom version (see RELEASING.md). The README's Installation section shows the released version: bump it with each release.

## Architecture

Package `io.github.ashishlohia70.sqlflexquery` holds the user API; `.dialect` holds the SPI and the built-in dialects.

**Request flow:** `QueryBuilder` (mutable state) → `build()` → `Clauses` (static clause builders) → `Dialect`. `build()` fills the template with `Template.fill`, which replaces the **first** occurrence of each marker by index (no regex, so `$1` stays literal). It throws if a clause has content but its marker is missing. One call returns `searchQuery` + `params`, `countQuery` + `countParams`, and the applied `page` / `size` (which `OffsetPage.build` reads, so request defaults show in the response). A template without `SELECT_COLUMNS` keeps its own select list (e.g. `SELECT u.*` for a JPA entity), so its count wraps the query: `SELECT COUNT(1) AS count FROM (...) sfq_count`, unless `modifyCountQuery` is set, which then gets the unwrapped query.

**Placeholder numbering:** every `Clauses` method appends to the shared `params` list and numbers from `params.size()` (the number only shows with native placeholders; the default is `?`). Build order sets the param order: text search (OR group), where, cursor predicate, having. `QueryBuilder.having()` stores criteria in the same `where` list with `having=true` (records are immutable, so there's no mutation as in Node); `build()` splits them.

**Shared definitions:** `QueryBuilder.toDefinition()` freezes a copy of the builder into an immutable `QueryDefinition`. That private snapshot is never changed or handed out. `newQuery()` copies it into a fresh builder linked to the definition:
- `baseQuery`, `columnMapper` and `mapColumn` throw.
- `where`, `textSearch` and `having` append to the fixed conditions.
- The first non-empty `orderBy` replaces the default sort (the `sortIsDefault` flag). The `tieBreaker` isn't part of `sortBy`: `QueryBuilder.orderTerms()` appends it (in the last term's direction, ASC with no sort) whenever the query is sorted or paginated and the sort lacks it. Everything that reads the sort for SQL or cursors (`build()`, `CursorMeta`, the binder's cursor check and select) must use `orderTerms()`, not `sortBy`.
- `reset()` returns to the definition's state.

`copy()`, `reset()` and `newQuery()` all go through `QueryBuilder.load()`, so a new builder field must be added there.

**Request input:** `QueryDefinition.newQuery(QueryRequest)` hands a fresh builder to the package-private `RequestBinder`. `QueryRequest.Condition` / `SortTerm` hold `Operation` / `SortDirection` enums, so JSON libraries reject unknown names before the binder runs. `newQuery(Map)` first parses URL parameters with the package-private `QueryStrings`, which only checks syntax (`search[k]`, `filter[k][op]`, `having[k][op]`, `sort=-a,b`, ...) and ignores other names. It then binds with the parse problems prepended and a `RequestPaths` that labels problems by parameter (`filter[age][gte]`) and spells operations as in URLs (`startsWith`); `RequestPaths.RECORD` gives `where[1].value` and `STARTS_WITH`. New binder messages must go through `paths` for both. The binder:
- Accepts only keys of the column mapper minus `hidden(...)` keys. It must never fall back to `Identifiers` quoting for a client key, because that would let a client filter or sort on any column the template reaches. An empty request select list selects the allowed keys, never `*`.
- Rejects `LIKE`/`NOT_LIKE`; clients get `CONTAINS` / `STARTS_WITH` / `ENDS_WITH`.
- Converts values with `ValueType`. Dates become `java.sql.Date` / `Timestamp`, the types every JDBC driver binds and `Jdbc.readRows` returns.
- Enforces `RequestLimits` and always paginates.
- Decodes the cursor early, so a bad cursor is a request problem. `Cursors.resolve` converts each cursor value with the key's `ValueType` (in `build()` too), so a tampered token is a 400, not a database error.
- Applies the per-key rules: `sortable` keys only (when set), `filterable` operations per key (all three condition lists), no `nullable` sort key in cursor mode (`cursorMode` mirrors `paginate()`'s choice), `RequestLimits.maxOffset` on page numbers, and `after` / `before` only with a `tieBreaker`. In cursor mode it adds the `orderTerms()` keys to a non-empty select list, because `CursorPage.build` reads them from every row.
- Collects every problem into one `QueryRequestException`, then throws; error messages shorten client text with `echo()`.

`toDefinition()` rejects `hidden` / `valueTypes` / `sortable` / `filterable` / `nullable` / `tieBreaker` keys that aren't mapped, so a typo can't silently expose a key. It also requires a `tieBreaker` (mapped, not hidden, not nullable) when the definition has cursor pagination, rejects nullable keys in a cursor definition's sort, and with `requireValueTypes()` rejects allowed keys that have no type. Untyped keys still bind client values raw by default: making types mandatory would break every definition, and `toDefinition()` can't tell which definitions will take requests.

**Describing a definition:** `QueryDefinition.describe()` returns `QueryDescription.of(snapshot)`, which reports what the binder allows: allowed keys (sorted by name) with type, operations, `sortable` and `nullable`, then the default select list (as the binder fills it, sort keys appended for cursor pages), default sort, `tieBreaker`, default `paging`, page size and `RequestLimits`. Clients are meant to receive it, so it must never name hidden keys, mapper expressions or the definition's conditions: the select list and sort are filtered to allowed keys. The rules live in the static helpers at the end of `RequestBinder` (`allowedKeys`, `operations`, `sortable`, `hasSelectMarker`, `pageSize`), which the binder uses too. A new binder rule that changes what a request may do must go there and into `QueryDescription`. `QueryDescriptionTest` cross-checks every key × operation, sorting, selecting and an empty request's defaults against `newQuery(request)`.

**Text matches:** `CONTAINS` / `STARTS_WITH` / `ENDS_WITH` escape the value with `!` and write `LIKE ? ESCAPE '!'`. A backslash isn't used because it is special in MySQL string literals. `Dialect.likeWildcards()` lists the characters to escape: `%_` by default, `%_[` on mssql. Never add a character there that the dialect doesn't treat as a wildcard: Oracle raises ORA-01424 for an escape before anything else.

**Dialect SPI:** `Dialect` is an interface with defaults for everything except `name`, `nativePlaceholder`, `openQuote` and `closeQuote`. `placeholderStyle()` defaults to `JDBC`, and the default `placeholder(n)` returns `?` for `JDBC`, `nativePlaceholder(n)` for `NATIVE`, and `:p<n>` for `NAMED` (names from `PlaceholderStyle.parameterName`, the same ones `QueryResult.namedParams()` / `SqlStatement.namedParams()` derive from the params list). `NAMED` exists because Hibernate and Spring's `NamedParameterJdbcTemplate` reject `?` next to a template's own `:name` parameters. `withPlaceholders(...)` and `withIdentifierCase(...)` wrap a dialect in the package-private `CustomizedDialect` decorator, which must forward every interface method except `placeholder` (left to the interface default so it sees the wrapper's style): add new `Dialect` methods there too. `Dialects` is the registry (custom registrations win over built-ins, global to the JVM). `Dialects.detect(DataSource|Connection)` maps `DatabaseMetaData.getDatabaseProductName()` to a dialect, checking custom registrations under the lower-cased product name first; CockroachDB's driver reports PostgreSQL. `CockroachDialect` extends `PostgresDialect`.

- `mergesPaginationWithOrderBy` (mssql, oracle): `OFFSET ... FETCH` goes into the `ORDER_BY` slot. Only mssql invents `ORDER BY (SELECT NULL)` when there is no sort: Oracle doesn't need one, and that expression is invalid on Oracle before 23ai.
- `identifierCase()` is `UPPER` for Oracle and Snowflake, so plain keys match columns created unquoted.
- `returningStyle()` (RETURNING / OUTPUT / NONE) and `supportsMultiRowValues()` (false on Oracle → `INSERT ALL ... SELECT 1 FROM DUAL`) drive the statement builders.

**Identifiers** (`Identifiers.key/quote`): mapped keys are inserted verbatim. Unmapped keys are parsed: a plain name is case-folded and quoted, a pre-quoted name in any style is re-quoted exactly, plain parts of dotted names stay raw, and anything unparseable is quoted as one escaped identifier. This is the injection boundary for client-supplied keys; don't loosen it. `select` aliases (`expr AS "key"`) are never case-folded.

**Values written into SQL text, not bound:** page/size (must pass `Pagination.offset`/`check`) and JSON paths (must go through a `JsonPaths` formatter, which validates). Any new built-in `paginationClause` or `jsonExtract` must use these.

**Cursor pagination:** `Cursors.resolve` validates input (only `sortBy` keys are read; values must be scalars; null is rejected), `Clauses.prepareCursorClause` builds the expanded OR predicate (no row-value tuples, values repeated per branch), backward pages reverse the ORDER BY, and the query fetches `size + 1` rows. The count query is rebuilt without the cursor into its own `countParams`. `CursorPage.build` trims, re-reverses and encodes next/prev cursors. `CursorCodec` is a hand-written base64url JSON codec with typed tags (`$timestamp`, `$decimal`, ...) so values round-trip to the same Java type; its parser is strict because tokens come from clients (integers and `$decimal` are capped at 100 digits via `ValueType.MAX_DECIMAL_DIGITS` / `checkedDecimal`, and `$uuid` needs the canonical form via `ValueType.parseUuid`).

## Behaviors pinned by tests

- `BETWEEN` is half-open `(col >= ? AND col < ?)`; it throws unless given exactly two non-null values.
- EQ / NEQ / GT / LT / GTE / LTE / LIKE / NOT_LIKE with a null value throw `IllegalArgumentException` (use `isNull`); IN, BETWEEN and the text matches keep their own messages.
- Empty `IN` produces `1 = 0` and binds nothing; a non-collection/array `IN` value throws.
- Multi-column DISTINCT counts use a derived table (`... ) sfq_distinct`); single-column uses `COUNT(DISTINCT expr)`. Templates without `SELECT_COLUMNS` count in `... ) sfq_count`, and a request `select` on them is rejected (`select: this query's select list is fixed`).
- UPDATE/DELETE without conditions throw unless `allRows()` is called; `returning()` throws `UnsupportedOperationException` on mysql, oracle and snowflake. `mappedKeysOnly()` makes all three builders throw on unmapped keys; `InsertBuilder.buildBatches(maxParameters)` caps each statement at `maxParameters` values and 1000 rows.
- `RequestQueryTest` (JSON paths) and `QueryStringTest` (parameter paths) pin the exact `QueryRequestException` problem messages; clients may show them, so treat them as API.

## Conventions

- Tests assert the exact SQL (whitespace squashed with `TestSql.squash`) and the params list, for every dialect a change affects. Most SQL-shape tests use `TestSql.nativeBuilder` / `nativeHelpers` so the numbering of `$1` / `@p1` / `:1` stays visible; the default `?` is covered in `DialectsTest`. `ReadmeExamplesTest` pins the SQL shown in README.md, and the `USERS.describe()` JSON (as a JSON tree, so the README may order fields for reading): update both together.
- The README's Spring and Hibernate examples use the definitions in `FrameworkIntegrationTest` (`USERS`, `SEARCH`, `CUSTOMERS`), which runs them on JdbcTemplate, JdbcClient, NamedParameterJdbcTemplate and a JPA `EntityManager` over H2 (`MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE`, postgres dialect). `ReadmeExamplesTest` pins their SQL. Keep the README code, those definitions and the method bodies (`users`, `search`) identical.
- Definitions whose SQL is pinned need an explicit `select(...)` when they rely on the default select list: with `Map.of` mappers, the allowed-key order is unspecified.
- README definitions that take requests (`USERS`, `SEARCH`, `ORDER_SEARCH`) set `tieBreaker("id")` and type `id`, so the examples don't teach unstable pages or untyped numeric keys. Keep new request-facing examples the same way.
- `DatabaseIntegrationTest` computes expected rows in Java from the `PEOPLE` fixture, never with a second SQL query. When a change affects which rows come back, add a case there as well as a string test.
