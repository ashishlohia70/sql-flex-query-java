package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.Dialect;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds {@code DELETE FROM t WHERE ...}.
 *
 * <pre>{@code
 * SqlStatement s = DialectHelpers.of("oracle")
 *     .deleteFrom("sessions")
 *     .where(Criteria.lt("expiresAt", now))
 *     .build();
 * // DELETE FROM "SESSIONS" WHERE "EXPIRESAT" < ?
 * }</pre>
 *
 * <p>A DELETE without conditions is refused unless {@link #allRows()} is called.
 */
public final class DeleteBuilder {

    private final Dialect dialect;
    private final String table;
    private final Map<String, String> columnMapper = new LinkedHashMap<>();
    private final List<Criteria> where = new ArrayList<>();
    private final List<String> returning = new ArrayList<>();
    private boolean allRows;
    private boolean mappedKeysOnly;

    DeleteBuilder(Dialect dialect, String table) {
        this.dialect = dialect;
        this.table = table;
    }

    /** Maps keys to column names (inserted verbatim). */
    public DeleteBuilder columnMapper(Map<String, String> mapper) {
        columnMapper.putAll(mapper);
        return this;
    }

    /**
     * Makes {@link #build()} throw if a {@link #where} or {@link #returning} key isn't in the column
     * mapper, so conditions built from client input can't name a column the code didn't list.
     */
    public DeleteBuilder mappedKeysOnly() {
        mappedKeysOnly = true;
        return this;
    }

    /** AND-ed conditions. */
    public DeleteBuilder where(Criteria... criteria) {
        return where(Arrays.asList(criteria));
    }

    public DeleteBuilder where(List<Criteria> criteria) {
        where.addAll(criteria);
        return this;
    }

    /** Allows building without conditions, which deletes every row. */
    public DeleteBuilder allRows() {
        allRows = true;
        return this;
    }

    /** Columns to return from the deleted rows. See {@link InsertBuilder#returning}. */
    public DeleteBuilder returning(String... columns) {
        returning.addAll(Arrays.asList(columns));
        return this;
    }

    /**
     * @throws IllegalStateException    if there are no conditions and {@link #allRows()} wasn't called
     * @throws IllegalArgumentException if {@link #mappedKeysOnly()} finds an unmapped key
     */
    public SqlStatement build() {
        Statements.checkWhere("DELETE", where, allRows);
        Statements.checkMapped("DELETE", mappedKeysOnly, columnMapper, List.of(), where, returning);
        List<Object> params = new ArrayList<>();
        String output = Returning.output(returning, "DELETED", columnMapper, dialect);
        String whereClause = Clauses.prepareWhereClause(where, List.of(), params, columnMapper, dialect);
        String sql = "DELETE FROM " + Identifiers.quote(table, dialect) + output + whereClause
                + Returning.returning(returning, columnMapper, dialect);
        return new SqlStatement(sql, params);
    }
}
