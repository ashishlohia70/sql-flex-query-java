package io.github.ashishlohia70.sqlflexquery.dialect;

import java.util.List;

/**
 * SQL Server 2012+: native {@code @p1} placeholders, {@code [brackets]},
 * {@code OFFSET n ROWS FETCH NEXT m ROWS ONLY} (which requires ORDER BY), {@code OUTPUT INSERTED.*}.
 */
public class MSSQLDialect implements Dialect {

    @Override
    public String name() {
        return "mssql";
    }

    @Override
    public String nativePlaceholder(int position) {
        return "@p" + position;
    }

    @Override
    public String openQuote() {
        return "[";
    }

    @Override
    public String closeQuote() {
        return "]";
    }

    @Override
    public String paginationClause(long page, long size) {
        long offset = Pagination.offset(page, size);
        if (page == 0 || size == 0) {
            return "";
        }
        return "OFFSET " + offset + " ROWS FETCH NEXT " + size + " ROWS ONLY";
    }

    @Override
    public boolean mergesPaginationWithOrderBy() {
        return true;
    }

    /** OFFSET/FETCH is part of ORDER BY in T-SQL, so pagination without a sort gets {@code ORDER BY (SELECT NULL)}. */
    @Override
    public String orderByWithPagination(String orderClause, long page, long size) {
        String pagination = paginationClause(page, size);
        if (pagination.isEmpty()) {
            return orderClause;
        }
        return (orderClause.isEmpty() ? "ORDER BY (SELECT NULL)" : orderClause) + " " + pagination;
    }

    /** {@code JSON_VALUE} (SQL Server 2016+) returns nvarchar(4000). */
    @Override
    public String jsonExtract(String column, List<Object> path, JsonType type) {
        String text = "JSON_VALUE(" + JsonPaths.column(column) + ", '" + JsonPaths.toDollarPath(path) + "')";
        return type == JsonType.DECIMAL ? "CAST(" + text + " AS DECIMAL(38,18))"
                : type == JsonType.NUMBER ? "CAST(" + text + " AS FLOAT)" : text;
    }

    @Override
    public ReturningStyle returningStyle() {
        return ReturningStyle.OUTPUT;
    }

    /** SQL Server's LIKE also has {@code [a-z]} character classes, so {@code [} is a wildcard too. */
    @Override
    public String likeWildcards() {
        return "%_[";
    }
}
