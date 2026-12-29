import io.github.ashishlohia70.sqlflexquery.Criteria;
import io.github.ashishlohia70.sqlflexquery.DialectHelpers;
import io.github.ashishlohia70.sqlflexquery.SqlStatement;
import io.github.ashishlohia70.sqlflexquery.dialect.Dialects;
import io.github.ashishlohia70.sqlflexquery.dialect.ReturningStyle;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * INSERT, UPDATE and DELETE for every dialect.
 *
 * <pre>
 * mvn -q compile
 * java -cp target/classes examples/WriteStatements.java
 * </pre>
 */
public class WriteStatements {

    public static void main(String[] args) {
        Map<String, Object> ann = new LinkedHashMap<>();   // LinkedHashMap keeps column order stable
        ann.put("name", "Ann");
        ann.put("email", "ann@example.com");
        Map<String, Object> bob = new LinkedHashMap<>();
        bob.put("name", "Bob");
        bob.put("email", "bob@example.com");

        for (String dialect : Dialects.builtInNames()) {
            DialectHelpers h = DialectHelpers.of(dialect);
            boolean canReturn = h.dialect().returningStyle() != ReturningStyle.NONE;
            System.out.println("=== " + dialect);

            // Multi-row insert (INSERT ALL ... SELECT 1 FROM DUAL on Oracle)
            print(h.insertInto("users").rows(List.of(ann, bob)).build());

            // Insert returning the generated id, where the database supports it
            if (canReturn) {
                print(h.insertInto("users").row(ann).returning("id").build());
            }

            // Update: params are the SET values, then the WHERE values
            print(h.update("users")
                    .set("status", "ARCHIVED")
                    .set("updated_at", LocalDateTime.of(2025, 1, 1, 0, 0))
                    .where(Criteria.lt("last_login", LocalDateTime.of(2024, 1, 1, 0, 0)), Criteria.neq("role", "ADMIN"))
                    .build());

            // Delete with a column mapper (key -> column name)
            print(h.deleteFrom("sessions")
                    .columnMapper(Map.of("expiresAt", "expires_at"))
                    .where(Criteria.lt("expiresAt", LocalDateTime.of(2025, 1, 1, 0, 0)))
                    .build());
            System.out.println();
        }
    }

    static void print(SqlStatement s) {
        System.out.println(s.sql());
        System.out.println("  params: " + s.params());
    }
}
