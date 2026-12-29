package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.QueryRequest.Condition;
import io.github.ashishlohia70.sqlflexquery.QueryRequest.SortTerm;
import io.github.ashishlohia70.sqlflexquery.QueryRequestException.Problem;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads a {@link QueryRequest} from query parameters (syntax in {@link QueryRequest#fromParameters}).
 * Only the syntax is checked here; keys, values and limits are the binder's job, which reports
 * against the parameter names collected in {@link RequestPaths}.
 */
final class QueryStrings {

    static final String OPERATIONS = "eq, neq, gt, gte, lt, lte, in, between, isNull, isNotNull, contains,"
            + " startsWith, endsWith (the last three also with IgnoreCase, e.g. containsIgnoreCase)";

    private static final String IGNORE_CASE = "IGNORECASE";

    /** The request, the parameter behind each condition, and any syntax problems. */
    record Parsed(QueryRequest request, RequestPaths paths, List<Problem> problems) {
    }

    private final List<Problem> problems = new ArrayList<>();
    private final List<String> select = new ArrayList<>();
    private final List<Condition> search = new ArrayList<>();
    private final List<Condition> filter = new ArrayList<>();
    private final List<Condition> having = new ArrayList<>();
    private final List<String> searchNames = new ArrayList<>();
    private final List<String> filterNames = new ArrayList<>();
    private final List<String> havingNames = new ArrayList<>();
    private final List<SortTerm> sort = new ArrayList<>();
    private Integer page;
    private Integer size;
    private String after;
    private String before;

    private QueryStrings() {
    }

    static Parsed parse(Map<String, ?> parameters) {
        QueryStrings p = new QueryStrings();
        for (Map.Entry<String, ?> e : parameters.entrySet()) {
            if (e.getKey() == null) {
                throw new IllegalArgumentException("Query parameter names can't be null");
            }
            p.parameter(e.getKey(), values(e.getKey(), e.getValue()));
        }
        QueryRequest request = new QueryRequest(p.select, p.search, p.filter, p.having, p.sort, p.page, p.size,
                p.after, p.before);
        return new Parsed(request, RequestPaths.forParameters(p.searchNames, p.filterNames, p.havingNames),
                List.copyOf(p.problems));
    }

    private void parameter(String name, List<String> values) {
        switch (name) {
            case "select" -> values.forEach(v -> select.addAll(split(v)));
            case "sort" -> values.forEach(v -> split(v).forEach(this::sortTerm));
            case "page" -> page = integer(name, values);
            case "size" -> size = integer(name, values);
            case "after" -> after = single(name, values);
            case "before" -> before = single(name, values);
            case "search", "filter", "having" ->
                    problem(name, "name the key: " + name + "[key]=... or " + name + "[key][operation]=...");
            default -> {
                if (name.startsWith("search[")) {
                    condition(name, "search", values, search, searchNames);
                } else if (name.startsWith("filter[")) {
                    condition(name, "filter", values, filter, filterNames);
                } else if (name.startsWith("having[")) {
                    condition(name, "having", values, having, havingNames);
                }
                // Anything else belongs to the endpoint, not to us.
            }
        }
    }

    private void sortTerm(String term) {
        if (term.startsWith("-")) {
            sort.add(SortTerm.desc(term.substring(1).trim()));
        } else {
            sort.add(SortTerm.asc(term.startsWith("+") ? term.substring(1).trim() : term));
        }
    }

    /** {@code list[key]} or {@code list[key][operation]}. */
    private void condition(String name, String list, List<String> values, List<Condition> into, List<String> names) {
        int close = name.indexOf(']', list.length());
        String rest = close < 0 ? null : name.substring(close + 1);
        if (rest == null || !(rest.isEmpty() || (rest.startsWith("[") && rest.indexOf(']') == rest.length() - 1))) {
            problem(name, "expected " + list + "[key] or " + list + "[key][operation]");
            return;
        }
        String key = name.substring(list.length() + 1, close);
        Operation op;
        boolean ignoreCase;
        if (rest.isEmpty()) {
            boolean searching = list.equals("search");
            op = searching ? Operation.CONTAINS : Operation.EQ;
            ignoreCase = searching;
        } else {
            String opName = rest.substring(1, rest.length() - 1).trim().replace("_", "").toUpperCase(Locale.ROOT);
            ignoreCase = opName.length() > IGNORE_CASE.length() && opName.endsWith(IGNORE_CASE);
            if (ignoreCase) {
                opName = opName.substring(0, opName.length() - IGNORE_CASE.length());
            }
            try {
                op = Operation.from(opName);
            } catch (IllegalArgumentException e) {
                problem(name, "unknown operation " + RequestBinder.echo(rest.substring(1, rest.length() - 1))
                        + "; use one of " + OPERATIONS);
                return;
            }
        }
        Boolean flag = ignoreCase ? Boolean.TRUE : null;
        switch (op) {
            case NULL, NOT_NULL -> {
                for (String v : values) {
                    if (!v.isEmpty() && !v.equalsIgnoreCase("true")) {
                        problem(name, "takes no value: send " + name + " alone or =true");
                        return;
                    }
                }
                add(name, new Condition(key, op, null, flag), into, names);
            }
            case IN, BETWEEN -> {
                List<String> all = new ArrayList<>();
                values.forEach(v -> all.addAll(split(v)));
                add(name, new Condition(key, op, all, flag), into, names);
            }
            default -> values.forEach(v -> add(name, new Condition(key, op, v, flag), into, names));
        }
    }

    private static void add(String name, Condition condition, List<Condition> into, List<String> names) {
        into.add(condition);
        names.add(name);
    }

    private Integer integer(String name, List<String> values) {
        String v = single(name, values);
        if (v == null) {
            return null;
        }
        try {
            return Integer.valueOf(v.trim());
        } catch (NumberFormatException e) {
            problem(name, "must be a whole number, got " + RequestBinder.echo(v));
            return null;
        }
    }

    /** The one value of a parameter; {@code null} if it is empty. */
    private String single(String name, List<String> values) {
        if (values.size() > 1) {
            problem(name, "send it once");
            return null;
        }
        String v = values.isEmpty() ? "" : values.get(0);
        return v.isBlank() ? null : v;
    }

    private void problem(String path, String message) {
        problems.add(new Problem(path, message));
    }

    /** Comma-separated values, trimmed, empty ones dropped. */
    private static List<String> split(String value) {
        return Arrays.stream(value.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static List<String> values(String name, Object value) {
        if (value == null) {
            return List.of("");
        }
        if (value instanceof String s) {
            return List.of(s);
        }
        Collection<?> items = value instanceof String[] array ? Arrays.asList(array)
                : value instanceof Collection<?> c ? c : null;
        if (items != null && items.stream().allMatch(i -> i == null || i instanceof String)) {
            return items.stream().map(i -> i == null ? "" : (String) i).toList();
        }
        throw new IllegalArgumentException("Query parameter \"" + name + "\" must be a String, a String[] or a"
                + " collection of strings, not " + value.getClass().getName());
    }

    static Map<String, List<String>> decode(String rawQuery) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (rawQuery == null) {
            return result;
        }
        List<Problem> malformed = new ArrayList<>();
        String query = rawQuery.startsWith("?") ? rawQuery.substring(1) : rawQuery;
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            try {
                String name = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
                String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                result.computeIfAbsent(name, k -> new ArrayList<>()).add(value);
            } catch (IllegalArgumentException e) {
                malformed.add(new Problem("query", "malformed percent-encoding in " + RequestBinder.echo(pair)));
            }
        }
        if (!malformed.isEmpty()) {
            throw new QueryRequestException(malformed);
        }
        return result;
    }
}
