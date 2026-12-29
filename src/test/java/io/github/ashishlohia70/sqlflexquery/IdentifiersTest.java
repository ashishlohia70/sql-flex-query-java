package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.Dialect;
import io.github.ashishlohia70.sqlflexquery.dialect.Dialects;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class IdentifiersTest {

    @ParameterizedTest(name = "{0}: {1} -> {2}")
    @CsvSource(delimiter = '|', quoteCharacter = '\'', textBlock = """
            postgres  | status            | "status"
            postgres  | createdAt         | "createdAt"
            mysql     | status            | `status`
            mssql     | status            | [status]
            oracle    | status            | "STATUS"
            snowflake | createdAt         | "CREATEDAT"
            postgres  | u.created_at      | u.created_at
            oracle    | u.created_at      | u.created_at
            postgres  | u.*               | u.*
            postgres  | *                 | *
            postgres  | "Status"          | "Status"
            oracle    | "Status"          | "Status"
            mysql     | "Status"          | `Status`
            mssql     | `Status`          | [Status]
            postgres  | [Order Total]     | "Order Total"
            postgres  | u."Created At"    | u."Created At"
            mssql     | s.u."x"           | s.u.[x]
            """)
    void quotingRules(String dialect, String key, String expected) {
        assertEquals(expected, Identifiers.quote(key, Dialects.of(dialect)));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(delimiter = '|', quoteCharacter = '\'', textBlock = """
            postgres | id; DROP TABLE users --           | "id; DROP TABLE users --"
            postgres | x" OR "1"="1                     | "x"" OR ""1""=""1"
            postgres | u.id; DROP TABLE users           | "u.id; DROP TABLE users"
            postgres | COALESCE(u.a, u.b)               | "COALESCE(u.a, u.b)"
            mysql    | a` OR 1=1 --                     | `a`` OR 1=1 --`
            mssql    | a] OR 1=1 --                     | [a]] OR 1=1 --]
            postgres | "unterminated                    | \"""unterminated"
            oracle   | first name                       | "first name"
            """)
    void anythingElseBecomesOneSafelyEscapedIdentifier(String dialect, String key, String expected) {
        assertEquals(expected, Identifiers.quote(key, Dialects.of(dialect)));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"postgres", "mysql", "mssql", "oracle"})
    void mappedKeysAreInsertedVerbatim(String dialect) {
        Dialect d = Dialects.of(dialect);
        assertEquals("COALESCE(u.nick, u.name)", Identifiers.key(Map.of("name", "COALESCE(u.nick, u.name)"), "name", d));
    }
}
