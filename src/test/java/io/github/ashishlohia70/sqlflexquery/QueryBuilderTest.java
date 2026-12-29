package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.PlaceholderStyle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static io.github.ashishlohia70.sqlflexquery.TestSql.nativeBuilder;
import static io.github.ashishlohia70.sqlflexquery.TestSql.squash;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueryBuilderTest {

    static final String BASE = """
            SELECT /*SELECT_COLUMNS*/
            FROM users u
            /*WHERE_CLAUSE*/
            /*ORDER_BY*/
            /*LIMIT_CLAUSE*/
            """;

    private static QueryBuilder pg() {
        return nativeBuilder("postgres").baseQuery(BASE);
    }

    @Test
    void selectStarWithNoFilters() {
        QueryResult q = pg().build();
        assertEquals("SELECT * FROM users u", squash(q.searchQuery()));
        assertEquals("SELECT COUNT(1) AS count FROM users u", squash(q.countQuery()));
        assertEquals(List.of(), q.params());
        assertNull(q.cursorMeta());
    }

    @Test
    void mappedColumnsAreAliasedAndSortedByExpression() {
        QueryResult q = pg()
                .columnMapper(Map.of("id", "u.id", "createdAt", "u.created_at"))
                .select("id", "name", "createdAt")
                .orderBy(Sort.desc("createdAt"))
                .paginate(1, 10)
                .build();
        assertEquals("SELECT u.id AS \"id\", \"name\", u.created_at AS \"createdAt\" FROM users u"
                + " ORDER BY u.created_at DESC LIMIT 10 OFFSET 0", squash(q.searchQuery()));
    }

    @Test
    void everyOperationAndPlaceholderNumbering() {
        QueryResult q = pg()
                .columnMapper(Map.of("ageYears", "u.age_years"))
                .textSearch(Criteria.likeIgnoreCase("name", "%John%"), Criteria.notLike("email", "%@spam.com"))
                .where(
                        Criteria.eq("status", "ACTIVE"),
                        Criteria.neq("tier", "BRONZE"),
                        Criteria.gte("ageYears", 18),
                        Criteria.lt("score", 100),
                        Criteria.gt("height", 150),
                        Criteria.lte("weight", 80),
                        Criteria.in("role", List.of("ADMIN", "EDITOR")),
                        Criteria.between("joined", "2024-01-01", "2025-01-01"),
                        Criteria.isNull("deletedAt"),
                        Criteria.isNotNull("verifiedAt"))
                .paginate(3, 25)
                .build();
        assertEquals("SELECT * FROM users u WHERE (LOWER(\"name\") LIKE $1 OR \"email\" NOT LIKE $2)"
                + " AND \"status\" = $3 AND \"tier\" <> $4 AND u.age_years >= $5 AND \"score\" < $6"
                + " AND \"height\" > $7 AND \"weight\" <= $8 AND \"role\" IN ($9, $10)"
                + " AND (\"joined\" >= $11 AND \"joined\" < $12) AND \"deletedAt\" IS NULL"
                + " AND \"verifiedAt\" IS NOT NULL LIMIT 25 OFFSET 50", squash(q.searchQuery()));
        assertEquals(List.of("%john%", "%@spam.com", "ACTIVE", "BRONZE", 18, 100, 150, 80,
                "ADMIN", "EDITOR", "2024-01-01", "2025-01-01"), q.params());
        assertEquals(q.params(), q.countParams());
        assertTrue(squash(q.countQuery()).startsWith("SELECT COUNT(1) AS count FROM users u WHERE (LOWER"));
        assertTrue(!q.countQuery().contains("LIMIT"));
    }

    @Test
    void emptyInMatchesNothingAndKeepsLaterPlaceholdersAligned() {
        QueryResult q = pg().where(Criteria.in("role", List.of()), Criteria.eq("status", "ACTIVE")).build();
        assertEquals("SELECT * FROM users u WHERE 1 = 0 AND \"status\" = $1", squash(q.searchQuery()));
        assertEquals(List.of("ACTIVE"), q.params());

        QueryResult search = pg().textSearch(Criteria.in("role"), Criteria.like("name", "%jo%")).build();
        assertEquals("SELECT * FROM users u WHERE (1 = 0 OR \"name\" LIKE $1)", squash(search.searchQuery()));
    }

    @Test
    void inAcceptsArraysIncludingPrimitiveArrays() {
        QueryResult q = pg().where(Criteria.in("id", new int[] {1, 2, 3}), Criteria.of("code", Operation.IN, new String[] {"a"}))
                .build();
        assertEquals("SELECT * FROM users u WHERE \"id\" IN ($1, $2, $3) AND \"code\" IN ($4)", squash(q.searchQuery()));
        assertEquals(List.of(1, 2, 3, "a"), q.params());
    }

    @Test
    void inAndBetweenRejectInvalidValues() {
        for (Object value : Arrays.asList(null, "ADMIN", 5, Map.of("a", 1))) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> pg().where(Criteria.of("role", Operation.IN, value)).build());
            assertEquals("IN operation requires an array of values.", e.getMessage());
        }
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> pg().where(Criteria.of("age", Operation.BETWEEN, List.of(1, 2, 3))).build());
        assertEquals("BETWEEN operation requires an array of two values.", e.getMessage());
    }

    @Test
    void comparingWithNullThrowsInsteadOfMatchingNothing() {
        // "manager" = NULL is never true: neither drop the condition nor write it.
        IllegalArgumentException eq = assertThrows(IllegalArgumentException.class,
                () -> pg().where(Criteria.eq("manager", null)).build());
        assertEquals("EQ on \"manager\" has a null value, which matches no rows. Use Criteria.isNull(\"manager\")"
                + " or isNotNull(...) to match nulls.", eq.getMessage());
        for (Criteria c : List.of(Criteria.neq("a", null), Criteria.gt("a", null), Criteria.lte("a", null),
                Criteria.like("a", null), Criteria.of("a", Operation.NOT_LIKE, null))) {
            assertThrows(IllegalArgumentException.class, () -> pg().where(c).build(), c.toString());
        }
        IllegalArgumentException between = assertThrows(IllegalArgumentException.class,
                () -> pg().where(Criteria.between("age", 18, null)).build());
        assertEquals("BETWEEN on \"age\" has a null bound, which matches no rows. Use gte() or lt() for an"
                + " open-ended range.", between.getMessage());
        // Statements too: an UPDATE ... WHERE id = NULL would quietly change nothing.
        assertThrows(IllegalArgumentException.class, () -> DialectHelpers.of("postgres").update("users")
                .set("status", "X").where(Criteria.eq("id", null)).build());
        // NULL itself is still bound where it is a value.
        assertEquals(Arrays.asList((Object) null), DialectHelpers.of("postgres").update("users")
                .set("manager", null).where(Criteria.isNull("manager")).build().params());
        assertEquals("SELECT * FROM users u WHERE \"manager\" IS NULL",
                squash(pg().where(Criteria.isNull("manager")).build().searchQuery()));
    }

    @Test
    void havingGoesAfterWhereWithContinuedNumbering() {
        String template = "SELECT /*SELECT_COLUMNS*/ FROM orders o /*WHERE_CLAUSE*/ GROUP BY o.customer_id"
                + " /*HAVING_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/";
        QueryResult q = nativeBuilder("postgres")
                .baseQuery(template)
                .columnMapper(Map.of("customerId", "o.customer_id", "orders", "COUNT(*)", "total", "SUM(o.amount)"))
                .select("customerId", "orders", "total")
                .where(Criteria.eq("status", "PAID"))
                .having(Criteria.gt("orders", 5))
                .where(Criteria.gte("total", 1000).forHaving())
                .orderBy(Sort.desc("total"))
                .paginate(1, 20)
                .modifyCountQuery(sql -> "SELECT COUNT(1) AS count FROM (" + sql + ") t")
                .build();
        assertEquals("SELECT o.customer_id AS \"customerId\", COUNT(*) AS \"orders\", SUM(o.amount) AS \"total\""
                + " FROM orders o WHERE \"status\" = $1 GROUP BY o.customer_id HAVING COUNT(*) > $2"
                + " AND SUM(o.amount) >= $3 ORDER BY SUM(o.amount) DESC LIMIT 20 OFFSET 0", squash(q.searchQuery()));
        assertEquals("SELECT COUNT(1) AS count FROM (SELECT 1 FROM orders o WHERE \"status\" = $1"
                + " GROUP BY o.customer_id HAVING COUNT(*) > $2 AND SUM(o.amount) >= $3) t", squash(q.countQuery()));
        assertEquals(List.of("PAID", 5, 1000), q.params());
    }

    @Test
    void distinctWithOneColumnCountsDistinctValues() {
        QueryResult q = pg().columnMapper(Map.of("email", "u.email")).select("email").distinct().build();
        assertEquals("SELECT DISTINCT u.email AS \"email\" FROM users u", squash(q.searchQuery()));
        assertEquals("SELECT COUNT(DISTINCT u.email) AS count FROM users u", squash(q.countQuery()));
    }

    @Test
    void distinctWithSeveralColumnsCountsRowsOfTheDistinctQuery() {
        QueryResult q = pg().columnMapper(Map.of("email", "u.email"))
                .select("email", "name")
                .distinct()
                .where(Criteria.eq("status", "ACTIVE"))
                .orderBy(Sort.asc("email"))
                .paginate(1, 5)
                .build();
        assertEquals("SELECT COUNT(1) AS count FROM (SELECT DISTINCT u.email AS \"email\", \"name\" FROM users u"
                + " WHERE \"status\" = $1) sfq_distinct", squash(q.countQuery()));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            postgres | SELECT u.* FROM users u WHERE "status" = $1 ORDER BY "id" ASC LIMIT 10 OFFSET 10 | SELECT COUNT(1) AS count FROM (SELECT u.* FROM users u WHERE "status" = $1) sfq_count
            mysql    | SELECT u.* FROM users u WHERE `status` = ? ORDER BY `id` ASC LIMIT 10 OFFSET 10 | SELECT COUNT(1) AS count FROM (SELECT u.* FROM users u WHERE `status` = ?) sfq_count
            mssql    | SELECT u.* FROM users u WHERE [status] = @p1 ORDER BY [id] ASC OFFSET 10 ROWS FETCH NEXT 10 ROWS ONLY | SELECT COUNT(1) AS count FROM (SELECT u.* FROM users u WHERE [status] = @p1) sfq_count
            oracle   | SELECT u.* FROM users u WHERE "STATUS" = :1 ORDER BY "ID" ASC OFFSET 10 ROWS FETCH NEXT 10 ROWS ONLY | SELECT COUNT(1) AS count FROM (SELECT u.* FROM users u WHERE "STATUS" = :1) sfq_count
            """)
    void aTemplateWithItsOwnSelectListIsCountedInADerivedTable(String dialect, String search, String count) {
        // As for a JPA entity: the template selects u.*, and keys are used for filters and sorting only.
        QueryResult q = nativeBuilder(dialect)
                .baseQuery("SELECT u.* FROM users u /*WHERE_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/")
                .where(Criteria.eq("status", "A"))
                .orderBy(Sort.asc("id"))
                .paginate(2, 10)
                .build();
        assertEquals(search, squash(q.searchQuery()));
        assertEquals(count, squash(q.countQuery()));
        assertEquals(List.of("A"), q.countParams());
    }

    @Test
    void modifyCountQueryGetsAFixedSelectListUnwrapped() {
        QueryResult q = pg().baseQuery("SELECT u.id, u.name FROM users u /*WHERE_CLAUSE*/")
                .where(Criteria.eq("status", "A"))
                .modifyCountQuery(sql -> "SELECT COUNT(*) FROM (" + sql + ") x")
                .build();
        assertEquals("SELECT COUNT(*) FROM (SELECT u.id, u.name FROM users u WHERE \"status\" = $1) x",
                squash(q.countQuery()));
    }

    @Test
    void theResultCarriesThePageAndSize() {
        QueryResult offset = pg().paginate(3, 25).build();
        assertEquals(3, offset.page());
        assertEquals(25, offset.size());
        QueryResult unpaginated = pg().build();
        assertEquals(0, unpaginated.page());
        assertEquals(0, unpaginated.size());
        QueryResult cursor = pg().orderBy(Sort.asc("id")).cursorPaginate(10).build();
        assertEquals(0, cursor.page());
        assertEquals(10, cursor.size());
    }

    @Test
    void namedPlaceholdersLeaveTheTemplatesOwnParametersAlone() {
        String template = """
                SELECT /*SELECT_COLUMNS*/
                FROM users u
                LEFT JOIN (SELECT user_id, COUNT(*) AS n FROM orders WHERE created_at >= :since GROUP BY user_id) o
                  ON o.user_id = u.id
                /*WHERE_CLAUSE*/
                /*ORDER_BY*/
                /*LIMIT_CLAUSE*/
                """;
        String token = CursorCodec.encode(Map.of("id", 40));
        QueryResult q = new QueryBuilder("postgres")
                .placeholders(PlaceholderStyle.NAMED)
                .baseQuery(template)
                .columnMapper(Map.of("id", "u.id", "name", "u.name", "orders", "COALESCE(o.n, 0)"))
                .select("id", "name", "orders")
                .textSearch(Criteria.contains("name", "ann").ignoringCase())
                .where(Criteria.gte("orders", 3))
                .orderBy(Sort.asc("id"))
                .cursorPaginate(20, Cursor.after(token))
                .build();
        assertEquals("SELECT u.id AS \"id\", u.name AS \"name\", COALESCE(o.n, 0) AS \"orders\" FROM users u"
                + " LEFT JOIN (SELECT user_id, COUNT(*) AS n FROM orders WHERE created_at >= :since GROUP BY user_id) o"
                + " ON o.user_id = u.id WHERE (LOWER(u.name) LIKE :p1 ESCAPE '!') AND COALESCE(o.n, 0) >= :p2"
                + " AND (u.id > :p3) ORDER BY u.id ASC LIMIT 21 OFFSET 0", squash(q.searchQuery()));
        assertEquals(Map.of("p1", "%ann%", "p2", 3, "p3", 40L), q.namedParams()); // cursor numbers decode as Long
        // The count leaves the cursor out, so it binds fewer names.
        assertTrue(q.countQuery().contains(":since"));
        assertEquals(Map.of("p1", "%ann%", "p2", 3), q.namedCountParams());
    }

    // ---- OffsetPage ---------------------------------------------------------------------------

    @Test
    void offsetPagesComputeTheTotals() {
        QueryResult second = pg().paginate(2, 10).build();
        OffsetPage<String> page = OffsetPage.build(List.of("k", "l"), 25, second);
        assertEquals(List.of("k", "l"), page.items());
        assertEquals(2, page.page());
        assertEquals(10, page.size());
        assertEquals(25, page.total());
        assertEquals(3, page.totalPages());
        assertTrue(page.hasNextPage());
        assertTrue(page.hasPreviousPage());

        OffsetPage<String> last = OffsetPage.build(List.of("u"), 21, pg().paginate(3, 10).build());
        assertEquals(3, last.totalPages());
        assertEquals(false, last.hasNextPage());

        OffsetPage<String> exact = OffsetPage.build(List.of(), 20, pg().paginate(2, 10).build());
        assertEquals(2, exact.totalPages());
        assertEquals(false, exact.hasNextPage());

        OffsetPage<String> empty = OffsetPage.build(List.of(), 0, pg().paginate(1, 10).build());
        assertEquals(0, empty.totalPages());
        assertEquals(false, empty.hasNextPage());
        assertEquals(false, empty.hasPreviousPage());

        OffsetPage<Integer> lengths = page.map(String::length);
        assertEquals(List.of(1, 1), lengths.items());
        assertEquals(25, lengths.total());
        assertTrue(lengths.hasNextPage());
    }

    @Test
    void offsetPagesNeedAnOffsetPaginatedResult() {
        assertThrows(IllegalArgumentException.class, () -> OffsetPage.build(List.of(), 0, pg().build()));
        QueryResult cursor = pg().orderBy(Sort.asc("id")).cursorPaginate(10).build();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> OffsetPage.build(List.of(), 0, cursor));
        assertTrue(e.getMessage().contains("CursorPage.build()"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> OffsetPage.build(List.of(), -1, pg().paginate(1, 10).build()));
    }

    @Test
    void missingMarkerForAClauseWithContentThrows() {
        QueryBuilder noWhere = nativeBuilder("postgres")
                .baseQuery("SELECT * FROM users /*ORDER_BY*/ /*LIMIT_CLAUSE*/")
                .where(Criteria.eq("tenantId", 7));
        IllegalStateException e = assertThrows(IllegalStateException.class, noWhere::build);
        assertTrue(e.getMessage().contains("/*WHERE_CLAUSE*/"), e.getMessage());

        QueryBuilder noLimit = nativeBuilder("postgres").baseQuery("SELECT * FROM users").paginate(1, 10);
        assertThrows(IllegalStateException.class, noLimit::build);

        // No content, no marker needed.
        assertEquals("SELECT id FROM users", nativeBuilder("postgres").baseQuery("SELECT id FROM users").build().searchQuery());
    }

    @Test
    void onlyTheFirstMarkerIsReplacedAndDollarSignsStayLiteral() {
        QueryResult q = nativeBuilder("postgres")
                .baseQuery("SELECT * FROM a /*WHERE_CLAUSE*/ UNION ALL SELECT * FROM b /*WHERE_CLAUSE*/")
                .where(Criteria.eq("x", 1))
                .build();
        assertEquals("SELECT * FROM a WHERE \"x\" = $1 UNION ALL SELECT * FROM b /*WHERE_CLAUSE*/", squash(q.searchQuery()));
    }

    @Test
    void paginationValidation() {
        assertThrows(IllegalArgumentException.class, () -> pg().paginate(-1, 10));
        assertThrows(IllegalArgumentException.class, () -> pg().paginate(1, -10));
        assertThrows(IllegalArgumentException.class, () -> pg().paginate(Long.MAX_VALUE, 10).build());
        assertEquals("SELECT * FROM users u", squash(pg().paginate(0, 10).build().searchQuery()));
        assertEquals("SELECT * FROM users u", squash(pg().paginate(3, 0).build().searchQuery()));
    }

    @Test
    void requiresABaseQuery() {
        assertThrows(IllegalStateException.class, () -> nativeBuilder("postgres").build());
    }

    @Test
    void copyIsIndependentAndResetClearsState() {
        QueryBuilder base = pg().where(Criteria.eq("tenantId", 7));
        QueryBuilder perRequest = base.copy().where(Criteria.eq("status", "ACTIVE"));
        assertEquals(List.of(7), base.build().params());
        assertEquals(List.of(7, "ACTIVE"), perRequest.build().params());

        QueryBuilder reset = perRequest.reset().baseQuery(BASE);
        assertEquals("SELECT * FROM users u", squash(reset.build().searchQuery()));
    }

    @Test
    void sortDirectionAndOperationParsing() {
        assertEquals(SortDirection.DESC, SortDirection.from("desc"));
        assertThrows(IllegalArgumentException.class, () -> SortDirection.from("DESC; DROP TABLE users"));
        assertEquals(Operation.NOT_LIKE, Operation.from("not_like"));
        assertEquals(Operation.NOT_LIKE, Operation.from("notLike"));
        assertEquals(Operation.STARTS_WITH, Operation.from("startsWith"));
        assertEquals(Operation.STARTS_WITH, Operation.from(" STARTS_WITH "));
        assertEquals(Operation.NULL, Operation.from("isNull"));
        assertEquals(Operation.NOT_NULL, Operation.from("isNotNull"));
        assertEquals(Operation.NOT_NULL, Operation.from("notNull"));
        assertThrows(IllegalArgumentException.class, () -> Operation.from("REGEX"));
        assertThrows(IllegalArgumentException.class, () -> Operation.from(null));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
            postgres  | (LOWER(u.name) LIKE $1 ESCAPE '!' OR u.code LIKE $2 ESCAPE '!' OR u.code LIKE $3 ESCAPE '!')
            cockroach | (LOWER(u.name) LIKE $1 ESCAPE '!' OR u.code LIKE $2 ESCAPE '!' OR u.code LIKE $3 ESCAPE '!')
            mysql     | (u.name LIKE ? ESCAPE '!' OR u.code LIKE ? ESCAPE '!' OR u.code LIKE ? ESCAPE '!')
            sqlite    | (LOWER(u.name) LIKE ? ESCAPE '!' OR u.code LIKE ? ESCAPE '!' OR u.code LIKE ? ESCAPE '!')
            mssql     | (LOWER(u.name) LIKE @p1 ESCAPE '!' OR u.code LIKE @p2 ESCAPE '!' OR u.code LIKE @p3 ESCAPE '!')
            oracle    | (LOWER(u.name) LIKE :1 ESCAPE '!' OR u.code LIKE :2 ESCAPE '!' OR u.code LIKE :3 ESCAPE '!')
            snowflake | (LOWER(u.name) LIKE ? ESCAPE '!' OR u.code LIKE ? ESCAPE '!' OR u.code LIKE ? ESCAPE '!')
            """)
    void textMatchesEscapeWildcardsOnEveryDialect(String dialect, String expected) {
        QueryResult q = nativeBuilder(dialect).baseQuery(BASE)
                .columnMapper(Map.of("name", "u.name", "code", "u.code"))
                .textSearch(Criteria.contains("name", "50%_Off!").ignoringCase(),
                        Criteria.startsWith("code", "A_[1]"),
                        Criteria.endsWith("code", "!"))
                .build();
        assertEquals("SELECT * FROM users u WHERE " + expected, squash(q.searchQuery()));
        boolean mysql = dialect.equals("mysql"); // ignoreCase relies on the collation: no LOWER()
        String bracket = dialect.equals("mssql") ? "![" : "["; // [a-z] is a wildcard on SQL Server only
        assertEquals(List.of(mysql ? "%50!%!_Off!!%" : "%50!%!_off!!%", "A!_" + bracket + "1]%", "%!!"), q.params());
    }

    @Test
    void textMatchesNeedText() {
        assertThrows(IllegalArgumentException.class, () -> pg().where(Criteria.of("name", Operation.CONTAINS, 5)).build());
        assertThrows(IllegalArgumentException.class, () -> pg().where(Criteria.contains("name", null)).build());
        QueryResult q = pg().where(Criteria.contains("name", "")).build();
        assertEquals("SELECT * FROM users u WHERE \"name\" LIKE $1 ESCAPE '!'", squash(q.searchQuery()));
        assertEquals(List.of("%%"), q.params());
    }
}
