package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.Dialect;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Builds {@code INSERT INTO t (cols) VALUES (...), (...)} for one or more rows.
 *
 * <pre>{@code
 * SqlStatement s = DialectHelpers.of("postgres")
 *     .insertInto("users")
 *     .row(Map.of("name", "Ann", "email", "ann@example.com"))
 *     .returning("id")
 *     .build();
 * // INSERT INTO "users" ("name", "email") VALUES (?, ?) RETURNING "id"
 * }</pre>
 *
 * <p>Every row must have the same keys; column order follows the first row (use a
 * {@link LinkedHashMap} for a stable order). Oracle before 23ai has no multi-row VALUES, so several
 * rows become {@code INSERT ALL ... SELECT 1 FROM DUAL} there. Databases cap one statement's size:
 * SQL Server accepts at most 1000 rows per VALUES list and 2100 parameters, PostgreSQL and MySQL
 * 65,535 parameters. For many rows, use {@link #buildBatches(int)}.
 */
public final class InsertBuilder {

    /** Most rows {@link #buildBatches} puts in one statement (SQL Server's VALUES limit). */
    public static final int MAX_ROWS_PER_STATEMENT = 1000;

    private final Dialect dialect;
    private final String table;
    private final Map<String, String> columnMapper = new LinkedHashMap<>();
    private final List<Map<String, ?>> rows = new ArrayList<>();
    private final List<String> returning = new ArrayList<>();
    private boolean mappedKeysOnly;

    InsertBuilder(Dialect dialect, String table) {
        this.dialect = dialect;
        this.table = table;
    }

    /** Maps keys to column names (inserted verbatim). */
    public InsertBuilder columnMapper(Map<String, String> mapper) {
        columnMapper.putAll(mapper);
        return this;
    }

    /**
     * Makes {@link #build()} throw if a row or {@link #returning} key isn't in the column mapper.
     * Without it, unmapped keys are quoted and written, so a row taken from a request body could
     * set any column (say {@code role}). Turn it on whenever rows come from client input.
     */
    public InsertBuilder mappedKeysOnly() {
        mappedKeysOnly = true;
        return this;
    }

    /** Adds a row: column key to value. */
    public InsertBuilder row(Map<String, ?> row) {
        rows.add(new LinkedHashMap<>(row));
        return this;
    }

    /** Adds several rows. */
    public InsertBuilder rows(Collection<? extends Map<String, ?>> rows) {
        rows.forEach(this::row);
        return this;
    }

    /**
     * Columns to return: {@code RETURNING} (PostgreSQL, CockroachDB, SQLite) or {@code OUTPUT INSERTED.}
     * (SQL Server; not allowed on tables with enabled triggers).
     *
     * @throws UnsupportedOperationException from {@link #build()} on MySQL, Oracle and Snowflake
     */
    public InsertBuilder returning(String... columns) {
        returning.addAll(Arrays.asList(columns));
        return this;
    }

    /**
     * One statement for every row.
     *
     * @throws IllegalStateException    if there are no rows
     * @throws IllegalArgumentException if a row is empty, rows have different keys, or
     *                                  {@link #mappedKeysOnly()} finds an unmapped key
     */
    public SqlStatement build() {
        return build(checkedKeys(), rows);
    }

    /**
     * The rows split into statements that each bind at most {@code maxParameters} values and hold
     * at most {@value #MAX_ROWS_PER_STATEMENT} rows, in row order. Run them in one transaction if
     * the insert must be all or nothing. Typical limits: 2100 parameters on SQL Server, 65,535 on
     * PostgreSQL and MySQL, 32,766 on SQLite 3.32 and later.
     *
     * <pre>{@code
     * for (SqlStatement s : h.insertInto("events").rows(events).buildBatches(2000)) {
     *     jdbc.update(s.sql(), s.params().toArray());
     * }
     * }</pre>
     *
     * @throws IllegalArgumentException if one row has more values than {@code maxParameters}, or for
     *                                  the reasons {@link #build()} gives
     * @throws IllegalStateException    if there are no rows
     */
    public List<SqlStatement> buildBatches(int maxParameters) {
        List<String> keys = checkedKeys();
        if (maxParameters < keys.size()) {
            throw new IllegalArgumentException("A row binds " + keys.size() + " values, more than maxParameters ("
                    + maxParameters + ").");
        }
        int perStatement = Math.min(MAX_ROWS_PER_STATEMENT, maxParameters / keys.size());
        List<SqlStatement> statements = new ArrayList<>();
        for (int from = 0; from < rows.size(); from += perStatement) {
            statements.add(build(keys, rows.subList(from, Math.min(rows.size(), from + perStatement))));
        }
        return List.copyOf(statements);
    }

    /** The column keys, after checking that there are rows and that they all have these keys. */
    private List<String> checkedKeys() {
        if (rows.isEmpty()) {
            throw new IllegalStateException("INSERT needs at least one row().");
        }
        List<String> keys = new ArrayList<>(rows.get(0).keySet());
        if (keys.isEmpty()) {
            throw new IllegalArgumentException("INSERT row 1 has no columns.");
        }
        for (int r = 1; r < rows.size(); r++) {
            if (!rows.get(r).keySet().equals(rows.get(0).keySet())) {
                throw new IllegalArgumentException("INSERT row " + (r + 1) + " has different columns than row 1: "
                        + rows.get(r).keySet() + " vs " + keys + ".");
            }
        }
        Statements.checkMapped("INSERT", mappedKeysOnly, columnMapper, keys, List.of(), returning);
        return keys;
    }

    private SqlStatement build(List<String> keys, List<Map<String, ?>> rows) {
        StringJoiner columns = new StringJoiner(", ", "(", ")");
        for (String key : keys) {
            columns.add(Identifiers.key(columnMapper, key, dialect));
        }
        String target = Identifiers.quote(table, dialect) + " " + columns;

        List<Object> params = new ArrayList<>();
        List<String> valueLists = new ArrayList<>();
        for (Map<String, ?> row : rows) {
            StringJoiner values = new StringJoiner(", ", "(", ")");
            for (String key : keys) {
                params.add(row.get(key));
                values.add(dialect.placeholder(params.size()));
            }
            valueLists.add(values.toString());
        }

        String output = Returning.output(returning, "INSERTED", columnMapper, dialect);
        String returningClause = Returning.returning(returning, columnMapper, dialect);

        String sql;
        if (rows.size() == 1 || dialect.supportsMultiRowValues()) {
            sql = "INSERT INTO " + target + output + " VALUES " + String.join(", ", valueLists) + returningClause;
        } else {
            StringBuilder all = new StringBuilder("INSERT ALL");
            for (String values : valueLists) {
                all.append(" INTO ").append(target).append(" VALUES ").append(values);
            }
            sql = all.append(" SELECT 1 FROM DUAL").toString();
        }
        return new SqlStatement(sql, params);
    }
}
