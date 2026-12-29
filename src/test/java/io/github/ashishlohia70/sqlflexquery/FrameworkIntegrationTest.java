package io.github.ashishlohia70.sqlflexquery;

import io.github.ashishlohia70.sqlflexquery.dialect.PlaceholderStyle;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.Query;
import jakarta.persistence.Table;
import jakarta.persistence.Tuple;
import org.hibernate.jpa.HibernatePersistenceConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the README's Spring and Hibernate recipes for real: Spring's JdbcTemplate, JdbcClient and
 * NamedParameterJdbcTemplate, and Hibernate native queries through a JPA EntityManager, on H2 in
 * PostgreSQL mode with the postgres dialect. Expected rows are computed in Java from the fixture.
 */
class FrameworkIntegrationTest {

    // DATABASE_TO_LOWER makes H2 fold unquoted names to lower case, as PostgreSQL does.
    static final String URL = "jdbc:h2:mem:sfq_frameworks;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

    // ---- Fixture -----------------------------------------------------------------------------

    record Person(long id, String name, String email, String status, long departmentId, LocalDateTime createdAt,
                  long tenantId) {
    }

    record Order(long id, long userId, BigDecimal total, LocalDateTime createdAt) {
    }

    static final Map<Long, String> DEPARTMENTS = Map.of(1L, "Engineering", 2L, "Sales", 3L, "Support");

    static final List<Person> PEOPLE = List.of(
            new Person(1, "Ann Lee", "ann@example.com", "ACTIVE", 2, at(2024, 1, 5), 7),
            new Person(2, "Joanne Park", "joanne@example.com", "PENDING", 1, at(2024, 2, 10), 7),
            new Person(3, "Bob Stone", "bob@example.com", "ACTIVE", 1, at(2024, 3, 15), 7),
            new Person(4, "Hannah Cole", "hannah@example.com", "BLOCKED", 3, at(2024, 4, 20), 7),
            new Person(5, "Annika Berg", "annika@example.com", "ACTIVE", 2, at(2024, 5, 25), 7),
            new Person(6, "Dan Brown", "dan@example.com", "PENDING", 3, at(2024, 6, 30), 7),
            new Person(7, "Annette Ray", "annette@example.com", "ACTIVE", 1, at(2024, 7, 4), 8),
            new Person(8, "Joann Kim", "joann@example.com", "ACTIVE", 2, at(2024, 8, 8), 7));

    static final List<Order> ORDERS = List.of(
            new Order(1, 1, new BigDecimal("50.00"), at(2024, 5, 1)),
            new Order(2, 1, new BigDecimal("20.00"), at(2024, 6, 10)),
            new Order(3, 1, new BigDecimal("30.00"), at(2024, 7, 1)),
            new Order(4, 3, new BigDecimal("100.00"), at(2024, 6, 15)),
            new Order(5, 3, new BigDecimal("15.00"), at(2024, 9, 1)),
            new Order(6, 3, new BigDecimal("5.00"), at(2024, 9, 2)),
            new Order(7, 5, new BigDecimal("500.00"), at(2024, 6, 20)),
            new Order(8, 8, new BigDecimal("40.00"), at(2024, 7, 7)),
            new Order(9, 8, new BigDecimal("60.00"), at(2024, 8, 8)));

    private static LocalDateTime at(int year, int month, int day) {
        return LocalDateTime.of(year, month, day, 9, 30);
    }

    static DriverManagerDataSource dataSource;
    static EntityManagerFactory emf;

    @BeforeAll
    static void setUp() {
        dataSource = new DriverManagerDataSource(URL);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE departments (id BIGINT PRIMARY KEY, name VARCHAR(50) NOT NULL)");
        jdbc.execute("CREATE TABLE users (id BIGINT PRIMARY KEY, name VARCHAR(50) NOT NULL, email VARCHAR(100),"
                + " status VARCHAR(20) NOT NULL, department_id BIGINT NOT NULL, created_at TIMESTAMP NOT NULL,"
                + " tenant_id BIGINT NOT NULL)");
        jdbc.execute("CREATE TABLE orders (id BIGINT PRIMARY KEY, user_id BIGINT NOT NULL, total DECIMAL(10, 2)"
                + " NOT NULL, created_at TIMESTAMP NOT NULL)");
        DEPARTMENTS.forEach((id, name) -> jdbc.update("INSERT INTO departments VALUES (?, ?)", id, name));
        for (Person p : PEOPLE) {
            jdbc.update("INSERT INTO users VALUES (?, ?, ?, ?, ?, ?, ?)", p.id(), p.name(), p.email(), p.status(),
                    p.departmentId(), p.createdAt(), p.tenantId());
        }
        for (Order o : ORDERS) {
            jdbc.update("INSERT INTO orders VALUES (?, ?, ?, ?)", o.id(), o.userId(), o.total(), o.createdAt());
        }
        emf = new HibernatePersistenceConfiguration("sfq-frameworks")
                .managedClass(User.class)
                .jdbcUrl(URL)
                .createEntityManagerFactory();
    }

