package io.github.ashishlohia70.sqlflexquery.dialect;

/**
 * CockroachDB: PostgreSQL wire- and syntax-compatible, so it uses the PostgreSQL rules
 * (native {@code $1}, {@code "double quotes"}, {@code LIMIT/OFFSET}, {@code #>>}, {@code RETURNING}).
 */
public class CockroachDialect extends PostgresDialect {

    @Override
    public String name() {
        return "cockroach";
    }
}
