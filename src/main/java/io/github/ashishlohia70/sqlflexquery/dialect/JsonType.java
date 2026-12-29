package io.github.ashishlohia70.sqlflexquery.dialect;

/**
 * SQL type of a value read from a JSON column.
 *
 * <p>A custom {@link Dialect#jsonExtract} that has no exact numeric type should treat
 * {@link #DECIMAL} like {@link #NUMBER}: test {@link #isNumeric()} rather than {@code == NUMBER}.
 */
public enum JsonType {
    /** Compare and sort as a string. */
    TEXT,
    /**
     * Add the dialect's numeric cast, so GT/LT/BETWEEN and ORDER BY are numeric. That cast is a
     * binary float on MySQL ({@code DOUBLE}), SQL Server ({@code FLOAT}) and Snowflake
     * ({@code FLOAT}): use {@link #DECIMAL} for amounts that must compare exactly.
     */
    NUMBER,
    /**
     * Cast to an exact decimal, for money and other amounts compared with a {@code BigDecimal}:
     * {@code DECIMAL(65,30)} on MySQL, {@code DECIMAL(38,18)} on SQL Server, {@code NUMBER(38,18)}
     * on Snowflake (so at most 20 digits before the point there). PostgreSQL, CockroachDB, Oracle
     * and SQLite read numbers the same way as {@link #NUMBER}, which is already exact there (SQLite
     * has no exact decimal type).
     */
    DECIMAL;

    /** {@code true} for {@link #NUMBER} and {@link #DECIMAL}. */
    public boolean isNumeric() {
        return this != TEXT;
    }
}
