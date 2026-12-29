import io.github.ashishlohia70.sqlflexquery.Criteria;
import io.github.ashishlohia70.sqlflexquery.DialectHelpers;
import io.github.ashishlohia70.sqlflexquery.QueryBuilder;
import io.github.ashishlohia70.sqlflexquery.QueryResult;
import io.github.ashishlohia70.sqlflexquery.Sort;
import io.github.ashishlohia70.sqlflexquery.dialect.Dialects;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * One product search, generated for all seven databases by changing only the dialect name.
 *
 * <pre>
 * mvn -q compile
 * java -cp target/classes examples/SearchAcrossDialects.java
 * </pre>
 */
public class SearchAcrossDialects {

    // An existing query, with markers where the dynamic parts go.
    static final String TEMPLATE = """
            SELECT /*SELECT_COLUMNS*/
            FROM products p
            JOIN categories c ON c.id = p.category_id
            /*WHERE_CLAUSE*/
            /*ORDER_BY*/
            /*LIMIT_CLAUSE*/
            """;

    public static void main(String[] args) {
        for (String dialect : Dialects.builtInNames()) {
            DialectHelpers h = DialectHelpers.of(dialect);

            QueryResult q = new QueryBuilder(dialect)
                    .baseQuery(TEMPLATE)
                    // API keys -> SQL expressions. Unmapped keys are quoted as column names.
                    .columnMapper(Map.of(
                            "id", "p.id",
                            "name", "p.name",
                            "price", "p.price",
                            "category", "c.name",
                            "discontinuedAt", "p.discontinued_at",
                            "brand", h.jsonText("p.attributes", "brand"),
                            "rating", h.jsonNumber("p.attributes", "rating")))
                    .select("id", "name", "price", "category", "brand")
                    // OR-ed group: the search box
                    .textSearch(
                            Criteria.likeIgnoreCase("name", "%laptop%"),
                            Criteria.likeIgnoreCase("category", "%laptop%"))
                    // AND-ed filters
                    .where(
                            Criteria.in("category", List.of("Computers", "Electronics")),
                            Criteria.between("price", new BigDecimal("500"), new BigDecimal("2000")),
                            Criteria.gte("rating", 4),
                            Criteria.isNull("discontinuedAt"))
                    .orderBy(Sort.desc("rating"), Sort.asc("price"))
                    .paginate(2, 20)
                    .build();

            System.out.println("=== " + dialect);
            System.out.println(oneLine(q.searchQuery()));
            System.out.println("params: " + q.params());
            System.out.println(oneLine(q.countQuery()));
            System.out.println();
        }
    }

    static String oneLine(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }
}
