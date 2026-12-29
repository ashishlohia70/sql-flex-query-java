package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.Dialects;
import io.github.ashishlohia70.sqlflexquery.dialect.ReturningStyle;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the generated SQL on real databases and compares the rows with expectations computed in
 * Java (never with a second SQL query).
 *
 * <p>SQLite always runs, in memory. The server databases run when their JDBC URL is given, e.g.
 * {@code mvn test -Pintegration -Dsfq.it.postgres.url=jdbc:postgresql://localhost:5432/postgres?user=...}
 * (see {@code scripts/run-integration.sh}). Keys: postgres, cockroach, mysql, mssql, oracle.
 * Snowflake has no local server, so it is covered by string tests only.
 */
class DatabaseIntegrationTest {

    record Db(String dialect, String url, String intType, String textType, String timestampType, String jsonType) {
        @Override
        public String toString() {
            return dialect;
        }
    }

    static Stream<Db> databases() {
        List<Db> dbs = new ArrayList<>();
        dbs.add(new Db("sqlite", "jdbc:sqlite::memory:", "INTEGER", "TEXT", "TIMESTAMP", "TEXT"));
        addIfConfigured(dbs, "postgres", "INT", "VARCHAR(100)", "TIMESTAMP", "JSONB");
        addIfConfigured(dbs, "cockroach", "INT", "VARCHAR(100)", "TIMESTAMP", "JSONB");
        addIfConfigured(dbs, "mysql", "INT", "VARCHAR(100)", "DATETIME(6)", "JSON");
        addIfConfigured(dbs, "mssql", "INT", "NVARCHAR(100)", "DATETIME2", "NVARCHAR(MAX)");
        addIfConfigured(dbs, "oracle", "NUMBER(10)", "VARCHAR2(100)", "TIMESTAMP", "VARCHAR2(4000)");
        return dbs.stream();
    }

    private static void addIfConfigured(List<Db> dbs, String dialect, String intType, String textType,
                                        String timestampType, String jsonType) {
        String url = System.getProperty("sfq.it." + dialect + ".url");
        if (url != null && !url.isBlank()) {
            dbs.add(new Db(dialect, url, intType, textType, timestampType, jsonType));
        }
    }

    // ---- Fixture: 24 people, built in Java ---------------------------------------------------

    record Person(int id, String name, String status, Integer age, LocalDateTime createdAt, String data,
                  String city, Integer zip) {
    }

    static final List<Person> PEOPLE = new ArrayList<>();

    static {
        String[] names = {"Ann", "anna", "Bob", "JoANNe", "Carl", "Dana", "Eve", "Frank"};
        String[] statuses = {"ACTIVE", "INACTIVE", "PENDING"};
        for (int id = 1; id <= 24; id++) {
            Integer age = id % 5 == 0 ? null : 18 + (id * 7) % 50;
            // Every sixth row shares a timestamp, so the id tie-breaker matters.
            LocalDateTime createdAt = LocalDateTime.of(2024, 1, 1, 10, 0, 0, 123_000_000).plusDays(id % 6);
            int zip = (id * 37) % 1000; // numeric order differs from text order
            String data;
            String city;
            switch (id % 4) {
                case 0 -> { data = null; city = null; }
                case 1 -> { data = "{\"city\":\"Pune\",\"zip\":" + zip + ",\"tags\":[\"x\",\"y\"]}"; city = "Pune"; }
                case 2 -> { data = "{\"city\":null,\"zip\":" + zip + "}"; city = null; }
                default -> {
                    boolean missing = id % 8 == 3;
                    data = missing ? "{\"zip\":" + zip + "}" : "{\"city\":\"Mumbai\",\"zip\":" + zip + "}";
                    city = missing ? null : "Mumbai";
                }
            }
            PEOPLE.add(new Person(id, names[(id - 1) % names.length], statuses[id % 3], age, createdAt, data, city,
                    data == null ? null : zip));
        }
    }

    private static final String TEMPLATE = """
            SELECT /*SELECT_COLUMNS*/
            FROM sfq_people p
            /*WHERE_CLAUSE*/
            /*ORDER_BY*/
            /*LIMIT_CLAUSE*/
            """;

    private static Connection open(Db db) throws SQLException {
        Connection c = DriverManager.getConnection(db.url());
        try (Statement s = c.createStatement()) {
            try {
                s.execute("DROP TABLE sfq_people");
            } catch (SQLException ignored) {
                // didn't exist
            }
            if (db.dialect().equals("sqlite")) {
                s.execute("PRAGMA case_sensitive_like = ON"); // so ignoreCase really needs LOWER()
            }
            s.execute("CREATE TABLE sfq_people (id " + db.intType() + " PRIMARY KEY, name " + db.textType()
                    + " NOT NULL, status " + db.textType() + " NOT NULL, age " + db.intType() + ", created_at "
                    + db.timestampType() + " NOT NULL, data " + db.jsonType() + ")");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Person p : PEOPLE) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", p.id());
            row.put("name", p.name());
            row.put("status", p.status());
            row.put("age", p.age());
            row.put("created_at", Timestamp.valueOf(p.createdAt()));
            row.put("data", p.data());
            rows.add(row);
        }
        // One multi-row INSERT (INSERT ALL on Oracle).
        SqlStatement insert = helpers(db).insertInto("sfq_people").rows(rows).build();
        try (PreparedStatement ps = Jdbc.prepare(c, insert)) {
            ps.executeUpdate();
        }
        assertEquals(PEOPLE.size(), count(c, "SELECT COUNT(*) FROM sfq_people", List.of()));
        return c;
    }

    private static DialectHelpers helpers(Db db) {
        return DialectHelpers.of(db.dialect());
    }

    private static QueryBuilder query(Db db) {
        DialectHelpers h = helpers(db);
        return new QueryBuilder(db.dialect())
                .baseQuery(TEMPLATE)
                .columnMapper(Map.of(
                        "createdAt", "p.created_at",
                        "city", h.jsonText("p.data", "city"),
                        "zip", h.jsonNumber("p.data", "zip")));
    }

    private static List<Map<String, Object>> rows(Connection c, String sql, List<Object> params) throws SQLException {
        try (PreparedStatement ps = Jdbc.prepare(c, sql, params); ResultSet rs = ps.executeQuery()) {
            return Jdbc.readRows(rs);
        }
    }

    private static long count(Connection c, String sql, List<Object> params) throws SQLException {
        try (PreparedStatement ps = Jdbc.prepare(c, sql, params); ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            return rs.getLong(1);
        }
    }

    /** A column by label, ignoring case (Oracle returns unquoted labels in upper case). */
    private static Object column(Map<String, Object> row, String label) {
        return row.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(label)).findFirst()
                .orElseThrow(() -> new AssertionError("no column " + label + " in " + row.keySet())).getValue();
    }

    private static List<Integer> ids(List<Map<String, Object>> rows) {
        return rows.stream().map(r -> ((Number) column(r, "id")).intValue()).toList();
    }

    private static List<Integer> expectedIds(Predicate<Person> filter, Comparator<Person> order) {
        return PEOPLE.stream().filter(filter).sorted(order).map(Person::id).toList();
    }

    private static final Comparator<Person> BY_ID = Comparator.comparingInt(Person::id);

    // ---- Tests --------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @MethodSource("databases")
    void filtersTextSearchSortAndPagination(Db db) throws SQLException {
        try (Connection c = open(db)) {
            QueryResult q = query(db)
                    .select("id", "name", "status")
                    .textSearch(Criteria.likeIgnoreCase("name", "%ann%"), Criteria.eq("status", "PENDING"))
                    .where(Criteria.in("status", List.of("ACTIVE", "PENDING")), Criteria.isNotNull("age"))
                    .orderBy(Sort.asc("id"))
                    .paginate(2, 3)
                    .build();
            List<Integer> all = expectedIds(p -> (p.name().toLowerCase(Locale.ROOT).contains("ann")
                    || p.status().equals("PENDING"))
                    && List.of("ACTIVE", "PENDING").contains(p.status()) && p.age() != null, BY_ID);
            assertTrue(all.size() > 6, "fixture should span several pages");
            assertEquals(all.subList(3, 6), ids(rows(c, q.searchQuery(), q.params())));
            assertEquals(all.size(), count(c, q.countQuery(), q.countParams()));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("databases")
    void rangesNullsAndEmptyIn(Db db) throws SQLException {
        try (Connection c = open(db)) {
            QueryResult between = query(db).select("id").where(Criteria.between("age", 30, 50)).orderBy(Sort.asc("id")).build();
            assertEquals(expectedIds(p -> p.age() != null && p.age() >= 30 && p.age() < 50, BY_ID),
                    ids(rows(c, between.searchQuery(), between.params())));

            QueryResult nulls = query(db).select("id").where(Criteria.isNull("age"), Criteria.neq("status", "ACTIVE"))
                    .orderBy(Sort.asc("id")).build();
            assertEquals(expectedIds(p -> p.age() == null && !p.status().equals("ACTIVE"), BY_ID),
                    ids(rows(c, nulls.searchQuery(), nulls.params())));

            QueryResult none = query(db).select("id").where(Criteria.in("id", List.of()), Criteria.gt("id", 0)).build();
            assertEquals(List.of(), rows(c, none.searchQuery(), none.params()));
            assertEquals(0, count(c, none.countQuery(), none.countParams()));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("databases")
    void paginationWithoutSort(Db db) throws SQLException {
        try (Connection c = open(db)) {
            QueryResult q = query(db).select("id").where(Criteria.lte("id", 12)).paginate(2, 5).build();
            assertEquals(5, rows(c, q.searchQuery(), q.params()).size());
            assertEquals(12, count(c, q.countQuery(), q.countParams()));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("databases")
    void aTemplateWithItsOwnSelectListGetsARealCount(Db db) throws SQLException {
        try (Connection c = open(db)) {
            // As for a JPA entity: the template selects p.*, and keys are used for filters and sorting only.
            QueryResult q = new QueryBuilder(db.dialect())
                    .baseQuery("SELECT p.* FROM sfq_people p /*WHERE_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/")
                    .columnMapper(Map.of("createdAt", "p.created_at"))
                    .where(Criteria.neq("status", "INACTIVE"))
                    .orderBy(Sort.desc("createdAt"), Sort.asc("id"))
                    .paginate(2, 4)
                    .build();
            Comparator<Person> newestFirst = Comparator.comparing(Person::createdAt).reversed()
                    .thenComparingInt(Person::id);
            List<Integer> all = expectedIds(p -> !p.status().equals("INACTIVE"), newestFirst);
            assertTrue(all.size() > 8, "fixture should span several pages");
            assertEquals(all.subList(4, 8), ids(rows(c, q.searchQuery(), q.params())));
            assertEquals(all.size(), count(c, q.countQuery(), q.countParams()));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("databases")
    void theDialectIsDetectedFromTheConnection(Db db) throws SQLException {
        try (Connection c = DriverManager.getConnection(db.url())) {
            // CockroachDB's JDBC driver is PostgreSQL's, and reports PostgreSQL.
            assertEquals(db.dialect().equals("cockroach") ? "postgres" : db.dialect(), Dialects.detect(c).name());
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("databases")
    void groupByHavingAndCountQuery(Db db) throws SQLException {
        try (Connection c = open(db)) {
            QueryResult q = new QueryBuilder(db.dialect())
                    .baseQuery("SELECT /*SELECT_COLUMNS*/ FROM sfq_people p /*WHERE_CLAUSE*/ GROUP BY p.status"
                            + " /*HAVING_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/")
                    .columnMapper(Map.of("status", "p.status", "people", "COUNT(*)", "oldest", "MAX(p.age)"))
                    .select("status", "people", "oldest")
                    .where(Criteria.isNotNull("age"))
                    .having(Criteria.gt("people", 6))
                    .orderBy(Sort.desc("people"), Sort.asc("status"))
                    .modifyCountQuery(sql -> "SELECT COUNT(1) AS count FROM (" + sql + ") t")
                    .build();

            Map<String, List<Person>> groups = PEOPLE.stream().filter(p -> p.age() != null)
                    .collect(Collectors.groupingBy(Person::status, TreeMap::new, Collectors.toList()));
            List<String> expected = groups.entrySet().stream().filter(e -> e.getValue().size() > 6)
                    .sorted(Comparator.<Map.Entry<String, List<Person>>>comparingInt(e -> -e.getValue().size())
                            .thenComparing(Map.Entry::getKey))
                    .map(e -> e.getKey() + ":" + e.getValue().size() + ":"
                            + e.getValue().stream().mapToInt(Person::age).max().orElseThrow())
                    .toList();
            List<String> actual = rows(c, q.searchQuery(), q.params()).stream()
                    .map(r -> r.get("status") + ":" + ((Number) r.get("people")).intValue() + ":"
                            + ((Number) r.get("oldest")).intValue())
                    .toList();
            assertFalse(expected.isEmpty());
            assertEquals(expected, actual);
            assertEquals(expected.size(), count(c, q.countQuery(), q.countParams()));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("databases")
    void distinctCounts(Db db) throws SQLException {
        try (Connection c = open(db)) {
            QueryResult one = query(db).select("status").distinct().build();
            assertEquals(3, rows(c, one.searchQuery(), one.params()).size());
            assertEquals(3, count(c, one.countQuery(), one.countParams()));

            QueryResult pairs = query(db).select("status", "age").distinct().where(Criteria.lt("id", 20)).build();
            Set<List<Object>> expected = new HashSet<>();
            PEOPLE.stream().filter(p -> p.id() < 20).forEach(p -> expected.add(Arrays.asList(p.status(), p.age())));
            assertEquals(expected.size(), rows(c, pairs.searchQuery(), pairs.params()).size());
            assertEquals(expected.size(), count(c, pairs.countQuery(), pairs.countParams()));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("databases")
    void jsonPaths(Db db) throws SQLException {
        try (Connection c = open(db)) {
            QueryResult pune = query(db).select("id", "city", "zip").where(Criteria.eq("city", "Pune"))
                    .orderBy(Sort.asc("id")).build();
            List<Map<String, Object>> puneRows = rows(c, pune.searchQuery(), pune.params());
            assertEquals(expectedIds(p -> "Pune".equals(p.city()), BY_ID), ids(puneRows));
            for (Map<String, Object> row : puneRows) {
                Person p = PEOPLE.get(((Number) column(row, "id")).intValue() - 1);
                assertEquals("Pune", row.get("city"));
                assertEquals(p.zip().doubleValue(), ((Number) row.get("zip")).doubleValue());
            }

            // Numeric comparison and numeric (not text) ordering.
            QueryResult zips = query(db).select("id", "zip").where(Criteria.gt("zip", 400))
                    .orderBy(Sort.desc("zip"), Sort.asc("id")).build();
            assertEquals(expectedIds(p -> p.zip() != null && p.zip() > 400,
                            Comparator.comparing(Person::zip).reversed().thenComparing(BY_ID)),
                    ids(rows(c, zips.searchQuery(), zips.params())));

            // A JSON null and a missing key are both SQL NULL.
            QueryResult hasCity = query(db).select("id").where(Criteria.isNotNull("city")).orderBy(Sort.asc("id")).build();
            assertEquals(expectedIds(p -> p.city() != null, BY_ID), ids(rows(c, hasCity.searchQuery(), hasCity.params())));
            QueryResult noCity = query(db).select("id").where(Criteria.isNull("city")).orderBy(Sort.asc("id")).build();
            assertEquals(expectedIds(p -> p.city() == null, BY_ID), ids(rows(c, noCity.searchQuery(), noCity.params())));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("databases")
    void cursorPaginationVisitsEveryRowOnceInBothDirections(Db db) throws SQLException {
        try (Connection c = open(db)) {
            Comparator<Person> newestFirst = Comparator.comparing(Person::createdAt).reversed()
                    .thenComparing(Comparator.comparingInt(Person::id).reversed());
            List<Integer> expected = expectedIds(p -> !p.status().equals("INACTIVE"), newestFirst);

            List<List<Integer>> forwardPages = new ArrayList<>();
            List<String> prevCursors = new ArrayList<>();
            Cursor cursor = Cursor.first();
            CursorPage<Map<String, Object>> page;
            do {
                QueryResult q = pageQuery(db, cursor);
                page = CursorPage.build(rows(c, q.searchQuery(), q.params()), q);
                forwardPages.add(ids(page.items()));
                prevCursors.add(page.prevCursor());
                assertEquals(expected.size(), count(c, q.countQuery(), q.countParams()));
                cursor = Cursor.after(page.nextCursor());
            } while (page.hasNextPage());

            assertEquals(expected, forwardPages.stream().flatMap(List::stream).toList());
            assertEquals(4, forwardPages.size()); // 16 rows, 5 per page

            // Walk back from the last page to the first.
            List<List<Integer>> backwardPages = new ArrayList<>();
            cursor = Cursor.before(prevCursors.get(prevCursors.size() - 1));
            do {
                QueryResult q = pageQuery(db, cursor);
                page = CursorPage.build(rows(c, q.searchQuery(), q.params()), q);
                backwardPages.add(0, ids(page.items()));
                cursor = Cursor.before(page.prevCursor());
            } while (page.hasPreviousPage());
            assertEquals(forwardPages.subList(0, forwardPages.size() - 1), backwardPages);
        }
    }

    private static QueryResult pageQuery(Db db, Cursor cursor) {
        return query(db).select("id", "createdAt")
                .where(Criteria.neq("status", "INACTIVE"))
                .orderBy(Sort.desc("createdAt"), Sort.desc("id"))
                .cursorPaginate(5, cursor)
                .build();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("databases")
    void definitionSharedByRequests(Db db) throws SQLException {
        QueryDefinition notInactive = query(db).select("id")
                .where(Criteria.neq("status", "INACTIVE"))
                .orderBy(Sort.asc("id"))
                .toDefinition();
        try (Connection c = open(db)) {
            QueryResult all = notInactive.newQuery().build();
            assertEquals(expectedIds(p -> !p.status().equals("INACTIVE"), BY_ID),
                    ids(rows(c, all.searchQuery(), all.params())));

            // A request adds a filter to the fixed one, replaces the default sort and paginates.
            QueryResult q = notInactive.newQuery()
                    .where(Criteria.isNotNull("age"))
                    .orderBy(Sort.desc("createdAt"), Sort.desc("id"))
                    .paginate(2, 4)
                    .build();
            Comparator<Person> newestFirst = Comparator.comparing(Person::createdAt).reversed()
                    .thenComparing(Comparator.comparingInt(Person::id).reversed());
            List<Integer> expected = expectedIds(p -> !p.status().equals("INACTIVE") && p.age() != null, newestFirst);
            assertTrue(expected.size() > 8, "fixture should span several pages");
            assertEquals(expected.subList(4, 8), ids(rows(c, q.searchQuery(), q.params())));
            assertEquals(expected.size(), count(c, q.countQuery(), q.countParams()));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("databases")
    void requestQueries(Db db) throws SQLException {
        Map<String, String> mapper = new LinkedHashMap<>();
        mapper.put("id", "p.id");
        mapper.put("name", "p.name");
        mapper.put("status", "p.status");
        mapper.put("age", "p.age");
        mapper.put("createdAt", "p.created_at");
        mapper.put("data", "p.data");
        QueryDefinition people = new QueryBuilder(db.dialect()).baseQuery(TEMPLATE)
                .columnMapper(mapper)
                .hidden("data")
                .tieBreaker("id")
                .valueTypes(Map.of("id", ValueType.INTEGER, "age", ValueType.INTEGER, "createdAt", ValueType.TIMESTAMP))
                .toDefinition();
        try (Connection c = open(db)) {
            // Names with LIKE wildcards, outside the PEOPLE fixture (INACTIVE, so other expectations hold).
            List<Map<String, Object>> extras = new ArrayList<>();
            String[] names = {"50% off", "50_off", "a!b", "[x]"};
            for (int i = 0; i < names.length; i++) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", 101 + i);
                row.put("name", names[i]);
                row.put("status", "INACTIVE");
                row.put("created_at", Timestamp.valueOf(LocalDateTime.of(2024, 2, 1, 0, 0)));
                extras.add(row);
            }
            execute(c, helpers(db).insertInto("sfq_people").rows(extras).build(), extras.size());

            // Each search text is literal, so each matches only its own row. Unescaped, "_" alone
            // would match every name.
            List<QueryRequest.Condition> literal = Stream.of("%", "_", "!", "[x")
                    .map(text -> QueryRequest.Condition.of("name", Operation.CONTAINS, text)).toList();
            QueryResult wildcards = people.newQuery(new QueryRequest(List.of("id"), literal, null, null,
                    List.of(QueryRequest.SortTerm.asc("id")), null, null, null, null)).build();
            assertEquals(List.of(101, 102, 103, 104), ids(rows(c, wildcards.searchQuery(), wildcards.params())));

            // Values arrive as strings and are converted with valueTypes.
            QueryResult typed = people.newQuery(new QueryRequest(List.of("id", "name"),
                    List.of(QueryRequest.Condition.ignoringCase("name", Operation.CONTAINS, "ANN")),
                    List.of(QueryRequest.Condition.of("status", Operation.IN, List.of("ACTIVE", "PENDING")),
                            QueryRequest.Condition.of("age", Operation.GTE, "30"),
                            QueryRequest.Condition.of("createdAt", Operation.LT, "2024-01-04")),
                    null, List.of(QueryRequest.SortTerm.desc("createdAt"), QueryRequest.SortTerm.desc("id")),
                    1, 50, null, null)).build();
            Comparator<Person> newestFirst = Comparator.comparing(Person::createdAt).reversed()
                    .thenComparing(Comparator.comparingInt(Person::id).reversed());
            List<Integer> expected = expectedIds(p -> p.name().toLowerCase(Locale.ROOT).contains("ann")
                    && List.of("ACTIVE", "PENDING").contains(p.status()) && p.age() != null && p.age() >= 30
                    && p.createdAt().isBefore(LocalDateTime.of(2024, 1, 4, 0, 0)), newestFirst);
            assertFalse(expected.isEmpty());
            assertEquals(expected, ids(rows(c, typed.searchQuery(), typed.params())));
            assertEquals(expected.size(), count(c, typed.countQuery(), typed.countParams()));

            // The same query from a URL gives the same SQL, params and rows.
            QueryResult fromUrl = people.newQuery(QueryRequest.decodeQueryString("?select=id,name&search[name]=ANN"
                    + "&filter[status][in]=ACTIVE,PENDING&filter[age][gte]=30&filter[createdAt][lt]=2024-01-04"
                    + "&sort=-createdAt,-id&page=1&size=50")).build();
            assertEquals(typed.searchQuery(), fromUrl.searchQuery());
            assertEquals(typed.params(), fromUrl.params());
            assertEquals(expected, ids(rows(c, fromUrl.searchQuery(), fromUrl.params())));
            // Percent-encoded wildcards, in encoded parameter names, are still literal text.
            QueryResult encoded = people.newQuery(QueryRequest.decodeQueryString("select=id&sort=id"
                    + "&search%5Bname%5D=%25&search%5Bname%5D=_&search%5Bname%5D=!&search%5Bname%5D=%5Bx")).build();
            assertEquals(List.of(101, 102, 103, 104), ids(rows(c, encoded.searchQuery(), encoded.params())));

            // Cursor pages driven by requests: each sends the previous page's cursor as "after".
            QueryDefinition pages = people.newQuery().cursorPaginate(5).toDefinition();
            List<QueryRequest.SortTerm> sort = List.of(QueryRequest.SortTerm.desc("createdAt"),
                    QueryRequest.SortTerm.desc("id"));
            List<QueryRequest.Condition> active = List.of(QueryRequest.Condition.of("status", Operation.NEQ, "INACTIVE"));
            List<Integer> seen = new ArrayList<>();
            String after = null;
            do {
                QueryResult q = pages.newQuery(new QueryRequest(List.of("id", "createdAt"), null, active, null, sort,
                        null, null, after, null)).build();
                CursorPage<Map<String, Object>> page = CursorPage.build(rows(c, q.searchQuery(), q.params()), q);
                seen.addAll(ids(page.items()));
                after = page.hasNextPage() ? page.nextCursor() : null;
            } while (after != null);
            assertEquals(expectedIds(p -> !p.status().equals("INACTIVE"), newestFirst), seen);

            // The same walk through URLs.
            List<Integer> seenFromUrls = new ArrayList<>();
            String url = "select=id,createdAt&filter[status][neq]=INACTIVE&sort=-createdAt,-id";
            while (url != null) {
                QueryResult q = pages.newQuery(QueryRequest.decodeQueryString(url)).build();
                CursorPage<Map<String, Object>> page = CursorPage.build(rows(c, q.searchQuery(), q.params()), q);
                seenFromUrls.addAll(ids(page.items()));
                url = page.hasNextPage() ? "select=id,createdAt&filter[status][neq]=INACTIVE&sort=-createdAt,-id"
                        + "&after=" + URLEncoder.encode(page.nextCursor(), StandardCharsets.UTF_8) : null;
            }
            assertEquals(seen, seenFromUrls);

            // A client sort on a non-unique key: the tie-breaker (id) keeps every row, once each.
            // The request selects only the name; the cursor's sort keys are added to the select.
            List<Integer> byStatus = new ArrayList<>();
            String token = null;
            do {
                QueryResult q = pages.newQuery(new QueryRequest(List.of("name"), null, active, null,
                        List.of(QueryRequest.SortTerm.asc("status")), null, null, token, null)).build();
                CursorPage<Map<String, Object>> page = CursorPage.build(rows(c, q.searchQuery(), q.params()), q);
                byStatus.addAll(ids(page.items()));
                token = page.hasNextPage() ? page.nextCursor() : null;
            } while (token != null);
            assertEquals(expectedIds(p -> !p.status().equals("INACTIVE"),
                    Comparator.comparing(Person::status).thenComparingInt(Person::id)), byStatus);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("databases")
    void insertUpdateDelete(Db db) throws SQLException {
        try (Connection c = open(db)) {
            DialectHelpers h = helpers(db);
            boolean canReturn = h.dialect().returningStyle() != ReturningStyle.NONE;
            Map<String, Object> newRow = new LinkedHashMap<>();
            newRow.put("id", 100);
            newRow.put("name", "Zed");
            newRow.put("status", "NEW");
            newRow.put("created_at", Timestamp.valueOf(LocalDateTime.of(2025, 1, 1, 0, 0)));

            if (canReturn) {
                SqlStatement insert = h.insertInto("sfq_people").row(newRow).returning("id", "name").build();
                List<Map<String, Object>> returned = rows(c, insert.sql(), insert.params());
                assertEquals(1, returned.size());
                assertEquals(100, ((Number) column(returned.get(0), "id")).intValue());
                assertEquals("Zed", column(returned.get(0), "name"));
            } else {
                assertThrows(UnsupportedOperationException.class,
                        () -> h.insertInto("sfq_people").row(newRow).returning("id").build());
                execute(c, h.insertInto("sfq_people").row(newRow).build(), 1);
            }

            SqlStatement update = h.update("sfq_people").set("status", "ARCHIVED").set("age", null)
                    .where(Criteria.in("id", 1, 2, 3, 100), Criteria.neq("status", "INACTIVE")).build();
            long changed = PEOPLE.stream().filter(p -> p.id() <= 3 && !p.status().equals("INACTIVE")).count() + 1;
            execute(c, update, (int) changed);
            assertEquals(changed, count(c, "SELECT COUNT(*) FROM sfq_people WHERE status = 'ARCHIVED' AND age IS NULL", List.of()));

            execute(c, h.update("sfq_people").set("status", "X").where(Criteria.in("id", List.of())).build(), 0);

            if (canReturn) {
                SqlStatement delete = h.deleteFrom("sfq_people").where(Criteria.eq("status", "ARCHIVED")).returning("id").build();
                List<Integer> deleted = ids(rows(c, delete.sql(), delete.params()));
                assertEquals(changed, deleted.size());
                assertTrue(deleted.contains(100));
            } else {
                execute(c, h.deleteFrom("sfq_people").where(Criteria.eq("status", "ARCHIVED")).build(), (int) changed);
            }
            assertEquals(PEOPLE.size() + 1 - changed, count(c, "SELECT COUNT(*) FROM sfq_people", List.of()));
        }
    }

    private static void execute(Connection c, SqlStatement statement, int expectedRows) throws SQLException {
        try (PreparedStatement ps = Jdbc.prepare(c, statement)) {
            assertEquals(expectedRows, ps.executeUpdate(), statement.sql());
        }
    }
}
