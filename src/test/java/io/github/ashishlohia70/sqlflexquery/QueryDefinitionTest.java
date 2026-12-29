package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.Dialects;
import io.github.ashishlohia70.sqlflexquery.dialect.PlaceholderStyle;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static io.github.ashishlohia70.sqlflexquery.TestSql.squash;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class QueryDefinitionTest {

    static final String SQL = "SELECT /*SELECT_COLUMNS*/ FROM users u /*WHERE_CLAUSE*/ /*ORDER_BY*/ /*LIMIT_CLAUSE*/";

    static QueryBuilder usersSetup(String dialect) {
        return new QueryBuilder(dialect)
                .baseQuery(SQL)
                .columnMapper(Map.of("id", "u.id", "name", "u.name", "createdAt", "u.created_at",
                        "deletedAt", "u.deleted_at"))
                .select("id", "name")
                .where(Criteria.isNull("deletedAt"))
                .orderBy(Sort.desc("createdAt"))
                .paginate(1, 20);
    }

    static final QueryDefinition USERS = usersSetup("postgres").toDefinition();

    static final String DEFAULT_SQL = "SELECT u.id AS \"id\", u.name AS \"name\" FROM users u"
            + " WHERE u.deleted_at IS NULL ORDER BY u.created_at DESC LIMIT 20 OFFSET 0";

    @Test
    void newQueryStartsFromTheDefinition() {
        QueryResult q = USERS.newQuery().build();
        assertEquals(DEFAULT_SQL, squash(q.searchQuery()));
        assertEquals(List.of(), q.params());
        assertEquals("SELECT COUNT(1) AS count FROM users u WHERE u.deleted_at IS NULL", squash(q.countQuery()));
        assertEquals(usersSetup("postgres").build(), q);
        assertSame(USERS.dialect(), USERS.newQuery().dialect());
    }

    @Test
    void requestsAddConditionsAndReplaceTheRest() {
        QueryResult q = USERS.newQuery()
                .select("id")
                .textSearch(Criteria.likeIgnoreCase("name", "%ann%"))
                .where(Criteria.eq("status", "ACTIVE"))
                .orderBy(Sort.asc("name"))
                .paginate(3, 10)
                .build();
        assertEquals("SELECT u.id AS \"id\" FROM users u WHERE (LOWER(u.name) LIKE ?) AND u.deleted_at IS NULL"
                + " AND \"status\" = ? ORDER BY u.name ASC LIMIT 10 OFFSET 20", squash(q.searchQuery()));
        assertEquals(List.of("%ann%", "ACTIVE"), q.params());

        QueryResult distinct = USERS.newQuery().select("name").distinct().paginate(0, 0).build();
        assertEquals("SELECT DISTINCT u.name AS \"name\" FROM users u WHERE u.deleted_at IS NULL"
                + " ORDER BY u.created_at DESC", squash(distinct.searchQuery()));
        assertEquals("SELECT COUNT(DISTINCT u.name) AS count FROM users u WHERE u.deleted_at IS NULL",
                squash(distinct.countQuery()));
    }

    @Test
    void theDefinitionSortIsADefault() {
        assertEquals(DEFAULT_SQL, squash(USERS.newQuery().orderBy(List.of()).build().searchQuery()));

        String replaced = squash(USERS.newQuery().orderBy("name", SortDirection.ASC).orderBy(Sort.desc("id"))
                .build().searchQuery());
        assertEquals("SELECT u.id AS \"id\", u.name AS \"name\" FROM users u WHERE u.deleted_at IS NULL"
                + " ORDER BY u.name ASC, u.id DESC LIMIT 20 OFFSET 0", replaced);

        // A plain builder still appends.
        String appended = squash(usersSetup("postgres").orderBy(Sort.asc("id")).build().searchQuery());
        assertEquals("SELECT u.id AS \"id\", u.name AS \"name\" FROM users u WHERE u.deleted_at IS NULL"
                + " ORDER BY u.created_at DESC, u.id ASC LIMIT 20 OFFSET 0", appended);
    }

    @Test
    void requestsDontLeakIntoTheDefinitionOrEachOther() {
        QueryBuilder first = USERS.newQuery().where(Criteria.eq("status", "A")).select("id").orderBy(Sort.asc("id"));
        QueryBuilder second = USERS.newQuery();
        first.where(Criteria.eq("role", "B")).build();
        assertEquals(DEFAULT_SQL, squash(second.build().searchQuery()));
        assertEquals(DEFAULT_SQL, squash(USERS.newQuery().build().searchQuery()));
    }

    @Test
    void changingTheSourceBuilderLaterDoesNotChangeTheDefinition() {
        QueryBuilder setup = usersSetup("postgres");
        QueryDefinition users = setup.toDefinition();
        setup.where(Criteria.eq("status", "A")).mapColumn("name", "u.full_name").baseQuery("SELECT 1");
        assertEquals(DEFAULT_SQL, squash(users.newQuery().build().searchQuery()));
    }

    @Test
    void theSqlAndMapperAreFixed() {
        for (QueryBuilder q : List.of(USERS.newQuery(), USERS.newQuery().copy())) {
            assertThrows(IllegalStateException.class, () -> q.baseQuery("SELECT 1"));
            assertThrows(IllegalStateException.class, () -> q.columnMapper(Map.of("name", "u.full_name")));
            assertThrows(IllegalStateException.class, () -> q.mapColumn("name", "u.full_name"));
            assertEquals(DEFAULT_SQL, squash(q.build().searchQuery()));
        }
    }

    @Test
    void placeholderStyleCanBeChangedPerRequest() {
        QueryDefinition users = usersSetup("mssql").toDefinition();
        QueryResult q = users.newQuery().placeholders(PlaceholderStyle.NATIVE)
                .where(Criteria.eq("status", "A"), Criteria.gt("id", 5)).build();
        assertEquals("SELECT u.id AS [id], u.name AS [name] FROM users u WHERE u.deleted_at IS NULL"
                + " AND [status] = @p1 AND u.id > @p2 ORDER BY u.created_at DESC OFFSET 0 ROWS FETCH NEXT 20 ROWS ONLY",
                squash(q.searchQuery()));
        assertEquals("?", users.dialect().placeholder(1));
    }

    @Test
    void resetGoesBackToTheDefinition() {
        QueryBuilder q = USERS.newQuery().where(Criteria.eq("status", "A")).select("id").orderBy(Sort.asc("id"))
                .paginate(4, 5).placeholders(PlaceholderStyle.NATIVE);
        q.reset();
        assertEquals(DEFAULT_SQL, squash(q.build().searchQuery()));
        assertEquals(Dialects.of("postgres", PlaceholderStyle.NATIVE).toString(), q.dialect().toString());
        assertThrows(IllegalStateException.class, () -> q.baseQuery("SELECT 1"));
        q.orderBy(Sort.asc("name")); // the default sort is replaceable again
        assertEquals("SELECT u.id AS \"id\", u.name AS \"name\" FROM users u WHERE u.deleted_at IS NULL"
                + " ORDER BY u.name ASC LIMIT 20 OFFSET 0", squash(q.build().searchQuery()));
    }

    @Test
    void toDefinitionNeedsABaseQuery() {
        assertThrows(IllegalStateException.class, () -> new QueryBuilder("postgres").toDefinition());
        assertThrows(IllegalStateException.class, () -> new QueryBuilder("postgres").baseQuery(" ").toDefinition());
    }

    @Test
    void variantsKeepTheSqlAndMapper() {
        QueryDefinition active = USERS.newQuery().where(Criteria.eq("status", "ACTIVE")).toDefinition();
        QueryBuilder q = active.newQuery();
        assertThrows(IllegalStateException.class, () -> q.mapColumn("x", "y"));
        QueryResult r = q.where(Criteria.gt("id", 5)).orderBy(Sort.asc("id")).build();
        assertEquals("SELECT u.id AS \"id\", u.name AS \"name\" FROM users u WHERE u.deleted_at IS NULL"
                + " AND \"status\" = ? AND u.id > ? ORDER BY u.id ASC LIMIT 20 OFFSET 0", squash(r.searchQuery()));
        assertEquals(List.of("ACTIVE", 5), r.params());
        assertEquals(DEFAULT_SQL, squash(USERS.newQuery().build().searchQuery()));
    }

    @Test
    void cursorPaginationUsesTheDefaultSort() {
        QueryDefinition users = new QueryBuilder("postgres").baseQuery(SQL)
                .columnMapper(Map.of("id", "u.id", "createdAt", "u.created_at"))
                .select("id", "createdAt")
                .orderBy(Sort.desc("createdAt"), Sort.desc("id"))
                .toDefinition();
        String after = CursorCodec.encode(Map.of("createdAt", "2024-06-01", "id", 3));
        QueryResult q = users.newQuery().cursorPaginate(2, Cursor.after(after)).build();
        assertEquals("SELECT u.id AS \"id\", u.created_at AS \"createdAt\" FROM users u"
                + " WHERE (u.created_at < ? OR (u.created_at = ? AND u.id < ?))"
                + " ORDER BY u.created_at DESC, u.id DESC LIMIT 3 OFFSET 0", squash(q.searchQuery()));
        assertEquals(List.of("2024-06-01", "2024-06-01", 3L), q.params()); // JSON integers decode as Long
        assertEquals(List.of(), q.countParams());
    }

    @Test
    void oneDefinitionServesConcurrentRequests() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Void>> results = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int thread = t;
                Callable<Void> requests = () -> {
                    for (int i = 0; i < 2_000; i++) {
                        String status = "S" + thread + "-" + i;
                        long page = i % 7 + 1;
                        QueryResult q = USERS.newQuery().where(Criteria.eq("status", status)).paginate(page, 20).build();
                        assertEquals("SELECT u.id AS \"id\", u.name AS \"name\" FROM users u WHERE u.deleted_at IS NULL"
                                + " AND \"status\" = ? ORDER BY u.created_at DESC LIMIT 20 OFFSET " + (page - 1) * 20,
                                squash(q.searchQuery()));
                        assertEquals(List.of(status), q.params());
                    }
                    return null;
                };
                results.add(pool.submit(requests));
            }
            for (Future<Void> result : results) {
                result.get(); // rethrows an assertion failure from any thread
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(DEFAULT_SQL, squash(USERS.newQuery().build().searchQuery()));
    }
}
