package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.QueryRequest.Condition;
import io.github.ashishlohia70.sqlflexquery.QueryRequest.SortTerm;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.github.ashishlohia70.sqlflexquery.Operation.BETWEEN;
import static io.github.ashishlohia70.sqlflexquery.Operation.CONTAINS;
import static io.github.ashishlohia70.sqlflexquery.Operation.EQ;
import static io.github.ashishlohia70.sqlflexquery.Operation.GT;
import static io.github.ashishlohia70.sqlflexquery.Operation.GTE;
import static io.github.ashishlohia70.sqlflexquery.Operation.IN;
import static io.github.ashishlohia70.sqlflexquery.Operation.NOT_NULL;
import static io.github.ashishlohia70.sqlflexquery.Operation.NULL;
import static io.github.ashishlohia70.sqlflexquery.Operation.STARTS_WITH;
import static io.github.ashishlohia70.sqlflexquery.QueryRequest.decodeQueryString;
import static io.github.ashishlohia70.sqlflexquery.RequestQueryTest.USERS;
import static io.github.ashishlohia70.sqlflexquery.TestSql.squash;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class QueryStringTest {

    static List<String> problems(Runnable call) {
        QueryRequestException e = assertThrows(QueryRequestException.class, call::run);
        return e.problems().stream().map(QueryRequestException.Problem::toString).toList();
    }

    @Test
    void decodesARawQueryString() {
        Map<String, List<String>> decoded = decodeQueryString("?a=1&a=2&b&c=x+y&d=%E2%82%AC&&e=&f%5Bk%5D=%2C");
        assertEquals(List.of("a", "b", "c", "d", "e", "f[k]"), List.copyOf(decoded.keySet()));
        assertEquals(Map.of("a", List.of("1", "2"), "b", List.of(""), "c", List.of("x y"), "d", List.of("\u20ac"),
                "e", List.of(""), "f[k]", List.of(",")), decoded);
        assertEquals(Map.of(), decodeQueryString(null));
        assertEquals(Map.of(), decodeQueryString(""));
        assertEquals(List.of("query: malformed percent-encoding in \"a=%zz\"",
                        "query: malformed percent-encoding in \"b%2=1\""),
                problems(() -> decodeQueryString("a=%zz&ok=1&b%2=1")));
    }

    @Test
    void readsEveryPartOfARequest() {
        QueryRequest r = QueryRequest.fromParameters(decodeQueryString("select=id,%20name,,"
                + "&search[name]=ann"
                + "&filter[status]=A"
                + "&filter[age][gte]=30"
                + "&filter[role][in]=A,%20B&filter[role][in]=C"
                + "&filter[createdAt][between]=2024-01-01,2025-01-01"
                + "&filter[deletedAt][isNull]"
                + "&filter[email][is_not_null]=TRUE"
                + "&filter[name][startsWithIgnoreCase]=An"
                + "&filter[city][CONTAINS]=x"
                + "&having[orders][gt]=5"
                + "&sort=-createdAt,+name,id"
                + "&page=2&size=%2020"
                + "&after=c"
                + "&utm_source=mail&searchTerm=x&Filter[x]=1"));
        assertEquals(new QueryRequest(List.of("id", "name"),
                List.of(Condition.ignoringCase("name", CONTAINS, "ann")),
                List.of(Condition.of("status", EQ, "A"),
                        Condition.of("age", GTE, "30"),
                        Condition.of("role", IN, List.of("A", "B", "C")),
                        Condition.of("createdAt", BETWEEN, List.of("2024-01-01", "2025-01-01")),
                        Condition.of("deletedAt", NULL, null),
                        Condition.of("email", NOT_NULL, null),
                        Condition.ignoringCase("name", STARTS_WITH, "An"),
                        Condition.of("city", CONTAINS, "x")),
                List.of(Condition.of("orders", GT, "5")),
                List.of(SortTerm.desc("createdAt"), SortTerm.asc("name"), SortTerm.asc("id")),
                2, 20, "c", null), r);
    }

    @Test
    void syntaxProblemsNameTheParameter() {
        assertEquals(List.of(
                        "filter[age][regex]: unknown operation \"regex\"; use one of eq, neq, gt, gte, lt, lte, in,"
                                + " between, isNull, isNotNull, contains, startsWith, endsWith (the last three also"
                                + " with IgnoreCase, e.g. containsIgnoreCase)",
                        "filter: name the key: filter[key]=... or filter[key][operation]=...",
                        "filter[a]x: expected filter[key] or filter[key][operation]",
                        "having[a][gt][b]: expected having[key] or having[key][operation]",
                        "search[a: expected search[key] or search[key][operation]",
                        "filter[d][isNull]: takes no value: send filter[d][isNull] alone or =true",
                        "page: must be a whole number, got \"two\"",
                        "size: send it once"),
                problems(() -> QueryRequest.fromParameters(decodeQueryString("filter[age][regex]=1&filter=1"
                        + "&filter[a]x=1&having[a][gt][b]=1&search[a=1&filter[d][isNull]=false&page=two&size=1&size=2"))));
    }

    @Test
    void buildsTheQuery() {
        QueryResult q = USERS.newQuery(decodeQueryString("select=id,name&search[name]=ANN&search[email]=ANN"
                + "&filter[age][in]=30,31&filter[createdAt][lt]=2024-06-01&sort=-createdAt,name&page=3&size=10")).build();
        assertEquals("SELECT u.id AS \"id\", u.name AS \"name\" FROM users u"
                + " WHERE (LOWER(u.name) LIKE ? ESCAPE '!' OR LOWER(u.email) LIKE ? ESCAPE '!')"
                + " AND u.deleted_at IS NULL AND u.age IN (?, ?) AND u.created_at < ?"
                + " ORDER BY u.created_at DESC, u.name ASC LIMIT 10 OFFSET 20", squash(q.searchQuery()));
        assertEquals(List.of("%ann%", "%ann%", 30, 31, java.sql.Timestamp.valueOf("2024-06-01 00:00:00")), q.params());

        // An explicit operation is case-sensitive unless it ends in IgnoreCase.
        QueryResult exact = USERS.newQuery(decodeQueryString("select=id&search[name][startsWith]=An"
                + "&filter[email][endsWithIgnoreCase]=@EXAMPLE.COM")).build();
        assertEquals("SELECT u.id AS \"id\" FROM users u WHERE (u.name LIKE ? ESCAPE '!') AND u.deleted_at IS NULL"
                + " AND LOWER(u.email) LIKE ? ESCAPE '!' LIMIT 20 OFFSET 0", squash(exact.searchQuery()));
        assertEquals(List.of("An%", "%@example.com"), exact.params());

        // No parameters: the allowed keys, one default-sized page.
        assertEquals(squash(USERS.newQuery(new QueryRequest(null, null, null, null, null, null, null, null, null))
                .build().searchQuery()), squash(USERS.newQuery(Map.of()).build().searchQuery()));
    }

    @Test
    void definitionProblemsNameTheParameterToo() {
        assertEquals(List.of(
                        "filter[q][oops]: unknown operation \"oops\"; use one of eq, neq, gt, gte, lt, lte, in,"
                                + " between, isNull, isNotNull, contains, startsWith, endsWith (the last three also"
                                + " with IgnoreCase, e.g. containsIgnoreCase)",
                        "select: unknown key \"password\"",
                        "filter[age][gte]: expected a whole number, got \"x\"",
                        "filter[age][between]: between needs two values: from (included) and to (excluded)",
                        "filter[name][eqIgnoreCase]: ignoreCase only applies to contains, startsWith and endsWith",
                        "filter[age][contains]: contains only works on text; \"age\" holds a whole number",
                        "filter[name][notLike]: LIKE patterns aren't accepted; use contains, startsWith or endsWith",
                        "filter[id][in]: expected a whole number, got \"y\"",
                        "filter[tenantId]: unknown key \"tenantId\"",
                        "sort: unknown key \"tenantId\"",
                        "sort: duplicate key \"name\"",
                        "before: send either after or before, not both",
                        "page: can't be combined with a cursor (after or before)",
                        "page: must be 1 or more"),
                problems(() -> USERS.newQuery(decodeQueryString("select=id,password&filter[age][gte]=x"
                        + "&filter[age][between]=1&filter[name][eqIgnoreCase]=a&filter[age][contains]=3"
                        + "&filter[name][notLike]=a&filter[id][in]=1,y&filter[tenantId]=7&filter[q][oops]=1"
                        + "&sort=-tenantId,name,name&page=0&before=x&after=y"))));

        // Each condition is checked on its own, so repeating a parameter repeats its problem.
        assertEquals(List.of("filter[age][gt]: expected a whole number, got \"a\"",
                        "filter[age][gt]: expected a whole number, got \"b\""),
                problems(() -> USERS.newQuery(decodeQueryString("filter[age][gt]=a&filter[age][gt]=b"))));
    }

    @Test
    void acceptsTheMapsFrameworksHandOver() {
        String expected = "SELECT u.id AS \"id\" FROM users u WHERE u.deleted_at IS NULL AND u.age IN (?, ?, ?)"
                + " AND u.name IS NULL ORDER BY u.age DESC, u.name ASC LIMIT 20 OFFSET 0";

        Map<String, Object> servlet = new LinkedHashMap<>(); // request.getParameterMap()
        servlet.put("select", new String[] {"id"});
        servlet.put("filter[age][in]", new String[] {"1,2", "3"});
        servlet.put("filter[name][isNull]", new String[] {""});
        servlet.put("sort", new String[] {"-age", "name"});
        QueryResult q = USERS.newQuery(servlet).build();
        assertEquals(expected, squash(q.searchQuery()));
        assertEquals(List.of(1, 2, 3), q.params());

        Map<String, Object> multiValue = new LinkedHashMap<>(); // Spring's MultiValueMap, JAX-RS MultivaluedMap
        multiValue.put("select", List.of("id"));
        multiValue.put("filter[age][in]", List.of("1", "2,3"));
        multiValue.put("filter[name][isNull]", Arrays.asList((String) null));
        multiValue.put("sort", List.of("-age,name"));
        assertEquals(expected, squash(USERS.newQuery(multiValue).build().searchQuery()));

        Map<String, Object> single = new LinkedHashMap<>(); // @RequestParam Map<String, String>
        single.put("select", "id");
        single.put("filter[age][in]", "1,2,3");
        single.put("filter[name][isNull]", null);
        single.put("sort", "-age,name");
        assertEquals(expected, squash(USERS.newQuery(single).build().searchQuery()));

        IllegalArgumentException wrongType = assertThrows(IllegalArgumentException.class,
                () -> USERS.newQuery(Map.of("page", 2)));
        assertEquals("Query parameter \"page\" must be a String, a String[] or a collection of strings,"
                + " not java.lang.Integer", wrongType.getMessage());
        assertThrows(IllegalArgumentException.class, () -> USERS.newQuery(Map.of("select", List.of("id", 2))));
        Map<String, String> nullName = new HashMap<>();
        nullName.put(null, "x");
        assertThrows(IllegalArgumentException.class, () -> USERS.newQuery(nullName));
        assertThrows(NullPointerException.class, () -> USERS.newQuery((Map<String, ?>) null));
    }

    @Test
    void perKeyRulesAndLimitsNameTheParameter() {
        QueryDefinition users = RequestQueryTest.setup().sortable("name", "age").filterable("status", EQ, IN)
                .nullable("age").orderBy(Sort.desc("createdAt")).tieBreaker("id").cursorPaginate(10).toDefinition();
        assertEquals(List.of("filter[status][startsWith]: startsWith isn't allowed on \"status\" (allowed: eq, in)",
                        "sort: can't sort on \"email\"", "sort: \"age\" can be null, so cursor pages can't sort on it"),
                problems(() -> users.newQuery(decodeQueryString("filter[status][startsWith]=A&sort=email,-age"))));
        assertEquals(List.of("page: must be at most 501 with size 20 (at most 10000 rows can be skipped)"),
                problems(() -> USERS.newQuery(decodeQueryString("page=600"))));
        assertEquals(List.of("after: this query has no cursor pages; use page"),
                problems(() -> USERS.newQuery(decodeQueryString("after=abc"))));
    }
}
