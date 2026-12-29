package io.github.ashishlohia70.sqlflexquery.dialect;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Looks dialects up by name, so the same code can target another database by changing one string.
 *
 * <pre>{@code
 * Dialect pg = Dialects.of("postgres");
 * Dialect forR2dbc = Dialects.of("mssql", PlaceholderStyle.NATIVE);   // @p1 instead of ?
 * Dialect fromConfig = Dialects.detect(dataSource);                    // from JDBC metadata
 * }</pre>
 *
 * <p>Built-in names: {@code postgres}, {@code mysql}, {@code sqlite}, {@code mssql},
 * {@code oracle}, {@code cockroach}, {@code snowflake}. Aliases: {@code postgresql},
 * {@code sqlserver}, {@code cockroachdb}. Names are case-insensitive.
 */
public final class Dialects {

    private static final Map<String, Supplier<Dialect>> BUILT_IN = Map.of(
            "postgres", PostgresDialect::new,
            "mysql", MySQLDialect::new,
            "sqlite", SQLiteDialect::new,
            "mssql", MSSQLDialect::new,
            "oracle", OracleDialect::new,
            "cockroach", CockroachDialect::new,
            "snowflake", SnowflakeDialect::new);

    private static final Map<String, String> ALIASES = Map.of(
            "postgresql", "postgres",
            "sqlserver", "mssql",
            "cockroachdb", "cockroach");

    // DatabaseMetaData.getDatabaseProductName() in lower case -> dialect name.
    private static final Map<String, String> PRODUCTS = Map.of(
            "postgresql", "postgres",
            "cockroachdb", "cockroach",
            "mysql", "mysql",
            "sqlite", "sqlite",
            "microsoft sql server", "mssql",
            "oracle", "oracle",
            "snowflake", "snowflake");

    private static final Map<String, Supplier<Dialect>> CUSTOM = new ConcurrentHashMap<>();

    private Dialects() {
    }

    /**
     * Returns the dialect with this name. Custom dialects are checked first, so
     * {@link #register} can replace a built-in one.
     *
     * @throws IllegalArgumentException if no dialect has this name
     */
    public static Dialect of(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Dialect name must not be empty.");
        }
        String key = name.trim().toLowerCase(Locale.ROOT);
        Supplier<Dialect> factory = CUSTOM.get(key);
        if (factory == null) {
            factory = BUILT_IN.get(ALIASES.getOrDefault(key, key));
        }
        if (factory == null) {
            throw new IllegalArgumentException("Unsupported dialect: \"" + name + "\". Built-in: "
                    + String.join(", ", new TreeSet<>(BUILT_IN.keySet()))
                    + (CUSTOM.isEmpty() ? "" : " | Custom: " + String.join(", ", new TreeSet<>(CUSTOM.keySet())))
                    + ". Use Dialects.register() to add a custom dialect.");
        }
        return factory.get();
    }

    /** Returns the named dialect with the given placeholder style. */
    public static Dialect of(String name, PlaceholderStyle placeholderStyle) {
        return of(name).withPlaceholders(placeholderStyle);
    }

    /**
     * Returns the dialect for the database behind a connection pool, from its JDBC metadata, so
     * the same code runs wherever the configuration points:
     * <pre>
     * &#64;Bean
     * Dialect sqlDialect(DataSource dataSource) throws SQLException {
     *     return Dialects.detect(dataSource);
     * }
     * </pre>
     * Borrows one connection and returns it. See {@link #detect(Connection)} for the mapping.
     *
     * @throws SQLException             if no connection can be obtained
     * @throws IllegalArgumentException if no dialect matches the database
     */
    public static Dialect detect(DataSource dataSource) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            return detect(connection);
        }
    }

    /**
     * Returns the dialect for a connection's database, from
     * {@link DatabaseMetaData#getDatabaseProductName()}: PostgreSQL, MySQL, SQLite, Microsoft SQL
     * Server, Oracle and Snowflake map to their dialects. CockroachDB reports itself as PostgreSQL
     * and gets the (equivalent) {@code postgres} dialect. A dialect {@linkplain #register registered}
     * under the product name in lower case, such as {@code "h2"} or {@code "mariadb"}, is used for
     * that database; one registered under a built-in name replaces it here too.
     *
     * @throws SQLException             if the metadata can't be read
     * @throws IllegalArgumentException if no dialect matches the database
     */
    public static Dialect detect(Connection connection) throws SQLException {
        String product = connection.getMetaData().getDatabaseProductName();
        String key = product == null ? "" : product.trim().toLowerCase(Locale.ROOT);
        Supplier<Dialect> custom = CUSTOM.get(key);
        if (custom != null) {
            return custom.get();
        }
        String name = PRODUCTS.get(key);
        if (name == null) {
            throw new IllegalArgumentException("No dialect for the database product \"" + product + "\". Pass a"
                    + " dialect name instead, e.g. Dialects.of(\"mysql\") if it's compatible, or register one with"
                    + " Dialects.register(\"" + key + "\", ...).");
        }
        return of(name);
    }

    /**
     * Registers a custom dialect, or replaces a built-in one. Registrations are global to the JVM.
     *
     * <pre>{@code
     * Dialects.register("h2", () -> new Dialect() {
     *     public String name() { return "h2"; }
     *     public String nativePlaceholder(int position) { return "?"; }
     *     public String openQuote() { return "\""; }
     *     public String closeQuote() { return "\""; }
     * });
     * }</pre>
     */
    public static void register(String name, Supplier<Dialect> factory) {
        if (name == null || name.isBlank() || factory == null) {
            throw new IllegalArgumentException("Dialect name and factory are required.");
        }
        CUSTOM.put(name.trim().toLowerCase(Locale.ROOT), factory);
    }

    /** Removes a custom dialect. A built-in dialect it replaced becomes visible again. */
    public static void unregister(String name) {
        if (name != null) {
            CUSTOM.remove(name.trim().toLowerCase(Locale.ROOT));
        }
    }

    /** The built-in dialect names. */
    public static Set<String> builtInNames() {
        return new TreeSet<>(BUILT_IN.keySet());
    }
}
