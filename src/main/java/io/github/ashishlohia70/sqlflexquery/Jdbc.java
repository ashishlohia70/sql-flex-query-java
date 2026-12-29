package io.github.ashishlohia70.sqlflexquery;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Small JDBC conveniences. JDBC drivers all use {@code ?} placeholders, which is what the
 * builders write by default (not with
 * {@link io.github.ashishlohia70.sqlflexquery.dialect.PlaceholderStyle#NATIVE}).
 *
 * <pre>{@code
 * QueryResult q = new QueryBuilder("postgres")...build();
 * try (PreparedStatement ps = Jdbc.prepare(connection, q.searchQuery(), q.params());
 *      ResultSet rs = ps.executeQuery()) {
 *     List<Map<String, Object>> rows = Jdbc.readRows(rs);
 * }
 * }</pre>
 */
public final class Jdbc {

    private Jdbc() {
    }

    /** Prepares {@code sql} and binds {@code params}. The caller closes the statement. */
    public static PreparedStatement prepare(Connection connection, String sql, List<?> params) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        try {
            bind(statement, params);
            return statement;
        } catch (SQLException | RuntimeException e) {
            statement.close();
            throw e;
        }
    }

    /** Prepares a built statement and binds its params. The caller closes the statement. */
    public static PreparedStatement prepare(Connection connection, SqlStatement statement) throws SQLException {
        return prepare(connection, statement.sql(), statement.params());
    }

    /**
     * Binds values by position with {@code setObject}. {@link Instant} and plain {@link Date}, which
     * JDBC 4.2 doesn't map, are bound as {@link Timestamp}.
     */
    public static void bind(PreparedStatement statement, List<?> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            statement.setObject(i + 1, toJdbcValue(params.get(i)));
        }
    }

    /**
     * Reads every row as a map of column label to value, in column order. TIMESTAMP and DATE
     * columns are read as {@link Timestamp} and {@link java.sql.Date}, so every driver returns
     * standard types (Oracle's {@code getObject} returns {@code oracle.sql.TIMESTAMP}), which
     * {@link CursorPage#build} can encode into cursors.
     */
    public static List<Map<String, Object>> readRows(ResultSet resultSet) throws SQLException {
        ResultSetMetaData meta = resultSet.getMetaData();
        int columns = meta.getColumnCount();
        int[] types = new int[columns + 1];
        for (int c = 1; c <= columns; c++) {
            types[c] = meta.getColumnType(c);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        while (resultSet.next()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int c = 1; c <= columns; c++) {
                Object value = switch (types[c]) {
                    case Types.TIMESTAMP -> resultSet.getTimestamp(c);
                    case Types.DATE -> resultSet.getDate(c);
                    default -> resultSet.getObject(c);
                };
                row.put(meta.getColumnLabel(c), value);
            }
            rows.add(row);
        }
        return rows;
    }

    private static Object toJdbcValue(Object value) {
        if (value instanceof Instant instant) {
            return Timestamp.from(instant);
        }
        if (value != null && value.getClass() == Date.class) {
            return new Timestamp(((Date) value).getTime());
        }
        return value;
    }
}