    @AfterAll
    static void tearDown() {
        if (emf != null) {
            emf.close();
        }
    }

    private static List<Long> expectedIds(Predicate<Person> filter, Comparator<Person> order) {
        return PEOPLE.stream().filter(filter).sorted(order).map(Person::id).toList();
    }

    private static boolean nameContains(Person p, String text) {
        return p.name().toLowerCase(Locale.ROOT).contains(text);
    }

    private static final Comparator<Person> NEWEST_FIRST = Comparator.comparing(Person::createdAt).reversed();

    private static MultiValueMap<String, String> params(String... nameValues) {
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        for (int i = 0; i < nameValues.length; i += 2) {
            params.add(nameValues[i], nameValues[i + 1]);
        }
        return params;
    }

    // ---- Spring: a data-table endpoint (README "A data-table endpoint in Spring Boot") ----------

    static final QueryDefinition USERS = new QueryBuilder("postgres")
            .baseQuery("""
                    SELECT /*SELECT_COLUMNS*/
                    FROM users u
                    JOIN departments d ON d.id = u.department_id
                    /*WHERE_CLAUSE*/
                    /*ORDER_BY*/
                    /*LIMIT_CLAUSE*/
                    """)
            .columnMapper(Map.of(
                    "id", "u.id",
                    "name", "u.name",
                    "email", "u.email",
                    "department", "d.name",
                    "status", "u.status",
                    "createdAt", "u.created_at",
                    "tenantId", "u.tenant_id"))
            .hidden("tenantId")
            .valueTypes(Map.of("id", ValueType.LONG, "createdAt", ValueType.TIMESTAMP))
            .select("id", "name", "email", "department", "status", "createdAt")
            .orderBy(Sort.desc("createdAt"))
            .tieBreaker("id")
            .toDefinition();

    record UserRow(long id, String name, String email, String department, String status, LocalDateTime createdAt) {
    }

    /** The controller method's body. */
    static OffsetPage<UserRow> users(JdbcClient jdbc, MultiValueMap<String, String> params, long tenant) {
        QueryResult q = USERS.newQuery(params)
                .where(Criteria.eq("tenantId", tenant))
                .build();

        List<UserRow> rows = jdbc.sql(q.searchQuery()).params(q.params()).query(UserRow.class).list();
        long total = jdbc.sql(q.countQuery()).params(q.countParams()).query(Long.class).single();
        return OffsetPage.build(rows, total, q);
    }

    @Test
    void jdbcClientServesADataTable() {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        List<Long> all = expectedIds(p -> p.tenantId() == 7 && nameContains(p, "ann")
                && List.of("ACTIVE", "PENDING").contains(p.status()), NEWEST_FIRST);
        assertEquals(4, all.size());

        OffsetPage<UserRow> first = users(jdbc, params("search[name]", "ann", "filter[status][in]", "ACTIVE,PENDING",
                "sort", "-createdAt", "page", "1", "size", "2"), 7);
        assertEquals(all.subList(0, 2), first.items().stream().map(UserRow::id).toList());
        assertEquals(4, first.total());
        assertEquals(2, first.totalPages());
        assertTrue(first.hasNextPage());
        UserRow joann = first.items().get(0);
        assertEquals("Sales", joann.department());
        assertEquals(at(2024, 8, 8), joann.createdAt());

        OffsetPage<UserRow> second = users(jdbc, params("search[name]", "ann", "filter[status][in]", "ACTIVE,PENDING",
                "page", "2", "size", "2"), 7);
        assertEquals(all.subList(2, 4), second.items().stream().map(UserRow::id).toList()); // default sort
        assertFalse(second.hasNextPage());

        // Clients can't name the hidden tenant key, even to sort on it.
        QueryRequestException e = assertThrows(QueryRequestException.class,
                () -> users(jdbc, params("filter[salary][gt]", "1", "sort", "-tenantId"), 7));
        assertEquals(List.of("filter[salary][gt]: unknown key \"salary\"", "sort: unknown key \"tenantId\""),
                e.problems().stream().map(QueryRequestException.Problem::toString).toList());
    }

