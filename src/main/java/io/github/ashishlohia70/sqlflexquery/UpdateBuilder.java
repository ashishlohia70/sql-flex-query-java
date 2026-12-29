package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.Dialect;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Builds {@code UPDATE t SET a = ?, b = ? WHERE ...}. WHERE placeholders continue after the SET ones.
 *
 * <pre>{@code
 * SqlStatement s = DialectHelpers.of("mssql")
 *     .update("users")
 *     .set("status", "ARCHIVED")
 *     .where(Criteria.lt("lastLogin", cutoff))
 *     .build();
 * // UPDATE [users] SET [status] = ? WHERE [lastLogin] < ?
 * }</pre>
 *
 * <p>An UPDATE without conditions is refused unless {@link #allRows()} is called.
 */
public final class UpdateBuilder {

    private final Dialect dialect;
    private final String table;
    private final Map<String, String> columnMapper = new LinkedHashMap<>();
    private final Map<String, Object> values = new LinkedHashMap<>();
    private final List<Criteria> where = new ArrayList<>();
    private final List<String> returning = new ArrayList<>();
    private boolean allRows;
    private boolean mappedKeysOnly;

    UpdateBuilder(Dialect dialect, String table) {
        this.dialect = dialect;
        this.table = table;
    }

    /** Maps keys to column names (inserted verbatim). */
    public UpdateBuilder columnMapper(Map<String, String> mapper) {
        columnMapper.putAll(mapper);
        return this;
    }

    /**
     * Makes {@link #build()} throw if a {@link #set}, {@link #where} or {@link #returning} key isn't
     * in the column mapper. Without it, unmapped keys are quoted and used, so values taken from a
     * request body could set any column (say {@code role}). Turn it on whenever keys come from
     * client input.
     */
    public UpdateBuilder mappedKeysOnly() {
        mappedKeysOnly = true;
        return this;
    }

    /** Sets one column. */
    public UpdateBuilder set(String key, Object value) {
        values.put(key, value);
        return this;
    }

    /** Sets several columns. */
    public UpdateBuilder set(Map<String, ?> values) {
        this.values.putAll(values);
        return this;
    }

    /** AND-ed conditions. */
    public UpdateBuilder where(Criteria... criteria) {
        return where(Arrays.asList(criteria));
    }

    public UpdateBuilder where(List<Criteria> criteria) {
        where.addAll(criteria);
        return this;
    }

    /** Allows building without conditions, which updates every row. */
    public UpdateBuilder allRows() {
        allRows = true;
        return this;
    }

    /** Columns to return (new values). See {@link InsertBuilder#returning}. */
    public UpdateBuilder returning(String... columns) {
        returning.addAll(Arrays.asList(columns));
        return this;
    }

    /**
     * @throws IllegalStateException    if nothing is set, or there are no conditions and {@link #allRows()} wasn't called
     * @throws IllegalArgumentException if {@link #mappedKeysOnly()} finds an unmapped key
     */
    public SqlStatement build() {
        if (values.isEmpty()) {
            throw new IllegalStateException("UPDATE needs at least one set().");
        }
        Statements.checkWhere("UPDATE", where, allRows);
        Statements.checkMapped("UPDATE", mappedKeysOnly, columnMapper, values.keySet(), where, returning);
        List<Object> params = new ArrayList<>();
        StringJoiner set = new StringJoiner(", ");
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            params.add(entry.getValue());
            set.add(Identifiers.key(columnMapper, entry.getKey(), dialect) + " = " + dialect.placeholder(params.size()));
        }
        String output = Returning.output(returning, "INSERTED", columnMapper, dialect);
        String whereClause = Clauses.prepareWhereClause(where, List.of(), params, columnMapper, dialect);
        String sql = "UPDATE " + Identifiers.quote(table, dialect) + " SET " + set + output + whereClause
                + Returning.returning(returning, columnMapper, dialect);
        return new SqlStatement(sql, params);
    }
}
