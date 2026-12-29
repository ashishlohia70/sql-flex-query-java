package io.github.ashishlohia70.sqlflexquery.dialect;

/** How a dialect returns columns from INSERT, UPDATE and DELETE. */
public enum ReturningStyle {
    /** {@code ... RETURNING col} at the end (PostgreSQL, CockroachDB, SQLite 3.35+). */
    RETURNING,
    /** {@code OUTPUT INSERTED.col} / {@code OUTPUT DELETED.col} before VALUES or WHERE (SQL Server). */
    OUTPUT,
    /** Not supported (MySQL, Oracle, Snowflake). Use JDBC {@code getGeneratedKeys()} instead. */
    NONE
}
