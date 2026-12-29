package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.PlaceholderStyle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.github.ashishlohia70.sqlflexquery.TestSql.nativeHelpers;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StatementsTest {

    private static Map<String, Object> row(Object... keyValues) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            row.put((String) keyValues[i], keyValues[i + 1]);
        }
        return row;
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            postgres  | INSERT INTO "users" ("name", "email") VALUES ($1, $2), ($3, $4)
            mysql     | INSERT INTO `users` (`name`, `email`) VALUES (?, ?), (?, ?)
            sqlite    | INSERT INTO "users" ("name", "email") VALUES (?, ?), (?, ?)
            mssql     | INSERT INTO [users] ([name], [email]) VALUES (@p1, @p2), (@p3, @p4)
            oracle    | INSERT ALL INTO "USERS" ("NAME", "EMAIL") VALUES (:1, :2) INTO "USERS" ("NAME", "EMAIL") VALUES (:3, :4) SELECT 1 FROM DUAL
            cockroach | INSERT INTO "users" ("name", "email") VALUES ($1, $2), ($3, $4)
            snowflake | INSERT INTO "USERS" ("NAME", "EMAIL") VALUES (?, ?), (?, ?)
            """)
    void multiRowInsert(String dialect, String expected) {
        SqlStatement s = nativeHelpers(dialect).insertInto("users")
                .rows(List.of(row("name", "Ann", "email", "ann@x.io"), row("name", "Bob", "email", "bob@x.io")))
                .build();
        assertEquals(expected, s.sql());
        assertEquals(List.of("Ann", "ann@x.io", "Bob", "bob@x.io"), s.params());
    }

    @Test
    void singleRowInsertOnOracleUsesPlainValues() {
        SqlStatement s = nativeHelpers("oracle").insertInto("users").row(row("name", "Ann")).build();
        assertEquals("INSERT INTO \"USERS\" (\"NAME\") VALUES (:1)", s.sql());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            postgres  | INSERT INTO "users" ("name") VALUES ($1) RETURNING "id", "createdAt"
            sqlite    | INSERT INTO "users" ("name") VALUES (?) RETURNING "id", "createdAt"
            cockroach | INSERT INTO "users" ("name") VALUES ($1) RETURNING "id", "createdAt"
            mssql     | INSERT INTO [users] ([name]) OUTPUT INSERTED.[id], INSERTED.[createdAt] VALUES (@p1)
            """)
    void insertReturning(String dialect, String expected) {
        SqlStatement s = nativeHelpers(dialect).insertInto("users").row(row("name", "Ann"))
                .returning("id", "createdAt").build();
        assertEquals(expected, s.sql());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"mysql", "oracle", "snowflake"})
    void returningIsRefusedWhereTheDatabaseHasNone(String dialect) {
        DialectHelpers h = nativeHelpers(dialect);
        assertThrows(UnsupportedOperationException.class,
                () -> h.insertInto("users").row(row("name", "Ann")).returning("id").build());
        assertThrows(UnsupportedOperationException.class,
                () -> h.deleteFrom("users").where(Criteria.eq("id", 1)).returning("id").build());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            postgres | UPDATE "users" SET "status" = $1, "updatedAt" = $2 WHERE "id" IN ($3, $4) AND "tenantId" = $5 RETURNING "id"
            mssql    | UPDATE [users] SET [status] = @p1, [updatedAt] = @p2 OUTPUT INSERTED.[id] WHERE [id] IN (@p3, @p4) AND [tenantId] = @p5
            """)
    void updateContinuesNumberingIntoWhere(String dialect, String expected) {
        SqlStatement s = nativeHelpers(dialect).update("users")
                .set(row("status", "ARCHIVED", "updatedAt", "2025-01-01"))
                .where(Criteria.in("id", 1, 2), Criteria.eq("tenantId", 7))
                .returning("id")
                .build();
        assertEquals(expected, s.sql());
        assertEquals(List.of("ARCHIVED", "2025-01-01", 1, 2, 7), s.params());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            postgres  | DELETE FROM "sessions" WHERE "expiresAt" < $1 RETURNING "id"
            mssql     | DELETE FROM [sessions] OUTPUT DELETED.[id] WHERE [expiresAt] < @p1
            sqlite    | DELETE FROM "sessions" WHERE "expiresAt" < ? RETURNING "id"
            """)
    void deleteWithReturning(String dialect, String expected) {
        SqlStatement s = nativeHelpers(dialect).deleteFrom("sessions")
                .where(Criteria.lt("expiresAt", "2025-01-01")).returning("id").build();
        assertEquals(expected, s.sql());
    }

    @Test
    void oracleDeleteAndColumnMapping() {
        SqlStatement s = nativeHelpers("oracle").deleteFrom("app.sessions")
                .columnMapper(Map.of("expiresAt", "expires_at"))
                .where(Criteria.lt("expiresAt", "2025-01-01"), Criteria.isNull("pinned"))
                .build();
        assertEquals("DELETE FROM app.sessions WHERE expires_at < :1 AND \"PINNED\" IS NULL", s.sql());
    }

    @Test
    void emptyInConditionMatchesNothing() {
        SqlStatement s = nativeHelpers("postgres").update("t").set("status", "ARCHIVED")
                .where(Criteria.in("id", List.of()), Criteria.eq("tenant", 7)).build();
        assertEquals("UPDATE \"t\" SET \"status\" = $1 WHERE 1 = 0 AND \"tenant\" = $2", s.sql());
        assertEquals(List.of("ARCHIVED", 7), s.params());
    }

    @Test
    void safetyRails() {
        DialectHelpers h = nativeHelpers("postgres");
        assertThrows(IllegalStateException.class, () -> h.deleteFrom("users").build());
        assertThrows(IllegalStateException.class, () -> h.update("users").set("a", 1).build());
        assertThrows(IllegalStateException.class, () -> h.update("users").where(Criteria.eq("id", 1)).build());
        assertThrows(IllegalStateException.class, () -> h.insertInto("users").build());
        assertThrows(IllegalArgumentException.class, () -> h.insertInto("users").row(Map.of()).build());
        assertThrows(IllegalArgumentException.class,
                () -> h.insertInto("users").row(row("a", 1)).row(row("b", 2)).build());
        assertThrows(IllegalArgumentException.class,
                () -> h.deleteFrom("users").where(Criteria.gt("n", 1).forHaving()).build());

        assertEquals("DELETE FROM \"users\"", h.deleteFrom("users").allRows().build().sql());
        assertEquals("UPDATE \"users\" SET \"a\" = $1", h.update("users").set("a", 1).allRows().build().sql());
    }

    @Test
    void nullValuesAreBound() {
        SqlStatement s = nativeHelpers("mysql").insertInto("users").row(row("name", "Ann", "phone", null)).build();
        assertEquals("INSERT INTO `users` (`name`, `phone`) VALUES (?, ?)", s.sql());
        assertEquals(Arrays.asList("Ann", null), s.params());
    }

    @Test
    void lowLevelHelpersComposeCustomStatements() {
        DialectHelpers h = nativeHelpers("postgres");
        Map<String, String> mapper = Map.of("firstName", "first_name");

        DialectHelpers.InsertValues insert = h.buildInsertValues(row("firstName", "Ann", "age", 30), mapper);
        assertEquals(List.of("first_name", "\"age\""), insert.columns());
        assertEquals(List.of("$1", "$2"), insert.placeholders());
        assertEquals(List.of("Ann", 30), insert.params());

        DialectHelpers.SetClause set = h.buildSetClause(row("firstName", "Jo"), mapper, 1);
        assertEquals("first_name = $1", set.setClause());
        assertEquals(2, set.nextPosition());

        List<Object> params = new ArrayList<>(set.params());
        DialectHelpers.WhereClause where = h.buildWhereClause(List.of(Criteria.eq("id", 42)), List.of(), mapper, params);
        assertEquals(" WHERE \"id\" = $2", where.clause());
        assertSame(params, where.params());
        assertEquals(List.of("Jo", 42), params);

        assertEquals("$3", h.placeholder(3));
        assertEquals("\"a\"\"b\"", h.quoteIdentifier("a\"b"));
        assertEquals("LIMIT 10 OFFSET 20", h.paginationClause(3, 10));
        assertEquals("OFFSET 20 ROWS FETCH NEXT 10 ROWS ONLY", nativeHelpers("mssql").paginationClause(3, 10));
        assertEquals("", h.paginationClause(0, 10));
        assertThrows(IllegalArgumentException.class, () -> h.paginationClause(-1, 10));
    }

    @Test
    void namedPlaceholdersBindByName() {
        DialectHelpers h = DialectHelpers.of("postgres", PlaceholderStyle.NAMED);
        SqlStatement update = h.update("users").set("status", "ARCHIVED")
                .where(Criteria.lt("last_login", "2024-01-01"), Criteria.neq("role", "ADMIN")).build();
        assertEquals("UPDATE \"users\" SET \"status\" = :p1 WHERE \"last_login\" < :p2 AND \"role\" <> :p3", update.sql());
        assertEquals(Map.of("p1", "ARCHIVED", "p2", "2024-01-01", "p3", "ADMIN"), update.namedParams());

        SqlStatement insert = DialectHelpers.of("oracle", PlaceholderStyle.NAMED).insertInto("users")
                .rows(List.of(row("name", "Ann"), row("name", "Bob"))).build();
        assertEquals("INSERT ALL INTO \"USERS\" (\"NAME\") VALUES (:p1) INTO \"USERS\" (\"NAME\") VALUES (:p2)"
                + " SELECT 1 FROM DUAL", insert.sql());
        assertEquals(List.of("p1", "p2"), List.copyOf(insert.namedParams().keySet()));

        // A bound NULL keeps its name.
        Map<String, Object> withNull = h.update("t").set("a", null).where(Criteria.eq("id", 1)).build().namedParams();
        assertTrue(withNull.containsKey("p1"));
        assertEquals(null, withNull.get("p1"));
    }

    @Test
    void mappedKeysOnlyRefusesColumnsTheCodeDidntList() {
        DialectHelpers h = DialectHelpers.of("postgres");
        Map<String, String> mapper = Map.of("name", "name", "email", "email", "id", "id");
        Map<String, Object> fromClient = row("name", "Ann", "role", "ADMIN");

        // Without it, an unmapped key is quoted and written.
        assertEquals("INSERT INTO \"users\" (name, \"role\") VALUES (?, ?)",
                h.insertInto("users").columnMapper(mapper).row(fromClient).build().sql());

        IllegalArgumentException insert = assertThrows(IllegalArgumentException.class,
                () -> h.insertInto("users").columnMapper(mapper).mappedKeysOnly().row(fromClient).build());
        assertEquals("INSERT uses keys that aren't in the column mapper: [role] (mappedKeysOnly() is on).",
                insert.getMessage());
        IllegalArgumentException update = assertThrows(IllegalArgumentException.class,
                () -> h.update("users").columnMapper(mapper).mappedKeysOnly().set(fromClient)
                        .where(Criteria.eq("tenant", 1)).build());
        assertEquals("UPDATE uses keys that aren't in the column mapper: [role, tenant] (mappedKeysOnly() is on).",
                update.getMessage());
        assertThrows(IllegalArgumentException.class, () -> h.deleteFrom("users").columnMapper(mapper).mappedKeysOnly()
                .where(Criteria.eq("id", 1)).returning("password").build());

        assertEquals("UPDATE \"users\" SET email = ? WHERE id = ? RETURNING id", h.update("users").columnMapper(mapper)
                .mappedKeysOnly().set("email", "a@b.c").where(Criteria.eq("id", 1)).returning("id").build().sql());
    }

    @Test
    void batchesStayUnderTheParameterAndRowLimits() {
        DialectHelpers h = DialectHelpers.of("mssql");
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            rows.add(row("a", i, "b", i * 10, "c", "x" + i));
        }
        // 3 values a row, at most 9 per statement: 3 + 3 + 1 rows.
        List<SqlStatement> batches = h.insertInto("t").rows(rows).buildBatches(9);
        assertEquals(3, batches.size());
        assertEquals("INSERT INTO [t] ([a], [b], [c]) VALUES (?, ?, ?), (?, ?, ?), (?, ?, ?)", batches.get(0).sql());
        assertEquals(List.of(0, 0, "x0", 1, 10, "x1", 2, 20, "x2"), batches.get(0).params());
        assertEquals("INSERT INTO [t] ([a], [b], [c]) VALUES (?, ?, ?)", batches.get(2).sql());
        assertEquals(List.of(6, 60, "x6"), batches.get(2).params());

        // Never more than 1000 rows, whatever the parameter limit.
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 2500; i++) {
            many.add(row("a", i));
        }
        List<SqlStatement> big = h.insertInto("t").rows(many).buildBatches(65_535);
        assertEquals(List.of(1000, 1000, 500), big.stream().map(s -> s.params().size()).toList());

        // Oracle batches use INSERT ALL; a batch of one is a plain INSERT.
        List<SqlStatement> oracle = DialectHelpers.of("oracle").insertInto("t").rows(rows.subList(0, 3)).buildBatches(6);
        assertEquals("INSERT ALL INTO \"T\" (\"A\", \"B\", \"C\") VALUES (?, ?, ?) INTO \"T\" (\"A\", \"B\", \"C\")"
                + " VALUES (?, ?, ?) SELECT 1 FROM DUAL", oracle.get(0).sql());
        assertEquals("INSERT INTO \"T\" (\"A\", \"B\", \"C\") VALUES (?, ?, ?)", oracle.get(1).sql());

        IllegalArgumentException tooSmall = assertThrows(IllegalArgumentException.class,
                () -> h.insertInto("t").rows(rows).buildBatches(2));
        assertEquals("A row binds 3 values, more than maxParameters (2).", tooSmall.getMessage());
        assertThrows(IllegalStateException.class, () -> h.insertInto("t").buildBatches(100));
    }
}
