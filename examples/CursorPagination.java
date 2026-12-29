import io.github.ashishlohia70.sqlflexquery.Criteria;
import io.github.ashishlohia70.sqlflexquery.Cursor;
import io.github.ashishlohia70.sqlflexquery.CursorPage;
import io.github.ashishlohia70.sqlflexquery.QueryBuilder;
import io.github.ashishlohia70.sqlflexquery.QueryDefinition;
import io.github.ashishlohia70.sqlflexquery.QueryResult;
import io.github.ashishlohia70.sqlflexquery.Sort;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Keyset pagination through a large table. The "database" here is an in-memory list, so the
 * example runs without a driver; with JDBC you'd run q.searchQuery() and read the rows with
 * Jdbc.readRows(resultSet).
 *
 * <pre>
 * mvn -q compile
 * java -cp target/classes examples/CursorPagination.java
 * </pre>
 */
public class CursorPagination {

    static final String TEMPLATE = """
            SELECT /*SELECT_COLUMNS*/
            FROM orders o
            /*WHERE_CLAUSE*/
            /*ORDER_BY*/
            /*LIMIT_CLAUSE*/
            """;

    /** Set up once and shared by every request: immutable and thread-safe. */
    static final QueryDefinition PAID_ORDERS = new QueryBuilder("postgres")
            .baseQuery(TEMPLATE)
            .columnMapper(Map.of("id", "o.id", "createdAt", "o.created_at", "total", "o.total", "status", "o.status"))
            .select("id", "createdAt", "total")
            .where(Criteria.eq("status", "PAID"))
            .orderBy(Sort.desc("createdAt"))
            .tieBreaker("id") // a unique key ends every sort: createdAt DESC, id DESC
            .toDefinition();

    /** What a web handler would do: build the query from the request's cursor and return a page. */
    static CursorPage<Map<String, Object>> listOrders(String after, String before) {
        QueryResult q = PAID_ORDERS.newQuery()
                .cursorPaginate(3, Cursor.of(after, before))
                .build();

        System.out.println(q.searchQuery().replaceAll("\\s+", " ").trim());
        System.out.println("params: " + q.params());

        List<Map<String, Object>> rows = fakeDatabase(q);
        return CursorPage.build(rows, q);
    }

    public static void main(String[] args) {
        CursorPage<Map<String, Object>> page1 = listOrders(null, null);
        print("page 1", page1);

        CursorPage<Map<String, Object>> page2 = listOrders(page1.nextCursor(), null);
        print("page 2", page2);

        CursorPage<Map<String, Object>> back = listOrders(null, page2.prevCursor());
        print("back to page 1", back);
    }

    static void print(String title, CursorPage<Map<String, Object>> page) {
        System.out.println("--- " + title + ": ids " + page.items().stream().map(r -> r.get("id")).toList()
                + " hasNext=" + page.hasNextPage() + " hasPrevious=" + page.hasPreviousPage());
        System.out.println("    nextCursor=" + page.nextCursor());
        System.out.println();
    }

    // ---- stand-in for the database ------------------------------------------------------------

    static final List<Map<String, Object>> ORDERS = new ArrayList<>();

    static {
        for (long id = 1; id <= 8; id++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id);
            row.put("createdAt", Timestamp.valueOf(LocalDateTime.of(2024, 6, 1, 10, 0).plusHours(id / 2)));
            row.put("total", 10 * id);
            ORDERS.add(row);
        }
    }

    /** Applies the keyset condition and the (possibly reversed) order the generated SQL asks for. */
    static List<Map<String, Object>> fakeDatabase(QueryResult q) {
        boolean backward = q.searchQuery().contains("ASC");
        List<Object> p = q.params();
        List<Map<String, Object>> rows = new ArrayList<>(ORDERS);
        rows.sort((a, b) -> {
            int c = ((Timestamp) b.get("createdAt")).compareTo((Timestamp) a.get("createdAt"));
            return c != 0 ? c : Long.compare((Long) b.get("id"), (Long) a.get("id"));
        });
        if (backward) {
            java.util.Collections.reverse(rows);
        }
        if (p.size() > 1) { // params: status, createdAt, createdAt, id
            Timestamp t = (Timestamp) p.get(1);
            long id = (Long) p.get(3);
            rows.removeIf(r -> {
                int c = ((Timestamp) r.get("createdAt")).compareTo(t);
                int byId = Long.compare((Long) r.get("id"), id);
                return backward ? (c < 0 || (c == 0 && byId <= 0)) : (c > 0 || (c == 0 && byId >= 0));
            });
        }
        return rows.subList(0, Math.min(4, rows.size())); // LIMIT size + 1
    }
}
