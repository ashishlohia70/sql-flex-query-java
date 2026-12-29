package io.github.ashishlohia70.sqlflexquery;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * How {@link RequestBinder} names the place of a problem. A {@link QueryRequest} built from JSON
 * uses its own field paths ({@code where[2].value}); one parsed from query parameters names the
 * parameter the client wrote ({@code filter[age][gte]}), since a URL has no {@code where[2]}.
 */
final class RequestPaths {

    static final RequestPaths RECORD = new RequestPaths(null);

    // List name ("textSearch", "where", "having") -> the parameter behind each condition, in order.
    private final Map<String, List<String>> parameters;

    private RequestPaths(Map<String, List<String>> parameters) {
        this.parameters = parameters;
    }

    static RequestPaths forParameters(List<String> search, List<String> filter, List<String> having) {
        return new RequestPaths(Map.of("textSearch", search, "where", filter, "having", having));
    }

    /** A whole list or field: {@code where} / {@code filter}, {@code orderBy} / {@code sort}, {@code size}. */
    String field(String name) {
        if (parameters == null) {
            return name;
        }
        return switch (name) {
            case "textSearch" -> "search";
            case "where" -> "filter";
            case "orderBy" -> "sort";
            default -> name;
        };
    }

    String condition(String list, int index) {
        return parameters == null ? list + "[" + index + "]" : parameters.get(list).get(index);
    }

    /** A part of a condition or sort term: {@code .key}, {@code .operation}, {@code .value}. */
    String part(String path, String part) {
        return parameters == null ? path + "." + part : path;
    }

    /** One value of a list value ({@code IN}, {@code BETWEEN}). */
    String element(String path, int index) {
        return parameters == null ? path + "[" + index + "]" : path;
    }

    String select(int index) {
        return parameters == null ? "select[" + index + "]" : "select";
    }

    String sort(int index) {
        return parameters == null ? "orderBy[" + index + "]" : "sort";
    }

    /** An operation as the request spells it: {@code STARTS_WITH} in JSON, {@code startsWith} in a URL. */
    String name(Operation op) {
        if (parameters == null) {
            return op.name();
        }
        return switch (op) {
            case NULL -> "isNull";
            case NOT_NULL -> "isNotNull";
            case NOT_LIKE -> "notLike";
            case STARTS_WITH -> "startsWith";
            case ENDS_WITH -> "endsWith";
            default -> op.name().toLowerCase(Locale.ROOT);
        };
    }
}
