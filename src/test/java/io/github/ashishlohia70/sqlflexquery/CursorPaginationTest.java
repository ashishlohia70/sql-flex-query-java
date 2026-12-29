package io.github.ashishlohia70.sqlflexquery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.ashishlohia70.sqlflexquery.TestSql.nativeBuilder;
import static io.github.ashishlohia70.sqlflexquery.TestSql.squash;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CursorPaginationTest {

    static final String BASE = """
            SELECT /*SELECT_COLUMNS*/
            FROM users u
            /*WHERE_CLAUSE*/
            /*HAVING_CLAUSE*/
            /*ORDER_BY*/
            /*LIMIT_CLAUSE*/
            """;
    static final Map<String, String> MAPPER = Map.of("createdAt", "u.created_at", "id", "u.id", "status", "u.status");

    private static QueryBuilder newestFirst(String dialect) {
        return nativeBuilder(dialect).baseQuery(BASE).columnMapper(MAPPER)
                .orderBy(Sort.desc("createdAt"), Sort.desc("id"));
    }

    private static Map<String, Object> values(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    @Test
    void firstPageHasNoCursorConditionAndFetchesOneExtraRow() {
        QueryResult q = newestFirst("postgres").where(Criteria.eq("status", "ACTIVE")).cursorPaginate(20).build();
        assertEquals("SELECT * FROM users u WHERE u.status = $1 ORDER BY u.created_at DESC, u.id DESC LIMIT 21 OFFSET 0",
                squash(q.searchQuery()));
        assertEquals(List.of("ACTIVE"), q.params());
        assertEquals(List.of("ACTIVE"), q.countParams());
        assertEquals(new CursorMeta(List.of(Sort.desc("createdAt"), Sort.desc("id")), 20, CursorDirection.FORWARD, false),
                q.cursorMeta());
    }

    @Test
    void multiKeyAfterCursorWithMixedDirections() {
        QueryResult q = nativeBuilder("postgres").baseQuery(BASE)
                .orderBy(Sort.asc("lastName"), Sort.desc("score"), Sort.asc("id"))
                .cursorPaginate(5, Cursor.after(values("lastName", "Smith", "score", 90, "id", 7)))
                .build();
        assertTrue(squash(q.searchQuery()).contains("WHERE (\"lastName\" > $1 OR (\"lastName\" = $2 AND \"score\" < $3)"
                + " OR (\"lastName\" = $4 AND \"score\" = $5 AND \"id\" > $6))"), q.searchQuery());
        assertEquals(List.of("Smith", "Smith", 90, "Smith", 90, 7), q.params());
    }

    @Test
    void beforeCursorFlipsComparisonsAndOrder() {
        QueryResult q = newestFirst("postgres")
                .cursorPaginate(10, Cursor.before(values("createdAt", "2024-05-01", "id", 50)))
                .build();
        assertEquals("SELECT * FROM users u WHERE (u.created_at > $1 OR (u.created_at = $2 AND u.id > $3))"
                + " ORDER BY u.created_at ASC, u.id ASC LIMIT 11 OFFSET 0", squash(q.searchQuery()));
        assertEquals(CursorDirection.BACKWARD, q.cursorMeta().direction());
        assertEquals(List.of(Sort.desc("createdAt"), Sort.desc("id")), q.cursorMeta().sortBy());
    }

    @Test
    void paramsFollowTextualOrderAndCountExcludesTheCursor() {
        QueryResult q = nativeBuilder("postgres").baseQuery(BASE)
                .textSearch(Criteria.like("name", "%jo%"))
                .where(Criteria.eq("status", "ACTIVE"))
                .having(Criteria.gt("total", 3))
                .orderBy(Sort.asc("id"))
                .cursorPaginate(10, Cursor.after(values("id", 9)))
                .build();
        assertTrue(squash(q.searchQuery()).contains(
                "WHERE (\"name\" LIKE $1) AND \"status\" = $2 AND (\"id\" > $3) HAVING \"total\" > $4"), q.searchQuery());
        assertEquals(List.of("%jo%", "ACTIVE", 9, 3), q.params());
        assertEquals("SELECT COUNT(1) AS count FROM users u WHERE (\"name\" LIKE $1) AND \"status\" = $2 HAVING \"total\" > $3",
                squash(q.countQuery()));
        assertEquals(List.of("%jo%", "ACTIVE", 3), q.countParams());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            mysql     | SELECT * FROM users u WHERE (u.created_at < ? OR (u.created_at = ? AND u.id < ?)) ORDER BY u.created_at DESC, u.id DESC LIMIT 4 OFFSET 0
            mssql     | SELECT * FROM users u WHERE (u.created_at < @p1 OR (u.created_at = @p2 AND u.id < @p3)) ORDER BY u.created_at DESC, u.id DESC OFFSET 0 ROWS FETCH NEXT 4 ROWS ONLY
            oracle    | SELECT * FROM users u WHERE (u.created_at < :1 OR (u.created_at = :2 AND u.id < :3)) ORDER BY u.created_at DESC, u.id DESC OFFSET 0 ROWS FETCH NEXT 4 ROWS ONLY
            snowflake | SELECT * FROM users u WHERE (u.created_at < ? OR (u.created_at = ? AND u.id < ?)) ORDER BY u.created_at DESC, u.id DESC LIMIT 4 OFFSET 0
            """)
    void expandedPredicateWorksOnEveryDialect(String dialect, String expected) {
        LocalDateTime t = LocalDateTime.of(2024, 6, 1, 10, 0);
        String token = CursorCodec.encode(values("createdAt", t, "id", 3L));
        QueryResult q = newestFirst(dialect).cursorPaginate(3, Cursor.after(token)).build();
        assertEquals(expected, squash(q.searchQuery()));
        assertEquals(List.of(t, t, 3L), q.params());
    }

    @Test
    void cursorReplacesPageAndPaginateReplacesCursor() {
        QueryResult cursor = newestFirst("postgres").paginate(5, 10).cursorPaginate(10).build();
        assertTrue(cursor.searchQuery().endsWith("LIMIT 11 OFFSET 0"));
        QueryResult paged = newestFirst("postgres").cursorPaginate(10).paginate(5, 10).build();
        assertTrue(paged.searchQuery().endsWith("LIMIT 10 OFFSET 40"));
        assertNull(paged.cursorMeta());
    }

    @Test
    void validation() {
        QueryBuilder noSort = nativeBuilder("postgres").baseQuery(BASE).cursorPaginate(10);
        assertThrows(IllegalStateException.class, noSort::build);
        assertThrows(IllegalArgumentException.class, () -> newestFirst("postgres").cursorPaginate(0).build());
        assertThrows(IllegalArgumentException.class,
                () -> newestFirst("postgres").cursorPaginate(10, Cursor.of("abc", "def")).build());

        String missingKey = CursorCodec.encode(values("id", 1));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> newestFirst("postgres").cursorPaginate(10, Cursor.after(missingKey)).build());
        assertTrue(e.getMessage().contains("missing a value for sort key \"createdAt\""), e.getMessage());

        String nullValue = CursorCodec.encode(values("createdAt", null, "id", 1));
        assertThrows(IllegalArgumentException.class,
                () -> newestFirst("postgres").cursorPaginate(10, Cursor.after(nullValue)).build());

        assertThrows(IllegalArgumentException.class, () -> newestFirst("postgres")
                .cursorPaginate(10, Cursor.after(values("createdAt", List.of(1), "id", 1))).build());

        // Empty strings from request parameters mean "first page".
        assertFalse(newestFirst("postgres").cursorPaginate(10, Cursor.of("", null)).build().cursorMeta().hasCursor());
    }

    @Test
    void onlySortKeysAreReadFromTheCursor() {
        String token = CursorCodec.encode(values("createdAt", "2024-01-01", "id", 5, "extra", "ignored"));
        QueryResult q = newestFirst("postgres").cursorPaginate(10, Cursor.after(token)).build();
        assertEquals(List.of("2024-01-01", "2024-01-01", 5L), q.params());
    }

    // ---- CursorPage.build -------------------------------------------------------------------

    private static List<Map<String, Object>> rows(int... ids) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int id : ids) {
            rows.add(values("createdAt", "2024-01-" + (10 + id), "id", id));
        }
        return rows;
    }

    @Test
    void forwardPages() {
        QueryResult first = newestFirst("postgres").cursorPaginate(3).build();
        CursorPage<Map<String, Object>> page = CursorPage.build(rows(9, 8, 7, 6), first);
        assertEquals(rows(9, 8, 7), page.items());
        assertTrue(page.hasNextPage());
        assertFalse(page.hasPreviousPage());
        assertNull(page.prevCursor());
        assertEquals(values("createdAt", "2024-01-17", "id", 7L), CursorCodec.decode(page.nextCursor()));

        QueryResult second = newestFirst("postgres").cursorPaginate(3, Cursor.after(page.nextCursor())).build();
        CursorPage<Map<String, Object>> last = CursorPage.build(rows(6, 5), second);
        assertEquals(rows(6, 5), last.items());
        assertFalse(last.hasNextPage());
        assertNull(last.nextCursor());
        assertTrue(last.hasPreviousPage());
        assertEquals(values("createdAt", "2024-01-16", "id", 6L), CursorCodec.decode(last.prevCursor()));
    }

    @Test
    void mappingAPageKeepsItsCursors() {
        QueryResult first = newestFirst("postgres").cursorPaginate(3).build();
        CursorPage<Map<String, Object>> page = CursorPage.build(rows(9, 8, 7, 6), first);
        CursorPage<Object> ids = page.map(row -> row.get("id"));
        assertEquals(List.of(9, 8, 7), ids.items());
        assertEquals(page.nextCursor(), ids.nextCursor());
        assertEquals(page.prevCursor(), ids.prevCursor());
        assertTrue(ids.hasNextPage());
        assertFalse(ids.hasPreviousPage());
    }

    @Test
    void backwardPagesComeBackInRequestedOrder() {
        QueryResult q = newestFirst("postgres").cursorPaginate(3, Cursor.before(values("createdAt", "2024-01-16", "id", 6)))
                .build();
        // The database returns them ascending (reversed sort) plus one look-ahead row.
        CursorPage<Map<String, Object>> page = CursorPage.build(rows(7, 8, 9, 10), q);
        assertEquals(rows(9, 8, 7), page.items());
        assertTrue(page.hasPreviousPage());
        assertTrue(page.hasNextPage());
        assertEquals(9L, CursorCodec.decode(page.prevCursor()).get("id"));
        assertEquals(7L, CursorCodec.decode(page.nextCursor()).get("id"));
    }

    @Test
    void rowsAreReadByBareNameAndIgnoringCase() {
        QueryResult q = nativeBuilder("oracle").baseQuery(BASE).orderBy(Sort.asc("u.id")).cursorPaginate(1).build();
        CursorPage<Map<String, Object>> page = CursorPage.build(List.of(values("ID", 1), values("ID", 2)), q);
        assertEquals(1L, CursorCodec.decode(page.nextCursor()).get("u.id"));

        assertThrows(IllegalStateException.class, () -> CursorPage.build(List.of(values("x", 1), values("x", 2)), q));
        assertThrows(IllegalStateException.class, () -> CursorPage.build(List.of(values("ID", null), values("ID", 2)), q));
        assertThrows(IllegalArgumentException.class,
                () -> CursorPage.build(List.of(), newestFirst("postgres").paginate(1, 10).build()));
    }

    record Order(long id, Instant createdAt) {
    }

    @Test
    void typedRowsUseASortValueFunction() {
        QueryResult q = newestFirst("postgres").cursorPaginate(1).build();
        Instant t = Instant.parse("2024-06-01T10:00:00.123456Z");
        CursorPage<Order> page = CursorPage.build(List.of(new Order(5, t), new Order(4, t)), q,
                (order, key) -> key.equals("id") ? order.id() : order.createdAt());
        assertEquals(List.of(new Order(5, t)), page.items());
        assertEquals(values("createdAt", t, "id", 5L), CursorCodec.decode(page.nextCursor()));
    }

    // ---- CursorCodec ------------------------------------------------------------------------

    @Test
    void codecRoundTripsJdbcTypes() {
        Map<String, Object> in = values(
                "s", "naïve \"quoted\" \\ \n ☃",
                "b", true,
                "l", Long.MIN_VALUE,
                "big", new BigInteger("123456789012345678901234567890"),
                "d", 0.1,
                "dec", new BigDecimal("12345.678900"),
                "ts", Timestamp.valueOf(LocalDateTime.of(2024, 6, 1, 10, 0, 0, 123456789)),
                "sqlDate", java.sql.Date.valueOf(LocalDate.of(2024, 2, 29)),
                "date", Date.from(Instant.parse("2024-06-01T10:00:00.123Z")),
                "instant", Instant.parse("2024-06-01T10:00:00.123456Z"),
                "odt", OffsetDateTime.parse("2024-06-01T10:00:00+05:30"),
                "ldt", LocalDateTime.of(2024, 6, 1, 10, 0),
                "ld", LocalDate.of(2024, 6, 1),
                "lt", LocalTime.of(23, 59, 59),
                "uuid", UUID.fromString("123e4567-e89b-12d3-a456-426614174000"));
        String token = CursorCodec.encode(in);
        assertTrue(token.matches("[A-Za-z0-9_-]+"), token);
        assertEquals(in, CursorCodec.decode(token));
        assertEquals(42L, CursorCodec.decode(CursorCodec.encode(values("i", 42))).get("i"));
    }

    @Test
    void codecRejectsUnsupportedValues() {
        assertThrows(IllegalArgumentException.class, () -> CursorCodec.encode(values("x", Double.NaN)));
        assertThrows(IllegalArgumentException.class, () -> CursorCodec.encode(values("x", new Object())));
        assertThrows(IllegalArgumentException.class, () -> CursorCodec.encode(values("x", List.of(1))));
    }

    @Test
    void codecRejectsTamperedTokens() {
        for (String json : List.of("[1,2]", "{\"a\":[1]}", "{\"a\":{\"b\":1}}", "{\"a\":{\"$evil\":\"x\"}}",
                "{\"a\":1} trailing", "{\"a\":01}", "{\"a\":1,\"a\":2}", "{\"a\":\"\\u00zz\"}", "{\"a\":1e999}",
                "{\"a\":{\"$timestamp\":\"not a date\"}}", "")) {
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> CursorCodec.decode(token), json);
            assertEquals("Invalid cursor", e.getMessage());
        }
        for (String token : List.of("not base64!", "eyJ", "x".repeat(CursorCodec.MAX_TOKEN_LENGTH + 1))) {
            assertThrows(IllegalArgumentException.class, () -> CursorCodec.decode(token), token);
        }
    }

    @Test
    void codecCapsNumbersAndReadsOnlyCanonicalUuids() {
        String hundredDigits = "9".repeat(100);
        for (String json : List.of("{\"a\":{\"$decimal\":\"1e999999999\"}}", "{\"a\":{\"$decimal\":\"1e-150\"}}",
                "{\"a\":" + hundredDigits + "9}", "{\"a\":{\"$uuid\":\"1-1-1-1-1\"}}")) {
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> CursorCodec.decode(token), json);
            assertEquals("Invalid cursor", e.getMessage());
        }
        String largest = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"a\":" + hundredDigits + "}").getBytes(StandardCharsets.UTF_8));
        assertEquals(new BigInteger(hundredDigits), CursorCodec.decode(largest).get("a"));
    }

    @Test
    void aTieBreakerEndsTheCursorSort() {
        QueryBuilder byStatus = nativeBuilder("postgres").baseQuery(BASE).columnMapper(MAPPER)
                .orderBy(Sort.asc("status")).tieBreaker("id");
        QueryResult q = byStatus.cursorPaginate(10, Cursor.after(values("status", "PAID", "id", 7))).build();
        assertEquals("SELECT * FROM users u WHERE (u.status > $1 OR (u.status = $2 AND u.id > $3))"
                + " ORDER BY u.status ASC, u.id ASC LIMIT 11 OFFSET 0", squash(q.searchQuery()));
        assertEquals(List.of(Sort.asc("status"), Sort.asc("id")), q.cursorMeta().sortBy());

        List<Map<String, Object>> rows = List.of(values("status", "PAID", "id", 8L), values("status", "PAID", "id", 9L));
        CursorPage<Map<String, Object>> page = CursorPage.build(rows, byStatus.cursorPaginate(1).build());
        assertEquals(values("status", "PAID", "id", 8L), CursorCodec.decode(page.nextCursor()));

        // With no sort at all, the tie-breaker alone orders the pages.
        QueryResult byId = nativeBuilder("postgres").baseQuery(BASE).columnMapper(MAPPER).tieBreaker("id")
                .cursorPaginate(10, Cursor.after(values("id", 7))).build();
        assertEquals("SELECT * FROM users u WHERE (u.id > $1) ORDER BY u.id ASC LIMIT 11 OFFSET 0",
                squash(byId.searchQuery()));
    }

    @Test
    void cursorValuesAreConvertedToTheirValueTypes() {
        QueryBuilder typed = newestFirst("postgres").valueTypes(Map.of("id", ValueType.LONG, "createdAt", ValueType.TIMESTAMP));
        QueryResult q = typed.cursorPaginate(10, Cursor.after(values("createdAt", "2024-06-01T10:00", "id", "7"))).build();
        Timestamp t = Timestamp.valueOf("2024-06-01 10:00:00");
        assertEquals(List.of(t, t, 7L), q.params());

        IllegalArgumentException id = assertThrows(IllegalArgumentException.class,
                () -> typed.cursorPaginate(10, Cursor.after(values("createdAt", t, "id", "x' OR 1=1"))).build());
        assertEquals("Cursor value for sort key \"id\" must be a whole number.", id.getMessage());
        IllegalArgumentException time = assertThrows(IllegalArgumentException.class,
                () -> typed.cursorPaginate(10, Cursor.after(values("createdAt", "yesterday", "id", 3))).build());
        assertEquals("Cursor value for sort key \"createdAt\" must be a date-time like 2024-06-01T10:30:00.",
                time.getMessage());
    }
}