    @Test
    void jdbcTemplateRunsTheDefaultPlaceholders() {
        QueryResult q = USERS.newQuery(params("filter[department]", "Engineering", "sort", "name"))
                .where(Criteria.eq("tenantId", 7L))
                .build();
        List<Map<String, Object>> rows = new JdbcTemplate(dataSource).queryForList(q.searchQuery(), q.params().toArray());
        assertEquals(expectedIds(p -> p.tenantId() == 7 && p.departmentId() == 1, Comparator.comparing(Person::name)),
                rows.stream().map(r -> ((Number) r.get("id")).longValue()).toList());
    }

    // ---- Templates with their own named parameter (README "Mixing in your own parameters") ------

    static final QueryDefinition CUSTOMERS = new QueryBuilder("postgres")
            .placeholders(PlaceholderStyle.NAMED)
            .baseQuery("""
                    SELECT /*SELECT_COLUMNS*/
                    FROM users u
                    LEFT JOIN (SELECT user_id, COUNT(*) AS n, SUM(total) AS spent
                               FROM orders WHERE created_at >= :since GROUP BY user_id) o
                      ON o.user_id = u.id
                    /*WHERE_CLAUSE*/
                    /*ORDER_BY*/
                    /*LIMIT_CLAUSE*/
                    """)
            .columnMapper(Map.of(
                    "id", "u.id",
                    "name", "u.name",
                    "recentOrders", "COALESCE(o.n, 0)",
                    "recentSpend", "COALESCE(o.spent, 0)"))
            .valueTypes(Map.of("recentOrders", ValueType.INTEGER, "recentSpend", ValueType.DECIMAL))
            .select("id", "name", "recentOrders", "recentSpend")
            .toDefinition();

    static final LocalDate SINCE = LocalDate.of(2024, 6, 1);

    /** Customers with at least two orders since SINCE, biggest recent spenders first. */
    private static List<Long> expectedCustomers() {
        Map<Long, List<Order>> recent = ORDERS.stream()
                .filter(o -> !o.createdAt().isBefore(SINCE.atStartOfDay()))
                .collect(Collectors.groupingBy(Order::userId));
        Comparator<Long> bySpend = Comparator.comparing(
                (Long id) -> recent.get(id).stream().map(Order::total).reduce(BigDecimal.ZERO, BigDecimal::add));
        return recent.keySet().stream().filter(id -> recent.get(id).size() >= 2)
                .sorted(bySpend.reversed().thenComparing(Comparator.naturalOrder())).toList();
    }

    private static final MultiValueMap<String, String> RECENT_BUYERS =
            params("filter[recentOrders][gte]", "2", "sort", "-recentSpend,id");

    @Test
    void namedParameterJdbcTemplateBindsTheTemplatesOwnParameterToo() {
        QueryResult q = CUSTOMERS.newQuery(RECENT_BUYERS).build();
        Map<String, Object> params = new HashMap<>(q.namedParams());
        params.put("since", SINCE);
        List<Map<String, Object>> rows = new NamedParameterJdbcTemplate(dataSource).queryForList(q.searchQuery(), params);
        assertEquals(expectedCustomers(), rows.stream().map(r -> ((Number) r.get("id")).longValue()).toList());

        Map<String, Object> countParams = new HashMap<>(q.namedCountParams());
        countParams.put("since", SINCE);
        Long total = new NamedParameterJdbcTemplate(dataSource).queryForObject(q.countQuery(), countParams, Long.class);
        assertEquals(expectedCustomers().size(), total);

        // JdbcClient takes the same named values.
        List<Map<String, Object>> viaClient = JdbcClient.create(dataSource).sql(q.searchQuery()).params(params)
                .query().listOfRows();
        assertEquals(expectedCustomers(), viaClient.stream().map(r -> ((Number) r.get("id")).longValue()).toList());
    }

