package io.github.ashishlohia70.sqlflexquery.dialect;

/** Which bind-parameter markers a dialect writes. */
public enum PlaceholderStyle {
    /**
     * {@code ?} for every database. The default: it's what JDBC drivers (and Spring's
     * JdbcTemplate) expect, whatever the database.
     */
    JDBC,
    /**
     * The database's own markers: {@code $1} (PostgreSQL, CockroachDB), {@code ?} (MySQL, SQLite,
     * Snowflake), {@code @p1} (SQL Server), {@code :1} (Oracle). Use these with native clients
     * such as R2DBC or Vert.x.
     */
    NATIVE,
    /**
     * Named parameters {@code :p1}, {@code :p2}, ... for every database, for frameworks that parse
     * named parameters and rewrite them for JDBC: JPA / Hibernate native queries, Spring's
     * {@code NamedParameterJdbcTemplate} and {@code JdbcClient}. Bind them by name with
     * {@code QueryResult.namedParams()} or {@code SqlStatement.namedParams()}. The template can
     * then have named parameters of its own, such as {@code :since}, which those frameworks
     * don't allow next to {@code ?}. Plain JDBC can't run this SQL.
     */
    NAMED;

    /** The parameter name {@link #NAMED} uses for a 1-based position: {@code p1}, {@code p2}, ... */
    public static String parameterName(int position) {
        return "p" + position;
    }
}
