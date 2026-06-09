package org.example;

/*
 * ACCEPTANCE TESTS — new pricing specification
 *
 * cost = ceil(base × ageF × nightF × mondayF)
 *
 *            │ Infant 0–5 │ Child 6–14 │ Adult 15–64 / null │ Senior 65+ │
 * ───────────┼────────────┼────────────┼────────────────────┼────────────┤
 * ageF       │   0.00     │   0.70     │       1.00         │   0.75     │
 * nightF     │   0.80     │   0.80     │       0.80         │   0.80     │
 * mondayF *  │   0.65     │   0.65     │       0.65         │   0.65     │
 * * non-holiday Monday only; holiday Monday → mondayF = 1.00
 *
 * Factors are multiplicative — any combination stacks.
 */

import org.junit.jupiter.api.*;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import spark.Spark;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("Prices — acceptance (new spec)")
public class PricesAcceptanceTest {

    @Container
    private static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0")
            .withDatabaseName("lift_pass")
            .withUsername("root")
            .withPassword("mysql");

    private final HttpClient httpClient = HttpClient.newHttpClient();
    private Connection connection;

    @BeforeAll
    void setUp() throws SQLException {
        mysql.start();
        connection = DriverManager.getConnection(mysql.getJdbcUrl(), "root", "mysql");
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("CREATE TABLE IF NOT EXISTS base_price (type VARCHAR(255) PRIMARY KEY, cost INT NOT NULL)");
            stmt.execute("CREATE TABLE IF NOT EXISTS holidays (holiday DATE NOT NULL)");
            stmt.execute("INSERT INTO base_price (type, cost) VALUES ('1jour', 35)");
            stmt.execute("INSERT INTO base_price (type, cost) VALUES ('night', 19)");
            stmt.execute("INSERT INTO holidays (holiday) VALUES ('2019-02-18')"); // Monday holiday
        }
        Prices.createApp(connection, 4568);
        spark.Spark.awaitInitialization();
    }

    @AfterAll
    void tearDown() throws SQLException {
        Spark.stop();
        if (connection != null) connection.close();
    }

    private String get(String path) throws IOException, InterruptedException {
        return httpClient.send(
                HttpRequest.newBuilder().uri(URI.create("http://localhost:4568" + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString()).body();
    }

    private static String cost(int c) { return "{ \"cost\": " + c + "}"; }

    // ------------------------------------------------------------------
    // ageF only — day pass, no date
    // base=35, nightF=1.0, mondayF=1.0
    // ------------------------------------------------------------------

    @Test void infant_dayPass()   throws Exception { assertEquals(cost( 0), get("/prices?type=1jour&age=5"));   }  // 35×0.00       =  0
    @Test void child_dayPass()    throws Exception { assertEquals(cost(25), get("/prices?type=1jour&age=10"));  }  // 35×0.70       = 25
    @Test void adult_dayPass()    throws Exception { assertEquals(cost(35), get("/prices?type=1jour&age=30"));  }  // 35×1.00       = 35
    @Test void unknown_dayPass()  throws Exception { assertEquals(cost(35), get("/prices?type=1jour"));         }  // 35×1.00       = 35
    @Test void senior_dayPass()   throws Exception { assertEquals(cost(27), get("/prices?type=1jour&age=70"));  }  // 35×0.75       = 27

    // ------------------------------------------------------------------
    // ageF × nightF — night pass, no date
    // base=19, nightF=0.8, mondayF=1.0
    // ------------------------------------------------------------------

    @Test void infant_nightPass()  throws Exception { assertEquals(cost( 0), get("/prices?type=night&age=5"));  }  // 19×0.00×0.8   =  0
    @Test void child_nightPass()   throws Exception { assertEquals(cost(11), get("/prices?type=night&age=10")); }  // 19×0.70×0.8   = 11
    @Test void adult_nightPass()   throws Exception { assertEquals(cost(16), get("/prices?type=night&age=30")); }  // 19×1.00×0.8   = 16
    @Test void unknown_nightPass() throws Exception { assertEquals(cost(16), get("/prices?type=night"));        }  // 19×1.00×0.8   = 16
    @Test void senior_nightPass()  throws Exception { assertEquals(cost(12), get("/prices?type=night&age=70")); }  // 19×0.75×0.8   = 12

    // ------------------------------------------------------------------
    // ageF × mondayF — day pass, Monday non-holiday (2019-02-11)
    // base=35, nightF=1.0, mondayF=0.65
    // ------------------------------------------------------------------

    @Test void child_dayPass_monday()   throws Exception { assertEquals(cost(16), get("/prices?type=1jour&age=10&date=2019-02-11")); }  // 35×0.70×0.65  = 16
    @Test void adult_dayPass_monday()   throws Exception { assertEquals(cost(23), get("/prices?type=1jour&age=30&date=2019-02-11")); }  // 35×1.00×0.65  = 23
    @Test void senior_dayPass_monday()  throws Exception { assertEquals(cost(18), get("/prices?type=1jour&age=70&date=2019-02-11")); }  // 35×0.75×0.65  = 18

    // ------------------------------------------------------------------
    // ageF × nightF × mondayF — night pass, Monday non-holiday (all three stacked)
    // base=19, nightF=0.8, mondayF=0.65
    // ------------------------------------------------------------------

    @Test void child_nightPass_monday()  throws Exception { assertEquals(cost( 7), get("/prices?type=night&age=10&date=2019-02-11")); }  // 19×0.70×0.8×0.65 =  7
    @Test void adult_nightPass_monday()  throws Exception { assertEquals(cost(10), get("/prices?type=night&age=30&date=2019-02-11")); }  // 19×1.00×0.8×0.65 = 10
    @Test void senior_nightPass_monday() throws Exception { assertEquals(cost( 8), get("/prices?type=night&age=70&date=2019-02-11")); }  // 19×0.75×0.8×0.65 =  8

    // ------------------------------------------------------------------
    // Holiday Monday — mondayF = 1.0 (Monday Special cancelled)
    // ------------------------------------------------------------------

    @Test void adult_dayPass_holidayMonday()  throws Exception { assertEquals(cost(35), get("/prices?type=1jour&age=30&date=2019-02-18")); }  // mondayF=1.0 → same as no date
    @Test void adult_nightPass_holidayMonday() throws Exception { assertEquals(cost(16), get("/prices?type=night&age=30&date=2019-02-18")); }  // mondayF=1.0 → same as no date
}
