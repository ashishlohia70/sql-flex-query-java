package io.github.ashishlohia70.sqlflexquery.dialect;

import java.util.List;

/**
 * Oracle Database 12c+: native {@code :1} placeholders, {@code "double quotes"} with unquoted keys
 * folded to upper case, {@code OFFSET n ROWS FETCH NEXT m ROWS ONLY}, and {@code INSERT ALL}
 * for multi-row inserts.
 */
public class OracleDialect implements Dialect {

    @Override
    public String name() {
        return "oracle";
    }

    @Override
    public String nativePlaceholder(int position) {
        return ":" + position;
    }

    @Override
    public String openQuote() {
        return "\"";
    }

    @Override
    public String closeQuote() {
        return "\"";
    }

    /** Oracle stores unquoted names in upper case, so {@code status} must be quoted as {@code "STATUS"}. */
    @Override
    public IdentifierCase identifierCase() {
        return IdentifierCase.UPPER;
    }

    @Override
    public String paginationClause(long page, long size) {
        long offset = Pagination.offset(page, size);
        if (page == 0 || size == 0) {
            return "";
        }
        return "OFFSET " + offset + " ROWS FETCH NEXT " + size + " ROWS ONLY";
    }

    /**
     * The row-limiting clause follows ORDER BY. Unlike SQL Server, Oracle does not require an
     * ORDER BY, so none is invented when there is no sort.
     */
    @Override
    public boolean mergesPaginationWithOrderBy() {
        return true;
    }

    /**
     * {@code JSON_VALUE} (12c+) returns VARCHAR2 unless a RETURNING type is given.
     * The path must be a literal: Oracle does not accept a bind variable there.
     */
    @Override
    public String jsonExtract(String column, List<Object> path, JsonType type) {
        String returning = type.isNumeric() ? " RETURNING NUMBER" : "";
        return "JSON_VALUE(" + JsonPaths.column(column) + ", '" + JsonPaths.toDollarPath(path) + "'" + returning + ")";
    }

    /** Multi-row {@code VALUES} lists need 23ai, so multi-row inserts use {@code INSERT ALL}. */
    @Override
    public boolean supportsMultiRowValues() {
        return false;
    }
}
