import io.github.ashishlohia70.sqlflexquery.Criteria;
import io.github.ashishlohia70.sqlflexquery.Operation;
import io.github.ashishlohia70.sqlflexquery.QueryBuilder;
import io.github.ashishlohia70.sqlflexquery.QueryDefinition;
import io.github.ashishlohia70.sqlflexquery.QueryRequest;
import io.github.ashishlohia70.sqlflexquery.QueryRequest.Condition;
import io.github.ashishlohia70.sqlflexquery.QueryRequest.SortTerm;
import io.github.ashishlohia70.sqlflexquery.QueryRequestException;
import io.github.ashishlohia70.sqlflexquery.QueryResult;
import io.github.ashishlohia70.sqlflexquery.ValueType;

import java.util.List;
import java.util.Map;

/**
 * A search endpoint where the client chooses the columns, filters, sort and page, as JSON or as
 * URL parameters. The column mapper is the allowlist: keys outside it (or hidden) are rejected
 * with every problem listed.
 *
 * <pre>
 * mvn -q compile
 * java -cp target/classes examples/RequestQueries.java
 * </pre>
 */
public class RequestQueries {

    static QueryDefinition products(String dialect) {
        return new QueryBuilder(dialect)
                .baseQuery("""
                        SELECT /*SELECT_COLUMNS*/
                        FROM products p
                        JOIN categories c ON c.id = p.category_id
                        /*WHERE_CLAUSE*/
                        /*ORDER_BY*/
                        /*LIMIT_CLAUSE*/
                        """)
                .columnMapper(Map.of(
                        "id", "p.id",
                        "name", "p.name",
                        "price", "p.price",
                        "category", "c.name",
                        "addedAt", "p.created_at",
                        "tenantId", "p.tenant_id"))
                .hidden("tenantId") // the server filters on it; clients can't see or use it
                .valueTypes(Map.of("id", ValueType.LONG, "price", ValueType.DECIMAL, "addedAt", ValueType.TIMESTAMP))
                .tieBreaker("id") // ends every sort, so pages never repeat or skip rows
                .toDefinition();
    }

    public static void main(String[] args) {
        // What Jackson would read from:
        // {"select": ["id", "name", "price"],
        //  "textSearch": [{"key": "name", "operation": "CONTAINS", "value": "50% off", "ignoreCase": true}],
        //  "where": [{"key": "price", "operation": "BETWEEN", "value": ["10", "99.99"]},
        //            {"key": "category", "operation": "IN", "value": ["Books", "Games"]},
        //            {"key": "addedAt", "operation": "GTE", "value": "2024-06-01"}],
        //  "orderBy": [{"key": "price", "direction": "DESC"}],
        //  "page": 2, "size": 10}
        QueryRequest request = new QueryRequest(
                List.of("id", "name", "price"),
                List.of(Condition.ignoringCase("name", Operation.CONTAINS, "50% off")),
                List.of(Condition.of("price", Operation.BETWEEN, List.of("10", "99.99")),
                        Condition.of("category", Operation.IN, List.of("Books", "Games")),
                        Condition.of("addedAt", Operation.GTE, "2024-06-01")),
                List.of(),
                List.of(SortTerm.desc("price")),
                2, 10, null, null);

        for (String dialect : List.of("postgres", "mssql", "oracle")) {
            QueryResult q = products(dialect).newQuery(request)
                    .where(Criteria.eq("tenantId", 42)) // the server's own filter
                    .build();
            System.out.println("=== " + dialect);
            System.out.println(q.searchQuery().replaceAll("\\s+", " ").trim());
            System.out.println("params: " + q.params());
            System.out.println();
        }

        // The same request as URL parameters, e.g. from URI.getRawQuery() or a framework's map.
        String url = "select=id,name,price&search[name]=50%25+off&filter[price][between]=10,99.99"
                + "&filter[category][in]=Books,Games&filter[addedAt][gte]=2024-06-01&sort=-price&page=2&size=10";
        QueryResult fromUrl = products("postgres").newQuery(QueryRequest.decodeQueryString(url))
                .where(Criteria.eq("tenantId", 42))
                .build();
        System.out.println("=== postgres, from ?" + url);
        System.out.println(fromUrl.searchQuery().replaceAll("\\s+", " ").trim());
        System.out.println("params: " + fromUrl.params());
        System.out.println();

        // A request outside the allowlist: every problem comes back at once, ready for an HTTP 400.
        QueryRequest bad = new QueryRequest(
                List.of("id", "cost_price"),
                List.of(),
                List.of(Condition.of("tenantId", Operation.EQ, 7),
                        Condition.of("name", Operation.LIKE, "%"),
                        Condition.of("price", Operation.GT, "cheap")),
                List.of(),
                List.of(SortTerm.asc("cost_price")),
                null, 1000, null, null);
        try {
            products("postgres").newQuery(bad);
        } catch (QueryRequestException e) {
            System.out.println("=== rejected");
            e.problems().forEach(System.out::println);
        }

        // From a URL, problems name the parameters the client wrote.
        try {
            products("postgres").newQuery(QueryRequest.decodeQueryString(
                    "select=id,cost_price&filter[tenantId]=7&filter[name][like]=%25&filter[price][gt]=cheap"
                            + "&filter[name][matches]=x&sort=cost_price&size=1000"));
        } catch (QueryRequestException e) {
            System.out.println();
            System.out.println("=== rejected, from a URL");
            e.problems().forEach(System.out::println);
        }
    }
}
