package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.PlaceholderStyle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * A complete statement and its bind values, from {@link InsertBuilder}, {@link UpdateBuilder} or
 * {@link DeleteBuilder}.
 *
 * @param sql    the SQL text
 * @param params bind values in placeholder order
 */
public record SqlStatement(String sql, List<Object> params) {

    public SqlStatement {
        params = Collections.unmodifiableList(new ArrayList<>(params));
    }

    /**
     * {@link #params()} by name, for SQL built with {@link PlaceholderStyle#NAMED}: {@code p1}
     * holds the first value, {@code p2} the second, and so on.
     */
    public Map<String, Object> namedParams() {
        return QueryResult.named(params);
    }
}
