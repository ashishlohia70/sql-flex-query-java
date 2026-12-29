package io.github.ashishlohia70.sqlflexquery;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Objects;

/**
 * One condition: a key, an operation and (for most operations) a value.
 *
 * <p>The key is looked up in the column mapper. If it isn't there it is treated as a column
 * name and quoted for the dialect. Values are always bound as parameters.
 *
 * <pre>{@code
 * Criteria.eq("status", "ACTIVE")
 * Criteria.in("role", List.of("ADMIN", "EDITOR"))
 * Criteria.between("age", 18, 65)          // age >= 18 AND age < 65
 * Criteria.likeIgnoreCase("name", "%ann%")
 * Criteria.contains("name", userInput).ignoringCase()   // % and _ in the input are literal
 * Criteria.gt("total", 100).forHaving()    // goes to HAVING instead of WHERE
 * }</pre>
 *
 * @param key        column key
 * @param operation  comparison
 * @param value      the value; a collection or array for IN, a two-element one for BETWEEN, unused for NULL/NOT_NULL
 * @param ignoreCase for LIKE, NOT_LIKE and the text matches: compare case-insensitively
 * @param having     put this condition in HAVING instead of WHERE
 */
public record Criteria(String key, Operation operation, Object value, boolean ignoreCase, boolean having) {

    public Criteria {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(operation, "operation");
    }

    /** A condition with any operation, e.g. one parsed from a request with {@link Operation#from}. */
    public static Criteria of(String key, Operation operation, Object value) {
        return new Criteria(key, operation, value, false, false);
    }

    /**
     * {@code col = ?}. A null value makes {@code build()} throw, since {@code col = NULL} matches no
     * rows: use {@link #isNull} to match nulls.
     */
    public static Criteria eq(String key, Object value) {
        return of(key, Operation.EQ, value);
    }

    public static Criteria neq(String key, Object value) {
        return of(key, Operation.NEQ, value);
    }

    public static Criteria gt(String key, Object value) {
        return of(key, Operation.GT, value);
    }

    public static Criteria gte(String key, Object value) {
        return of(key, Operation.GTE, value);
    }

    public static Criteria lt(String key, Object value) {
        return of(key, Operation.LT, value);
    }

    public static Criteria lte(String key, Object value) {
        return of(key, Operation.LTE, value);
    }

    public static Criteria like(String key, String pattern) {
        return of(key, Operation.LIKE, pattern);
    }

    /** Case-insensitive LIKE: {@code LOWER(col) LIKE ?} with a lower-cased value (MySQL relies on collation). */
    public static Criteria likeIgnoreCase(String key, String pattern) {
        return new Criteria(key, Operation.LIKE, pattern, true, false);
    }

    public static Criteria notLike(String key, String pattern) {
        return of(key, Operation.NOT_LIKE, pattern);
    }

    public static Criteria notLikeIgnoreCase(String key, String pattern) {
        return new Criteria(key, Operation.NOT_LIKE, pattern, true, false);
    }

    /**
     * {@code col LIKE '%text%'} with {@code text} taken literally: its {@code %} and {@code _} are
     * escaped, so it is safe for user input. Chain {@link #ignoringCase()} for a case-insensitive match.
     */
    public static Criteria contains(String key, String text) {
        return of(key, Operation.CONTAINS, text);
    }

    /** {@code col LIKE 'text%'} with {@code text} taken literally (see {@link #contains}). */
    public static Criteria startsWith(String key, String text) {
        return of(key, Operation.STARTS_WITH, text);
    }

    /** {@code col LIKE '%text'} with {@code text} taken literally (see {@link #contains}). */
    public static Criteria endsWith(String key, String text) {
        return of(key, Operation.ENDS_WITH, text);
    }

    /** {@code col IN (...)}. An empty collection matches no rows ({@code 1 = 0}). */
    public static Criteria in(String key, Collection<?> values) {
        return of(key, Operation.IN, Collections.unmodifiableList(new ArrayList<>(Objects.requireNonNull(values, "values"))));
    }

    /** {@code col IN (...)}. No values matches no rows ({@code 1 = 0}). A single primitive array is expanded. */
    public static Criteria in(String key, Object... values) {
        if (values.length == 1 && values[0] != null && values[0].getClass().isArray()) {
            return of(key, Operation.IN, Clauses.toList(values[0]));
        }
        return of(key, Operation.IN, Collections.unmodifiableList(Arrays.asList(values.clone())));
    }

    /**
     * Half-open range: {@code (col >= from AND col < to)}, so {@code to} is excluded. That suits
     * dates and times (a day is {@code [2024-06-01, 2024-06-02)}); for whole numbers from 1 to 10
     * inclusive, pass 1 and 11.
     */
    public static Criteria between(String key, Object from, Object to) {
        return of(key, Operation.BETWEEN, Collections.unmodifiableList(Arrays.asList(from, to)));
    }

    public static Criteria isNull(String key) {
        return of(key, Operation.NULL, null);
    }

    public static Criteria isNotNull(String key) {
        return of(key, Operation.NOT_NULL, null);
    }

    /** A copy that compares case-insensitively (LIKE, NOT_LIKE, CONTAINS, STARTS_WITH and ENDS_WITH only). */
    public Criteria ignoringCase() {
        return new Criteria(key, operation, value, true, having);
    }

    /** A copy that goes to the HAVING clause. */
    public Criteria forHaving() {
        return new Criteria(key, operation, value, ignoreCase, true);
    }
}
