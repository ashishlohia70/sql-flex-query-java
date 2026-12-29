package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.JsonType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static io.github.ashishlohia70.sqlflexquery.TestSql.squash;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonPathTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
            postgres  | (c #>> '{a,b,0}')                         | (c #>> '{a,b,0}')::numeric
            cockroach | (c #>> '{a,b,0}')                         | (c #>> '{a,b,0}')::numeric
            mysql     | (CASE WHEN JSON_TYPE(JSON_EXTRACT(c, '$.a.b[0]')) = 'NULL' THEN NULL ELSE JSON_UNQUOTE(JSON_EXTRACT(c, '$.a.b[0]')) END) | CAST((CASE WHEN JSON_TYPE(JSON_EXTRACT(c, '$.a.b[0]')) = 'NULL' THEN NULL ELSE JSON_UNQUOTE(JSON_EXTRACT(c, '$.a.b[0]')) END) AS DOUBLE)
            sqlite    | CAST(json_extract(c, '$.a.b[0]') AS TEXT) | CAST(json_extract(c, '$.a.b[0]') AS NUMERIC)
            mssql     | JSON_VALUE(c, '$.a.b[0]')                 | CAST(JSON_VALUE(c, '$.a.b[0]') AS FLOAT)
            oracle    | JSON_VALUE(c, '$.a.b[0]')                 | JSON_VALUE(c, '$.a.b[0]' RETURNING NUMBER)
            snowflake | GET_PATH(c, 'a.b[0]')::STRING             | GET_PATH(c, 'a.b[0]')::FLOAT
            """)
    void expressionPerDialect(String dialect, String text, String number) {
        DialectHelpers h = DialectHelpers.of(dialect);
        assertEquals(text, h.jsonText("c", "a", "b", 0));
        assertEquals(number, h.jsonNumber("c", "a", "b", 0));
        assertEquals(number, h.jsonPath("c", List.of("a", "b", 0L), JsonType.NUMBER));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
            postgres  | (o.data #>> '{total}')::numeric
            cockroach | (o.data #>> '{total}')::numeric
            mysql     | CAST((CASE WHEN JSON_TYPE(JSON_EXTRACT(o.data, '$.total')) = 'NULL' THEN NULL ELSE JSON_UNQUOTE(JSON_EXTRACT(o.data, '$.total')) END) AS DECIMAL(65,30))
            sqlite    | CAST(json_extract(o.data, '$.total') AS NUMERIC)
            mssql     | CAST(JSON_VALUE(o.data, '$.total') AS DECIMAL(38,18))
            oracle    | JSON_VALUE(o.data, '$.total' RETURNING NUMBER)
            snowflake | GET_PATH(o.data, 'total')::NUMBER(38,18)
            """)
    void decimalsCompareExactly(String dialect, String expected) {
        DialectHelpers h = DialectHelpers.of(dialect);
        assertEquals(expected, h.jsonDecimal("o.data", "total"));
        assertEquals(expected, h.jsonPath("o.data", List.of("total"), JsonType.DECIMAL));
        assertTrue(JsonType.DECIMAL.isNumeric() && JsonType.NUMBER.isNumeric() && !JsonType.TEXT.isNumeric());
    }

    @Test
    void worksAnywhereAColumnDoesThroughTheMapper() {
        DialectHelpers h = DialectHelpers.of("postgres");
        QueryResult q = new QueryBuilder("postgres")
                .baseQuery("SELECT /*SELECT_COLUMNS*/ FROM users u /*WHERE_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/")
                .columnMapper(Map.of(
                        "id", "u.id",
                        "city", h.jsonText("u.data", "address", "city"),
                        "age", h.jsonNumber("u.data", "age")))
                .select("id", "city", "age")
                .where(Criteria.eq("city", "Pune"), Criteria.gt("age", 30))
                .orderBy(Sort.desc("age"))
                .build();
        assertEquals("SELECT u.id AS \"id\", (u.data #>> '{address,city}') AS \"city\", (u.data #>> '{age}')::numeric AS \"age\""
                + " FROM users u WHERE (u.data #>> '{address,city}') = ? AND (u.data #>> '{age}')::numeric > ?"
                + " ORDER BY (u.data #>> '{age}')::numeric DESC", squash(q.searchQuery()));
        assertEquals(List.of("Pune", 30), q.params());
    }

    @Test
    void rejectsPathsThatCouldBreakOutOfTheLiteral() {
        DialectHelpers h = DialectHelpers.of("oracle");
        for (Object bad : Arrays.asList("a'b", "a.b", "first-name", "1abc", "", " a", -1, 1.5, null, List.of("x"))) {
            assertThrows(IllegalArgumentException.class, () -> h.jsonText("u.data", bad), String.valueOf(bad));
        }
        assertThrows(IllegalArgumentException.class, () -> h.jsonText("u.data"));
        assertThrows(IllegalArgumentException.class, () -> h.jsonText(" ", "a"));
    }
}
