package io.github.ashishlohia70.sqlflexquery;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Opaque cursor tokens: a flat JSON object of sort-key values, UTF-8, base64url without padding.
 *
 * <p>Values keep their Java type across the round trip, so a decoded cursor binds exactly like the
 * row value it came from. Strings, booleans and numbers are plain JSON ({@code Integer}/{@code Long}
 * decode as {@code Long}, fractions as {@code Double}). These types are tagged, e.g.
 * {@code {"$timestamp":"2024-06-01T10:00:00.123456"}}: {@link Timestamp}, {@link java.sql.Date},
 * {@link Date}, {@link Instant}, {@link OffsetDateTime}, {@link LocalDateTime}, {@link LocalDate},
 * {@link LocalTime}, {@link BigDecimal} and {@link UUID}.
 *
 * <p>Tokens are encoded, not encrypted or signed: clients can read and alter them. That is safe
 * because cursor values are always bound as parameters, never written into SQL, and decoding
 * accepts only the scalar types above, with numbers of at most 100 digits. A query also converts
 * each value to its key's {@link ValueType}, so a value of the wrong type is rejected before it
 * reaches the database. Even so, don't sort a cursor on secret columns.
 */
public final class CursorCodec {

    /** Longest token {@link #decode} accepts. */
    public static final int MAX_TOKEN_LENGTH = 8192;

    private static final Map<String, Function<String, Object>> TAGS = new LinkedHashMap<>();

    static {
        TAGS.put("$timestamp", s -> Timestamp.valueOf(LocalDateTime.parse(s)));
        TAGS.put("$sqlDate", s -> java.sql.Date.valueOf(LocalDate.parse(s)));
        TAGS.put("$date", s -> Date.from(Instant.parse(s)));
        TAGS.put("$instant", Instant::parse);
        TAGS.put("$offsetDateTime", OffsetDateTime::parse);
        TAGS.put("$localDateTime", LocalDateTime::parse);
        TAGS.put("$localDate", LocalDate::parse);
        TAGS.put("$localTime", LocalTime::parse);
        TAGS.put("$decimal", s -> ValueType.checkedDecimal(new BigDecimal(s)));
        TAGS.put("$uuid", ValueType::parseUuid);
    }

    private CursorCodec() {
    }

    /**
     * Encodes sort-key values into an opaque, URL-safe token.
     *
     * @throws IllegalArgumentException if a value's type isn't supported, or a number isn't finite
     */
    public static String encode(Map<String, ?> values) {
        StringBuilder json = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            if (!first) {
                json.append(',');
            }
            first = false;
            writeString(json, entry.getKey());
            json.append(':');
            writeValue(json, entry.getKey(), entry.getValue());
        }
        json.append('}');
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Decodes a token produced by {@link #encode}.
     *
     * @throws IllegalArgumentException with the message {@code "Invalid cursor"} if the token is malformed
     */
    public static Map<String, Object> decode(String token) {
        if (token == null || token.isEmpty() || token.length() > MAX_TOKEN_LENGTH) {
            throw invalid(null);
        }
        String json;
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(token);
            json = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (IllegalArgumentException | CharacterCodingException e) {
            throw invalid(e);
        }
        try {
            return new Parser(json).parseCursor();
        } catch (RuntimeException e) {
            throw invalid(e);
        }
    }

    private static IllegalArgumentException invalid(Exception cause) {
        return new IllegalArgumentException("Invalid cursor", cause);
    }

    private static void writeValue(StringBuilder json, String key, Object value) {
        if (value == null) {
            json.append("null");
        } else if (value instanceof Boolean) {
            json.append(value);
        } else if (value instanceof String || value instanceof Character) {
            writeString(json, value.toString());
        } else if (value instanceof Integer || value instanceof Long || value instanceof Short
                || value instanceof Byte || value instanceof BigInteger) {
            json.append(value);
        } else if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (!Double.isFinite(d)) {
                throw new IllegalArgumentException("Cursor value for \"" + key + "\" must be a finite number.");
            }
            // Float.toString keeps a float's short form (0.1f is "0.1", not 0.10000000149011612).
            json.append(value instanceof Float ? value.toString() : Double.toString(d));
        } else {
            String[] tagged = tag(value);
            if (tagged == null) {
                throw new IllegalArgumentException("Cursor value for \"" + key + "\" has unsupported type "
                        + value.getClass().getName() + ".");
            }
            json.append('{');
            writeString(json, tagged[0]);
            json.append(':');
            writeString(json, tagged[1]);
            json.append('}');
        }
    }

    /** {tag, text} for a tagged type, or null. Subclasses are checked before their parents. */
    private static String[] tag(Object value) {
        if (value instanceof Timestamp ts) {
            return new String[] {"$timestamp", ts.toLocalDateTime().toString()};
        }
        if (value instanceof java.sql.Date d) {
            return new String[] {"$sqlDate", d.toLocalDate().toString()};
        }
        if (value instanceof Date d) {
            return new String[] {"$date", d.toInstant().toString()};
        }
        if (value instanceof Instant i) {
            return new String[] {"$instant", i.toString()};
        }
        if (value instanceof OffsetDateTime o) {
            return new String[] {"$offsetDateTime", o.toString()};
        }
        if (value instanceof LocalDateTime l) {
            return new String[] {"$localDateTime", l.toString()};
        }
        if (value instanceof LocalDate l) {
            return new String[] {"$localDate", l.toString()};
        }
        if (value instanceof LocalTime l) {
            return new String[] {"$localTime", l.toString()};
        }
        if (value instanceof BigDecimal b) {
            return new String[] {"$decimal", b.toString()};
        }
        if (value instanceof UUID u) {
            return new String[] {"$uuid", u.toString()};
        }
        return null;
    }

