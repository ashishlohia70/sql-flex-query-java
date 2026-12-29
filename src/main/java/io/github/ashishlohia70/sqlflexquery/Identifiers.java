package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.Dialect;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Turns keys into SQL column references.
 *
 * <p>A key found in the column mapper becomes the mapped SQL expression, verbatim. Any other key
 * is treated as an identifier:
 * <ul>
 *   <li>{@code status} is folded by the dialect's {@link Dialect#identifierCase()} and quoted:
 *       {@code "status"}, {@code `status`}, {@code [status]}, or {@code "STATUS"} on Oracle/Snowflake.</li>
 *   <li>An already-quoted name in any style ({@code "Status"}, {@code `Status`}, {@code [Status]}) is
 *       re-quoted exactly, in the dialect's own style.</li>
 *   <li>A qualified name ({@code u.status}, {@code u.*}, {@code u."Status"}) keeps its plain parts
 *       unquoted, so the database resolves them as written.</li>
 *   <li>Anything else (spaces, operators, parentheses...) is quoted as one identifier, so a key that
 *       came from a request can never inject SQL. Put SQL expressions in the column mapper instead.</li>
 * </ul>
 */
public final class Identifiers {

    private Identifiers() {
    }

    /** The mapped expression for {@code key}, or the key quoted as an identifier. */
    public static String key(Map<String, String> columnMapper, String key, Dialect dialect) {
        if (columnMapper != null) {
            String mapped = columnMapper.get(key);
            if (mapped != null && !mapped.isBlank()) {
                return mapped;
            }
        }
        return quote(key, dialect);
    }

    /** Quotes a (possibly qualified) identifier for the dialect, following the rules above. */
    public static String quote(String name, Dialect dialect) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Identifier must not be empty.");
        }
        List<Part> parts = parse(name);
        if (parts == null) {
            return dialect.quoteIdentifier(name);
        }
        if (parts.size() == 1) {
            Part part = parts.get(0);
            return switch (part.kind) {
                case PLAIN -> dialect.quoteIdentifier(dialect.identifierCase().apply(part.text));
                case QUOTED -> dialect.quoteIdentifier(part.text);
                case STAR -> "*";
            };
        }
        StringJoiner joined = new StringJoiner(".");
        for (Part part : parts) {
            joined.add(part.kind == Kind.QUOTED ? dialect.quoteIdentifier(part.text) : part.text);
        }
        return joined.toString();
    }

    private enum Kind { PLAIN, QUOTED, STAR }

    private record Part(Kind kind, String text) {
    }

    /** Splits {@code a."b".[c]} into parts, or returns null if the name isn't a well-formed identifier. */
    private static List<Part> parse(String s) {
        List<Part> parts = new ArrayList<>();
        int i = 0;
        int n = s.length();
        while (true) {
            if (i >= n) {
                return null;
            }
            char c = s.charAt(i);
            if (c == '"' || c == '`' || c == '[') {
                char close = c == '[' ? ']' : c;
                StringBuilder text = new StringBuilder();
                int j = i + 1;
                boolean closed = false;
                while (j < n) {
                    char ch = s.charAt(j);
                    if (ch == close) {
                        if (j + 1 < n && s.charAt(j + 1) == close) {
                            text.append(close);
                            j += 2;
                            continue;
                        }
                        closed = true;
                        j++;
                        break;
                    }
                    text.append(ch);
                    j++;
                }
                if (!closed || text.length() == 0) {
                    return null;
                }
                parts.add(new Part(Kind.QUOTED, text.toString()));
                i = j;
            } else if (c == '*') {
                parts.add(new Part(Kind.STAR, "*"));
                i++;
            } else {
                int j = i;
                while (j < n && isIdentifierChar(s.charAt(j), j == i)) {
                    j++;
                }
                if (j == i) {
                    return null;
                }
                parts.add(new Part(Kind.PLAIN, s.substring(i, j)));
                i = j;
            }
            if (i == n) {
                break;
            }
            if (s.charAt(i) != '.') {
                return null;
            }
            i++;
        }
        for (int k = 0; k < parts.size() - 1; k++) {
            if (parts.get(k).kind == Kind.STAR) {
                return null;
            }
        }
        return parts;
    }

    private static boolean isIdentifierChar(char c, boolean first) {
        if (Character.isLetter(c) || c == '_') {
            return true;
        }
        return !first && (Character.isDigit(c) || c == '$');
    }
}