    @Test
    void hibernateBindsTheTemplatesOwnParameterToo() {
        QueryResult q = CUSTOMERS.newQuery(RECENT_BUYERS).build();
        EntityManager em = emf.createEntityManager();
        try {
            Query query = em.createNativeQuery(q.searchQuery(), Tuple.class);
            q.namedParams().forEach(query::setParameter);
            query.setParameter("since", SINCE);
            @SuppressWarnings("unchecked")
            List<Tuple> rows = query.getResultList();
            assertEquals(expectedCustomers(), rows.stream().map(t -> ((Number) t.get("id")).longValue()).toList());
            assertEquals(0, new BigDecimal("120.00").compareTo((BigDecimal) rows.get(0).get("recentSpend")));
        } finally {
            em.close();
        }
    }

    // ---- Hibernate: entities from a dynamic query (README "Next to Hibernate and Spring Data JPA") ---

    @Entity(name = "SfqUser")
    @Table(name = "users")
    public static class User {
        @Id
        Long id;
        String name;
        String email;
        String status;
        @Column(name = "department_id")
        Long departmentId;
        @Column(name = "created_at")
        LocalDateTime createdAt;
        @Column(name = "tenant_id")
        Long tenantId;
    }

    static final QueryDefinition SEARCH = new QueryBuilder("postgres")
            .placeholders(PlaceholderStyle.NAMED)
            .baseQuery("""
                    SELECT u.*
                    FROM users u
                    JOIN departments d ON d.id = u.department_id
                    /*WHERE_CLAUSE*/
                    /*ORDER_BY*/
                    /*LIMIT_CLAUSE*/
                    """)
            .columnMapper(Map.of(
                    "id", "u.id",
                    "name", "u.name",
                    "email", "u.email",
                    "department", "d.name",
                    "status", "u.status",
                    "createdAt", "u.created_at"))
            .valueTypes(Map.of("id", ValueType.LONG, "createdAt", ValueType.TIMESTAMP))
            .orderBy(Sort.desc("createdAt"))
            .tieBreaker("id")
            .toDefinition();

    /** The repository fragment's method body. */
    static OffsetPage<User> search(EntityManager em, Map<String, ?> params) {
        QueryResult q = SEARCH.newQuery(params).build();

        Query rows = em.createNativeQuery(q.searchQuery(), User.class);
        q.namedParams().forEach(rows::setParameter);
        Query count = em.createNativeQuery(q.countQuery());
        q.namedCountParams().forEach(count::setParameter);

        @SuppressWarnings("unchecked")
        List<User> users = rows.getResultList();
        return OffsetPage.build(users, ((Number) count.getSingleResult()).longValue(), q);
    }

    @Test
    void hibernateReturnsEntitiesFromADynamicNativeQuery() {
        LocalDateTime from = LocalDate.of(2024, 2, 1).atStartOfDay();
        List<Long> all = expectedIds(p -> nameContains(p, "ann") && !p.createdAt().isBefore(from), NEWEST_FIRST);
        assertTrue(all.size() > 2, "should span pages");
        EntityManager em = emf.createEntityManager();
        try {
            OffsetPage<User> page = search(em, params("search[name]", "ann", "filter[createdAt][gte]", "2024-02-01",
                    "size", "2"));
            assertEquals(all.subList(0, 2), page.items().stream().map(u -> u.id).toList());
            assertEquals(all.size(), page.total());
            assertEquals(Long.valueOf(2), page.items().get(0).departmentId);

            OffsetPage<String> names = page.map(u -> u.name);
            assertEquals(List.of("Joann Kim", "Annette Ray"), names.items());

            // The template fixes the select list, so a request can't change it.
            QueryRequestException e = assertThrows(QueryRequestException.class,
                    () -> search(em, params("select", "name")));
            assertEquals("select: this query's select list is fixed", e.problems().get(0).toString());
        } finally {
            em.close();
        }
    }

    @Test
    void hibernateAlsoTakesJdbcStylePlaceholders() {
        QueryResult q = new QueryBuilder("postgres")
                .baseQuery("SELECT u.* FROM users u /*WHERE_CLAUSE*/ /*ORDER_BY*/")
                .where(Criteria.eq("status", "PENDING"))
                .orderBy(Sort.asc("id"))
                .build();
        EntityManager em = emf.createEntityManager();
        try {
            Query query = em.createNativeQuery(q.searchQuery(), User.class);
            for (int i = 0; i < q.params().size(); i++) {
                query.setParameter(i + 1, q.params().get(i));
            }
            @SuppressWarnings("unchecked")
            List<User> users = query.getResultList();
            assertEquals(expectedIds(p -> p.status().equals("PENDING"), Comparator.comparingLong(Person::id)),
                    users.stream().map(u -> u.id).toList());
        } finally {
            em.close();
        }
    }
}
