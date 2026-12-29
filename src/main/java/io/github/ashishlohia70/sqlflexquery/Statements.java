package io.github.ashishlohia70.sqlflexquery;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Checks shared by the INSERT, UPDATE and DELETE builders. Package-private. */
final class Statements {

    private Statements() {
    }

    static void checkWhere(String verb, List<Criteria> where, boolean allRows) {
        for (Criteria c : where) {
            if (c.having()) {
                throw new IllegalArgumentException(verb + " has no HAVING clause; criteria for \"" + c.key()
                        + "\" are marked forHaving().");
            }
        }
        if (where.isEmpty() && !allRows) {
            throw new IllegalStateException(verb + " without conditions would affect every row. "
                    + "Add where(...) or call allRows() if that is intended.");
        }
    }

    /**
     * With {@code mappedKeysOnly()}, throws unless every key is in the column mapper, so a map from
     * a request body can't write (or filter on) a column the code didn't list.
     */
    static void checkMapped(String verb, boolean mappedKeysOnly, Map<String, String> mapper,
                            Collection<String> keys, List<Criteria> where, List<String> returning) {
        if (!mappedKeysOnly) {
            return;
        }
        List<String> all = new ArrayList<>(keys);
        where.forEach(c -> all.add(c.key()));
        all.addAll(returning);
        List<String> unknown = all.stream().filter(k -> !mapper.containsKey(k)).distinct().toList();
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException(verb + " uses keys that aren't in the column mapper: " + unknown
                    + " (mappedKeysOnly() is on).");
        }
    }
}
