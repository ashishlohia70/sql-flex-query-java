package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.Dialect;
import io.github.ashishlohia70.sqlflexquery.dialect.Dialects;
import io.github.ashishlohia70.sqlflexquery.dialect.IdentifierCase;
import io.github.ashishlohia70.sqlflexquery.dialect.PlaceholderStyle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.github.ashishlohia70.sqlflexquery.TestSql.nativeBuilder;
import static io.github.ashishlohia70.sqlflexquery.TestSql.squash;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The same builder calls on every dialect: only the dialect name changes. */
class DialectsTest {

    private static QueryResult build(String dialect) {
        return nativeBuilder(dialect)
                .baseQuery(QueryBuilderTest.BASE)
                .columnMapper(Map.of("createdAt", "u.created_at"))
                .select("id", "name", "createdAt")
                .textSearch(Criteria.likeIgnoreCase("name", "%Ann%"))
                .where(Criteria.eq("status", "ACTIVE"), Criteria.in("role", List.of("ADMIN", "EDITOR")))
                .orderBy(Sort.desc("createdAt"))
                .paginate(2, 10)
                .build();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            postgres  | SELECT "id", "name", u.created_at AS "createdAt" FROM users u WHERE (LOWER("name") LIKE $1) AND "status" = $2 AND "role" IN ($3, $4) ORDER BY u.created_at DESC LIMIT 10 OFFSET 10
            cockroach | SELECT "id", "name", u.created_at AS "createdAt" FROM users u WHERE (LOWER("name") LIKE $1) AND "status" = $2 AND "role" IN ($3, $4) ORDER BY u.created_at DESC LIMIT 10 OFFSET 10
            mysql     | SELECT `id`, `name`, u.created_at AS `createdAt` FROM users u WHERE (`name` LIKE ?) AND `status` = ? AND `role` IN (?, ?) ORDER BY u.created_at DESC LIMIT 10 OFFSET 10
            sqlite    | SELECT "id", "name", u.created_at AS "createdAt" FROM users u WHERE (LOWER("name") LIKE ?) AND "status" = ? AND "role" IN (?, ?) ORDER BY u.created_at DESC LIMIT 10 OFFSET 10
            mssql     | SELECT [id], [name], u.created_at AS [createdAt] FROM users u WHERE (LOWER([name]) LIKE @p1) AND [status] = @p2 AND [role] IN (@p3, @p4) ORDER BY u.created_at DESC OFFSET 10 ROWS FETCH NEXT 10 ROWS ONLY
            oracle    | SELECT "ID", "NAME", u.created_at AS "createdAt" FROM users u WHERE (LOWER("NAME") LIKE :1) AND "STATUS" = :2 AND "ROLE" IN (:3, :4) ORDER BY u.created_at DESC OFFSET 10 ROWS FETCH NEXT 10 ROWS ONLY
            snowflake | SELECT "ID", "NAME", u.created_at AS "createdAt" FROM users u WHERE (LOWER("NAME") LIKE ?) AND "STATUS" = ? AND "ROLE" IN (?, ?) ORDER BY u.created_at DESC LIMIT 10 OFFSET 10
            """)
    void sameCodeOnEveryDialectWithNativePlaceholders(String dialect, String expectedSql) {
        QueryResult q = build(dialect);
        assertEquals(expectedSql, squash(q.searchQuery()));
        // MySQL relies on its case-insensitive collation, so the value is not lower-cased there.
        String like = dialect.equals("mysql") ? "%Ann%" : "%ann%";
        assertEquals(List.of(like, "ACTIVE", "ADMIN", "EDITOR"), q.params());
        assertTrue(squash(q.countQuery()).startsWith("SELECT COUNT(1) AS count FROM users u WHERE ("));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"postgres", "cockroach", "mysql", "sqlite", "mssql", "oracle", "snowflake"})
    void jdbcQuestionMarksAreTheDefaultEverywhere(String dialect) {
        QueryResult q = new QueryBuilder(dialect)
                .baseQuery(QueryBuilderTest.BASE)
                .where(Criteria.eq("a", 1), Criteria.in("b", List.of(2, 3)), Criteria.between("c", 4, 5))
                .build();
        String sql = q.searchQuery();
        assertEquals(5, sql.chars().filter(c -> c == '?').count(), sql);
        assertFalse(sql.matches("(?s).*(\\$\\d|@p\\d|:\\d).*"), sql);
        assertEquals(List.of(1, 2, 3, 4, 5), q.params());

        Dialect dialectDefault = Dialects.of(dialect);
        assertEquals(PlaceholderStyle.JDBC, dialectDefault.placeholderStyle());
        assertEquals("?", dialectDefault.placeholder(3));
        assertEquals("?", DialectHelpers.of(dialect).placeholder(3));
        // Statements default to ? too.
        String delete = DialectHelpers.of(dialect).deleteFrom("t").where(Criteria.eq("a", 1), Criteria.gt("b", 2)).build().sql();
        assertTrue(delete.endsWith(" = ? AND " + Identifiers.quote("b", dialectDefault) + " > ?"), delete);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource({"postgres, $2", "cockroach, $2", "mysql, ?", "sqlite, ?", "mssql, @p2", "oracle, :2", "snowflake, ?"})
    void nativePlaceholdersAreOptIn(String dialect, String second) {
        Dialect nativeStyle = Dialects.of(dialect, PlaceholderStyle.NATIVE);
        assertEquals(PlaceholderStyle.NATIVE, nativeStyle.placeholderStyle());
        assertEquals(second, nativeStyle.placeholder(2));
        assertEquals(second, Dialects.of(dialect).nativePlaceholder(2));
        assertEquals(second, DialectHelpers.of(dialect, PlaceholderStyle.NATIVE).placeholder(2));
        assertEquals(second, new QueryBuilder(dialect).placeholders(PlaceholderStyle.NATIVE).dialect().placeholder(2));
        // And back again.
        assertEquals("?", nativeStyle.withPlaceholders(PlaceholderStyle.JDBC).placeholder(2));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            postgres  | SELECT * FROM users u WHERE "a" = :p1 AND "b" IN (:p2, :p3) AND u.c LIKE :p4 ESCAPE '!'
            cockroach | SELECT * FROM users u WHERE "a" = :p1 AND "b" IN (:p2, :p3) AND u.c LIKE :p4 ESCAPE '!'
            mysql     | SELECT * FROM users u WHERE `a` = :p1 AND `b` IN (:p2, :p3) AND u.c LIKE :p4 ESCAPE '!'
            sqlite    | SELECT * FROM users u WHERE "a" = :p1 AND "b" IN (:p2, :p3) AND u.c LIKE :p4 ESCAPE '!'
            mssql     | SELECT * FROM users u WHERE [a] = :p1 AND [b] IN (:p2, :p3) AND u.c LIKE :p4 ESCAPE '!'
            oracle    | SELECT * FROM users u WHERE "A" = :p1 AND "B" IN (:p2, :p3) AND u.c LIKE :p4 ESCAPE '!'
            snowflake | SELECT * FROM users u WHERE "A" = :p1 AND "B" IN (:p2, :p3) AND u.c LIKE :p4 ESCAPE '!'
            """)
    void namedPlaceholdersAreTheSameOnEveryDialect(String dialect, String expectedSql) {
        QueryResult q = new QueryBuilder(dialect)
                .placeholders(PlaceholderStyle.NAMED)
                .baseQuery(QueryBuilderTest.BASE)
                .where(Criteria.eq("a", 1), Criteria.in("b", List.of(2, 3)), Criteria.startsWith("u.c", "x_"))
                .build();
        assertEquals(expectedSql, squash(q.searchQuery()));
        assertEquals(List.of(1, 2, 3, "x!_%"), q.params());
        assertEquals(List.of("p1", "p2", "p3", "p4"), List.copyOf(q.namedParams().keySet()));
        assertEquals(List.of(1, 2, 3, "x!_%"), List.copyOf(q.namedParams().values()));
        assertEquals(q.namedParams(), q.namedCountParams());

        Dialect named = Dialects.of(dialect, PlaceholderStyle.NAMED);
        assertEquals(PlaceholderStyle.NAMED, named.placeholderStyle());
        assertEquals(":p2", named.placeholder(2));
        assertEquals(":p2", DialectHelpers.of(dialect, PlaceholderStyle.NAMED).placeholder(2));
        assertEquals("?", named.withPlaceholders(PlaceholderStyle.JDBC).placeholder(2));
        assertEquals("p7", PlaceholderStyle.parameterName(7));
    }

