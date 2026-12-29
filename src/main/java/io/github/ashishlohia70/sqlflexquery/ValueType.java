package io.github.ashishlohia70.sqlflexquery;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The Java type a request value is converted to before it is bound, declared per key with
 * {@link QueryBuilder#valueTypes}. Request values arrive as JSON strings, numbers and booleans;
 * converting them lets the driver bind a real timestamp, number or UUID, and turns a malformed
 * value into a {@link QueryRequestException} instead of a database error.
 *
 * <p>Dates and timestamps become {@code java.sql.Date} / {@code java.sql.Timestamp}, the types
 * every JDBC driver binds and that {@link Jdbc#readRows} returns.
 */
public enum ValueType {
    /** Any scalar, as text. */
    STRING("text") {
        @Override
        Object convert(Object value) {
            if (value instanceof String || value instanceof Number || value instanceof Boolean) {
                return value.toString();
            }
            throw mismatch();
        }
    },
    /** {@code Integer}: a whole number in range, or a string such as {@code "42"}. */
    INTEGER("a whole number") {
        @Override
        Object convert(Object value) {
            try {
                return value instanceof String s ? Integer.valueOf(s.trim()) : wholeNumber(value).intValueExact();
            } catch (ArithmeticException | NumberFormatException e) {
                throw mismatch();
            }
        }
    },
    /** {@code Long}: a whole number in range, or a string such as {@code "42"}. */
    LONG("a whole number") {
        @Override
        Object convert(Object value) {
            try {
                return value instanceof String s ? Long.valueOf(s.trim()) : wholeNumber(value).longValueExact();
            } catch (ArithmeticException | NumberFormatException e) {
                throw mismatch();
            }
        }
    },
    /**
     * {@code BigDecimal}, exact: a number or a string such as {@code "19.99"}, with at most
     * 100 digits before and after the decimal point (so {@code 1e999999999}
     * can't reach the driver).
     */
    DECIMAL("a number") {
        @Override
        Object convert(Object value) {
            BigDecimal d;
            try {
                d = decimal(value);
            } catch (NumberFormatException e) {
                throw mismatch();
            }
            return checkedDecimal(d);
        }
    },
    /** {@code Double}: a finite number or a string such as {@code "1.5"}. */
    DOUBLE("a number") {
        @Override
        Object convert(Object value) {
            try {
                double d = value instanceof String s ? Double.parseDouble(s.trim()) : number(value).doubleValue();
                if (Double.isFinite(d)) {
                    return d;
                }
            } catch (NumberFormatException e) {
                // reported below
            }
            throw mismatch();
        }
    },
    /** {@code Boolean}: {@code true}/{@code false}, or those words as a string. */
    BOOLEAN("true or false") {
        @Override
        Object convert(Object value) {
            if (value instanceof Boolean) {
                return value;
            }
            if (value instanceof String s) {
                String word = s.trim().toLowerCase(Locale.ROOT);
                if (word.equals("true") || word.equals("false")) {
                    return Boolean.valueOf(word);
                }
            }
            throw mismatch();
        }
    },
    /** {@code java.sql.Date} from an ISO date: {@code "2024-06-01"}. */
    DATE("a date like 2024-06-01") {
        @Override
        Object convert(Object value) {
            if (value instanceof java.sql.Date) {
                return value;
            }
            if (value instanceof LocalDate d) {
                return java.sql.Date.valueOf(d);
            }
            if (value instanceof java.util.Date d) { // a Timestamp, say, from a cursor over an Oracle DATE
                return new java.sql.Date(d.getTime());
            }
            if (value instanceof String s) {
                try {
                    return java.sql.Date.valueOf(LocalDate.parse(s.trim()));
                } catch (DateTimeParseException e) {
                    // reported below
                }
            }
            throw mismatch();
        }
    },
    /**
     * {@code java.sql.Timestamp} from an ISO date-time: {@code "2024-06-01T10:30"} (local), with an
     * offset such as {@code "2024-06-01T10:30:00Z"} (that instant), or a date alone (its midnight).
     */
    TIMESTAMP("a date-time like 2024-06-01T10:30:00") {
        @Override
        Object convert(Object value) {
            if (value instanceof Timestamp) {
                return value;
            }
            if (value instanceof LocalDateTime t) {
                return Timestamp.valueOf(t);
            }
            if (value instanceof Instant t) {
                return Timestamp.from(t);
            }
            if (value instanceof OffsetDateTime t) {
                return Timestamp.from(t.toInstant());
            }
            if (value instanceof ZonedDateTime t) {
                return Timestamp.from(t.toInstant());
            }
            if (value instanceof LocalDate d) {
                return Timestamp.valueOf(d.atStartOfDay());
            }
            if (value instanceof java.util.Date d) { // e.g. from a cursor over a java.util.Date entity field
                return new Timestamp(d.getTime());
            }
            if (value instanceof String s) {
                String text = s.trim().replaceFirst("^(\\d{4}-\\d{2}-\\d{2}) ", "$1T");
                try {
                    return Timestamp.valueOf(LocalDateTime.parse(text));
                } catch (DateTimeParseException notLocal) {
                    try {
                        return Timestamp.from(OffsetDateTime.parse(text).toInstant());
                    } catch (DateTimeParseException notOffset) {
                        try {
                            return Timestamp.valueOf(LocalDate.parse(text).atStartOfDay());
                        } catch (DateTimeParseException notDate) {
                            // reported below
                        }
                    }
                }
            }
            throw mismatch();
        }
    },
    /** {@code java.util.UUID} from its 36-character text form. */
    UUID("a UUID") {
        @Override
        Object convert(Object value) {
            if (value instanceof java.util.UUID) {
                return value;
            }
            if (value instanceof String s) {
                return parseUuid(s.trim());
            }
            throw mismatch();
        }
    };

    /** Most digits a {@link #DECIMAL} may have before the decimal point, and after it. */
    static final int MAX_DECIMAL_DIGITS = 100;

    private static final Pattern UUID_FORMAT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final String expected;

    ValueType(String expected) {
        this.expected = expected;
    }

    /**
     * Converts one non-null scalar value.
     *
     * @throws IllegalArgumentException naming what was expected, if the value doesn't fit
     */
    abstract Object convert(Object value);

    /** What a value of this type looks like, for error messages. */
    String expected() {
        return expected;
    }

    IllegalArgumentException mismatch() {
        return new IllegalArgumentException("expected " + expected);
    }

    /**
     * {@code d}, if it has at most {@link #MAX_DECIMAL_DIGITS} digits before and after the decimal
     * point. A huge exponent such as {@code 1e999999999} takes a few bytes to send but makes drivers
     * fail, or expand it into a billion-character string.
     *
     * @throws IllegalArgumentException if it is larger or more precise than that
     */
    static BigDecimal checkedDecimal(BigDecimal d) {
        long integerDigits = (long) d.precision() - d.scale();
        if (integerDigits > MAX_DECIMAL_DIGITS || d.scale() > MAX_DECIMAL_DIGITS) {
            throw new IllegalArgumentException("expected a number with at most " + MAX_DECIMAL_DIGITS
                    + " digits before and after the decimal point");
        }
        return d;
    }

    /**
     * A UUID from its canonical 36-character form only ({@code UUID.fromString} also accepts
     * shortened forms such as {@code 1-1-1-1-1}).
     *
     * @throws IllegalArgumentException if {@code text} isn't in that form
     */
    static java.util.UUID parseUuid(String text) {
        if (!UUID_FORMAT.matcher(text).matches()) {
            throw UUID.mismatch();
        }
        return java.util.UUID.fromString(text);
    }

    private static Number number(Object value) {
        if (value instanceof Number n) {
            return n;
        }
        throw new NumberFormatException();
    }

    private static BigDecimal decimal(Object value) {
        if (value instanceof BigDecimal d) {
            return d;
        }
        if (value instanceof BigInteger i) {
            return new BigDecimal(i);
        }
        if (value instanceof String s) {
            return new BigDecimal(s.trim());
        }
        return new BigDecimal(number(value).toString()); // NaN and Infinity throw NumberFormatException
    }

    private static BigDecimal wholeNumber(Object value) {
        return decimal(number(value));
    }
}