    private static void writeString(StringBuilder json, String s) {
        json.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                case '\b' -> json.append("\\b");
                case '\f' -> json.append("\\f");
                default -> {
                    if (c < 0x20) {
                        json.append(String.format("\\u%04x", (int) c));
                    } else {
                        json.append(c);
                    }
                }
            }
        }
        json.append('"');
    }

    /**
     * Strict parser for the one shape a cursor has: a flat object whose values are strings, numbers,
     * booleans, null, or a one-key tag object. Arrays and other nesting are rejected.
     */
    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) {
            this.s = s;
        }

        Map<String, Object> parseCursor() {
            skipWhitespace();
            Map<String, Object> values = new LinkedHashMap<>();
            expect('{');
            skipWhitespace();
            if (peek() == '}') {
                i++;
            } else {
                while (true) {
                    skipWhitespace();
                    String key = parseString();
                    if (values.containsKey(key)) {
                        throw new IllegalArgumentException("duplicate key");
                    }
                    skipWhitespace();
                    expect(':');
                    skipWhitespace();
                    values.put(key, parseValue());
                    skipWhitespace();
                    char c = next();
                    if (c == '}') {
                        break;
                    }
                    if (c != ',') {
                        throw new IllegalArgumentException("expected , or }");
                    }
                }
            }
            skipWhitespace();
            if (i != s.length()) {
                throw new IllegalArgumentException("trailing data");
            }
            return values;
        }

        private Object parseValue() {
            char c = peek();
            if (c == '"') {
                return parseString();
            }
            if (c == '{') {
                return parseTag();
            }
            if (c == 't' && s.startsWith("true", i)) {
                i += 4;
                return Boolean.TRUE;
            }
            if (c == 'f' && s.startsWith("false", i)) {
                i += 5;
                return Boolean.FALSE;
            }
            if (c == 'n' && s.startsWith("null", i)) {
                i += 4;
                return null;
            }
            return parseNumber();
        }

        private Object parseTag() {
            expect('{');
            skipWhitespace();
            String tag = parseString();
            skipWhitespace();
            expect(':');
            skipWhitespace();
            String text = parseString();
            skipWhitespace();
            expect('}');
            Function<String, Object> decoder = TAGS.get(tag);
            if (decoder == null) {
                throw new IllegalArgumentException("unknown tag");
            }
            return decoder.apply(text);
        }

        private Object parseNumber() {
            int start = i;
            if (peek() == '-') {
                i++;
            }
            boolean integral = true;
            int digits = digits();
            if (digits == 0 || (digits > 1 && s.charAt(i - digits) == '0')) {
                throw new IllegalArgumentException("bad number");
            }
            if (i < s.length() && s.charAt(i) == '.') {
                integral = false;
                i++;
                if (digits() == 0) {
                    throw new IllegalArgumentException("bad number");
                }
            }
            if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                integral = false;
                i++;
                if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
                    i++;
                }
                if (digits() == 0) {
                    throw new IllegalArgumentException("bad number");
                }
            }
            String text = s.substring(start, i);
            if (integral) {
                if (digits > ValueType.MAX_DECIMAL_DIGITS) {
                    throw new IllegalArgumentException("number out of range");
                }
                BigInteger big = new BigInteger(text);
                return big.bitLength() < 64 ? (Object) big.longValue() : big;
            }
            double d = Double.parseDouble(text);
            if (!Double.isFinite(d)) {
                throw new IllegalArgumentException("number out of range");
            }
            return d;
        }

        private int digits() {
            int start = i;
            while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') {
                i++;
            }
            return i - start;
        }

        private String parseString() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (true) {
                char c = next();
                if (c == '"') {
                    return out.toString();
                }
                if (c < 0x20) {
                    throw new IllegalArgumentException("control character in string");
                }
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                char e = next();
                switch (e) {
                    case '"', '\\', '/' -> out.append(e);
                    case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r');
                    case 't' -> out.append('\t');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'u' -> {
                        if (i + 4 > s.length()) {
                            throw new IllegalArgumentException("bad escape");
                        }
                        int code = 0;
                        for (int k = i; k < i + 4; k++) {
                            int digit = Character.digit(s.charAt(k), 16);
                            if (digit < 0) {
                                throw new IllegalArgumentException("bad escape");
                            }
                            code = code * 16 + digit;
                        }
                        out.append((char) code);
                        i += 4;
                    }
                    default -> throw new IllegalArgumentException("bad escape");
                }
            }
        }

        private void skipWhitespace() {
            while (i < s.length() && " \t\r\n".indexOf(s.charAt(i)) >= 0) {
                i++;
            }
        }

        private char peek() {
            if (i >= s.length()) {
                throw new IllegalArgumentException("unexpected end");
            }
            return s.charAt(i);
        }

        private char next() {
            char c = peek();
            i++;
            return c;
        }

        private void expect(char c) {
            if (next() != c) {
                throw new IllegalArgumentException("expected " + c);
            }
        }
    }
}