    // ---- Detection from JDBC metadata ---------------------------------------------------------

    private static Connection connectionTo(String product, AtomicBoolean closed) {
        ClassLoader loader = DialectsTest.class.getClassLoader();
        DatabaseMetaData meta = (DatabaseMetaData) Proxy.newProxyInstance(loader, new Class<?>[]{DatabaseMetaData.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getDatabaseProductName")) {
                        return product;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        return (Connection) Proxy.newProxyInstance(loader, new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getMetaData" -> meta;
                    case "close" -> {
                        closed.set(true);
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static String detect(String product) throws SQLException {
        return Dialects.detect(connectionTo(product, new AtomicBoolean())).name();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"PostgreSQL, postgres", "MySQL, mysql", "SQLite, sqlite", "Microsoft SQL Server, mssql",
            "Oracle, oracle", "Snowflake, snowflake", "CockroachDB, cockroach"})
    void detectsTheDialectFromTheProductName(String product, String dialect) throws SQLException {
        assertEquals(dialect, detect(product));
    }

    @Test
    void detectionFromADataSourceReturnsTheConnection() throws SQLException {
        AtomicBoolean closed = new AtomicBoolean();
        Connection connection = connectionTo("PostgreSQL", closed);
        DataSource dataSource = (DataSource) Proxy.newProxyInstance(DialectsTest.class.getClassLoader(),
                new Class<?>[]{DataSource.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getConnection")) {
                        return connection;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        assertEquals("postgres", Dialects.detect(dataSource).name());
        assertTrue(closed.get());
    }

    @Test
    void unknownProductsNeedAnExplicitOrRegisteredDialect() throws SQLException {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> detect("MariaDB"));
        assertEquals("No dialect for the database product \"MariaDB\". Pass a dialect name instead, e.g."
                + " Dialects.of(\"mysql\") if it's compatible, or register one with Dialects.register(\"mariadb\", ...).",
                e.getMessage());

        // A dialect registered under the product name is detected; one under a built-in name replaces it.
        Dialects.register("mariadb", () -> Dialects.of("mysql").withIdentifierCase(IdentifierCase.AS_IS));
        Dialects.register("oracle", () -> Dialects.of("postgres"));
        try {
            assertEquals("mysql", detect("MariaDB"));
            assertEquals("postgres", detect("Oracle"));
        } finally {
            Dialects.unregister("mariadb");
            Dialects.unregister("oracle");
        }
        assertEquals("oracle", detect("Oracle"));
    }

    @Test
    void paginationWithoutSortOnMergedDialects() {
        // T-SQL only allows OFFSET/FETCH inside ORDER BY.
        QueryResult mssql = new QueryBuilder("mssql").baseQuery(QueryBuilderTest.BASE).paginate(1, 10).build();
        assertEquals("SELECT * FROM users u ORDER BY (SELECT NULL) OFFSET 0 ROWS FETCH NEXT 10 ROWS ONLY",
                squash(mssql.searchQuery()));
        // Oracle doesn't need ORDER BY, and (SELECT NULL) without FROM DUAL is invalid before 23ai.
        QueryResult oracle = new QueryBuilder("oracle").baseQuery(QueryBuilderTest.BASE).paginate(1, 10).build();
        assertEquals("SELECT * FROM users u OFFSET 0 ROWS FETCH NEXT 10 ROWS ONLY", squash(oracle.searchQuery()));
        // No pagination, no ORDER BY injected.
        QueryResult none = new QueryBuilder("mssql").baseQuery(QueryBuilderTest.BASE).build();
        assertEquals("SELECT * FROM users u", squash(none.searchQuery()));
    }

    @Test
    void identifierCaseCanBeOverridden() {
        Dialect exactOracle = Dialects.of("oracle").withIdentifierCase(IdentifierCase.AS_IS);
        QueryResult q = new QueryBuilder(exactOracle).baseQuery(QueryBuilderTest.BASE)
                .where(Criteria.eq("status", "A")).build();
        assertEquals("SELECT * FROM users u WHERE \"status\" = ?", squash(q.searchQuery()));

        // The two overrides combine, in either order.
        Dialect nativeExact = exactOracle.withPlaceholders(PlaceholderStyle.NATIVE);
        assertEquals(":1", nativeExact.placeholder(1));
        assertEquals(IdentifierCase.AS_IS, nativeExact.identifierCase());
        assertEquals("oracle", nativeExact.name());
        assertEquals(nativeExact.toString(), Dialects.of("oracle", PlaceholderStyle.NATIVE)
                .withIdentifierCase(IdentifierCase.AS_IS).toString());
    }

    @Test
    void namesAreCaseInsensitiveAndHaveAliases() {
        assertEquals("postgres", Dialects.of("PostgreSQL").name());
        assertEquals("mssql", Dialects.of("sqlserver").name());
        assertEquals("cockroach", Dialects.of("CockroachDB").name());
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Dialects.of("db2"));
        assertTrue(e.getMessage().startsWith("Unsupported dialect: \"db2\". Built-in: cockroach, mssql"), e.getMessage());
    }

    @Test
    void customDialectsCanBeRegistered() {
        Dialects.register("h2", () -> new Dialect() {
            public String name() {
                return "h2";
            }

            public String nativePlaceholder(int position) {
                return "?" + position;
            }

            public String openQuote() {
                return "\"";
            }

            public String closeQuote() {
                return "\"";
            }
        });
        try {
            QueryResult q = new QueryBuilder("h2").baseQuery(QueryBuilderTest.BASE)
                    .where(Criteria.eq("a", 1)).paginate(2, 5).build();
            assertEquals("SELECT * FROM users u WHERE \"a\" = ? LIMIT 5 OFFSET 5", squash(q.searchQuery()));
            QueryResult nativeQ = nativeBuilder("h2").baseQuery(QueryBuilderTest.BASE).where(Criteria.eq("a", 1)).build();
            assertEquals("SELECT * FROM users u WHERE \"a\" = ?1", squash(nativeQ.searchQuery()));
            // A dialect without jsonExtract can't build JSON paths.
            assertThrows(UnsupportedOperationException.class, () -> DialectHelpers.of("h2").jsonText("c", "a"));
        } finally {
            Dialects.unregister("h2");
        }
        assertThrows(IllegalArgumentException.class, () -> Dialects.of("h2"));
    }
}
