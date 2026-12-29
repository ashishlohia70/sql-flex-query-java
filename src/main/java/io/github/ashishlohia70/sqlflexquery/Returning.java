package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.Dialect;
import io.github.ashishlohia70.sqlflexquery.dialect.ReturningStyle;

import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/** Writes RETURNING / OUTPUT clauses. Package-private: shared by the statement builders. */
final class Returning {

    private Returning() {
    }

    /** {@code " OUTPUT INSERTED.[a], INSERTED.[b]"} on SQL Server; {@code ""} elsewhere or when there are no columns. */
    static String output(List<String> columns, String pseudoTable, Map<String, String> mapper, Dialect dialect) {
        if (columns.isEmpty() || check(dialect) != ReturningStyle.OUTPUT) {
            return "";
        }
        StringJoiner out = new StringJoiner(", ", " OUTPUT ", "");
        for (String column : columns) {
            out.add(pseudoTable + "." + Identifiers.key(mapper, column, dialect));
        }
        return out.toString();
    }

    /** {@code " RETURNING "a", "b""} on RETURNING dialects; {@code ""} elsewhere or when there are no columns. */
    static String returning(List<String> columns, Map<String, String> mapper, Dialect dialect) {
        if (columns.isEmpty() || check(dialect) != ReturningStyle.RETURNING) {
            return "";
        }
        StringJoiner out = new StringJoiner(", ", " RETURNING ", "");
        for (String column : columns) {
            out.add(Identifiers.key(mapper, column, dialect));
        }
        return out.toString();
    }

    private static ReturningStyle check(Dialect dialect) {
        ReturningStyle style = dialect.returningStyle();
        if (style == ReturningStyle.NONE) {
            throw new UnsupportedOperationException("Dialect \"" + dialect.name() + "\" has no RETURNING clause. "
                    + "Use JDBC getGeneratedKeys() or a follow-up SELECT instead.");
        }
        return style;
    }
}
