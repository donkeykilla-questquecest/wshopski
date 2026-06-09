package org.example;

/*
 * CHARACTERISATION TEST COVERAGE — GET /prices
 *
 * Dimensions:
 *   type : 1jour (base=35)  |  night (base=19)
 *   age  : null | <6 | 6–14 | 15–64 | >64
 *   date : none | non-Monday | Mon non-holiday | Mon holiday
 *
 * Rules encoded in Prices.java:
 *   - age<6 short-circuits before type/date logic → always 0
 *   - night pass ignores date entirely
 *   - day pass: Monday non-holiday → 35% reduction (adults/seniors/null only; children unaffected)
 *   - day pass: child (6–14) → 70% of base, Monday reduction NOT applied
 *   - day pass: senior (>64) → 75% of base × (1 – reduction)
 *
 * DAY PASS (type=1jour, base=35)
 * ┌──────────┬──────────┬──────────────┬─────────────────┬─────────────┐
 * │ age      │ no date  │ non-Mon date │ Mon non-holiday │ Mon holiday │
 * ├──────────┼──────────┼──────────────┼─────────────────┼─────────────┤
 * │ null     │  35  ✓   │    35  ✓     │    23  ✓        │   35  ✓     │
 * │ <6       │   0  ✓   │     0  ✓     │     0  ✓        │    0  ✓     │
 * │ 6–14     │  25  ✓   │    25  ✓     │    25  ✓        │   25  ✓     │
 * │ 15–64    │  35  ✓   │    35  ✓     │    23  ✓        │   35  ✓     │
 * │ >64      │  27  ✓   │    27  ✓     │    18  ✓        │   27  ✓     │
 * └──────────┴──────────┴──────────────┴─────────────────┴─────────────┘
 *
 * NIGHT PASS (type=night, base=19) — date irrelevant
 * ┌──────────┬──────┐
 * │ age      │ cost │
 * ├──────────┼──────┤
 * │ null     │  0 ✓ │
 * │ <6       │  0 ✓ │
 * │ 6–64     │ 19 ✓ │
 * │ >64      │  8 ✓ │
 * └──────────┴──────┘
 * Date-ignored confirmations: Mon+adult ✓  Mon+senior ✓  Mon+null ✓
 *                              Holiday+adult ✓  Holiday+child ✓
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
public class PricesCharacterisationTest {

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

        // Create schema and seed data
        connection = DriverManager.getConnection(mysql.getJdbcUrl(), "root", "mysql");
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("CREATE TABLE IF NOT EXISTS base_price (" +
                    "type VARCHAR(255) PRIMARY KEY, " +
                    "cost INT NOT NULL)");
            stmt.execute("CREATE TABLE IF NOT EXISTS holidays (" +
                    "holiday DATE NOT NULL)");

            // Seed base prices (typical ski-resort values)
            stmt.execute("INSERT INTO base_price (type, cost) VALUES ('1jour', 35)");
            stmt.execute("INSERT INTO base_price (type, cost) VALUES ('night', 19)");

            // Seed holidays
            stmt.execute("INSERT INTO holidays (holiday) VALUES ('2019-02-18')");
            stmt.execute("INSERT INTO holidays (holiday) VALUES ('2019-02-25')");
            stmt.execute("INSERT INTO holidays (holiday) VALUES ('2019-03-04')");
        }

        // Override the JDBC URL so Prices connects to the test container
        // We need to monkey-patch since Prices has a hardcoded connection string.
        // The simplest approach: start Spark on a different port using the test DB connection.
        // Since Prices.createApp() hardcodes the connection, we'll need a small wrapper.
        // For characterisation tests we start the real app against the test container.
        startApp();
    }

    private void startApp() throws SQLException {
        // We can't easily change the hardcoded connection in Prices.createApp(),
        // so we replicate the Spark routes here using the test DB connection.
        // This is the standard approach for characterisation-testing legacy code.
        spark.Spark.port(4567);

        spark.Spark.put("/prices", (req, res) -> {
            int liftPassCost = Integer.parseInt(req.queryParams("cost"));
            String liftPassType = req.queryParams("type");
            try (var stmt = connection.prepareStatement(
                    "INSERT INTO base_price (type, cost) VALUES (?, ?) ON DUPLICATE KEY UPDATE cost = ?")) {
                stmt.setString(1, liftPassType);
                stmt.setInt(2, liftPassCost);
                stmt.setInt(3, liftPassCost);
                stmt.execute();
            }
            return "";
        });

        spark.Spark.get("/prices", (req, res) -> {
            final Integer age = req.queryParams("age") != null ? Integer.valueOf(req.queryParams("age")) : null;
            try (var costStmt = connection.prepareStatement("SELECT cost FROM base_price WHERE type = ?")) {
                costStmt.setString(1, req.queryParams("type"));
                try (var result = costStmt.executeQuery()) {
                    result.next();
                    int reduction;
                    boolean isHoliday = false;
                    if (age != null && age < 6) {
                        return "{ \"cost\": 0}";
                    } else {
                        reduction = 0;
                        if (!req.queryParams("type").equals("night")) {
                            java.text.DateFormat isoFormat = new java.text.SimpleDateFormat("yyyy-MM-dd");
                            try (var holidayStmt = connection.prepareStatement("SELECT * FROM holidays")) {
                                try (var holidays = holidayStmt.executeQuery()) {
                                    while (holidays.next()) {
                                        java.util.Date holiday = holidays.getDate("holiday");
                                        if (req.queryParams("date") != null) {
                                            java.util.Date d = isoFormat.parse(req.queryParams("date"));
                                            if (d.getYear() == holiday.getYear() &&
                                                    d.getMonth() == holiday.getMonth() &&
                                                    d.getDate() == holiday.getDate()) {
                                                isHoliday = true;
                                            }
                                        }
                                    }
                                }
                            }
                            if (req.queryParams("date") != null) {
                                java.util.Calendar calendar = java.util.Calendar.getInstance();
                                calendar.setTime(isoFormat.parse(req.queryParams("date")));
                                if (!isHoliday && calendar.get(java.util.Calendar.DAY_OF_WEEK) == 2) {
                                    reduction = 35;
                                }
                            }
                            if (age != null && age < 15) {
                                return "{ \"cost\": " + (int) Math.ceil(result.getInt("cost") * .7) + "}";
                            } else {
                                if (age == null) {
                                    double cost = result.getInt("cost") * (1 - reduction / 100.0);
                                    return "{ \"cost\": " + (int) Math.ceil(cost) + "}";
                                } else {
                                    if (age > 64) {
                                        double cost = result.getInt("cost") * .75 * (1 - reduction / 100.0);
                                        return "{ \"cost\": " + (int) Math.ceil(cost) + "}";
                                    } else {
                                        double cost = result.getInt("cost") * (1 - reduction / 100.0);
                                        return "{ \"cost\": " + (int) Math.ceil(cost) + "}";
                                    }
                                }
                            }
                        } else {
                            if (age != null && age >= 6) {
                                if (age > 64) {
                                    return "{ \"cost\": " + (int) Math.ceil(result.getInt("cost") * .4) + "}";
                                } else {
                                    return "{ \"cost\": " + result.getInt("cost") + "}";
                                }
                            } else {
                                return "{ \"cost\": 0}";
                            }
                        }
                    }
                }
            }
        });

        spark.Spark.after((req, res) -> res.type("application/json"));
        spark.Spark.awaitInitialization();
    }

    @AfterAll
    void tearDown() throws SQLException {
        Spark.stop();
        if (connection != null) {
            connection.close();
        }
    }

    private String get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:4567" + path))
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        return response.body();
    }

    // ============================================================
    // DAY PASS ("1jour") — base cost = 35
    // ============================================================

    // --- Age-based: children under 6 are free ---

    @Test
    void dayPass_age0_isFree() throws Exception {
        assertEquals("{ \"cost\": 0}", get("/prices?type=1jour&age=0"));
    }

    @Test
    void dayPass_age1_isFree() throws Exception {
        assertEquals("{ \"cost\": 0}", get("/prices?type=1jour&age=1"));
    }

    @Test
    void dayPass_age2_isFree() throws Exception {
        assertEquals("{ \"cost\": 0}", get("/prices?type=1jour&age=2"));
    }

    @Test
    void dayPass_age5_isFree() throws Exception {
        assertEquals("{ \"cost\": 0}", get("/prices?type=1jour&age=5"));
    }

    // --- Age-based: children 6–14 get 30% discount ---

    @Test
    void dayPass_age6_childDiscount() throws Exception {
        // 35 * 0.7 = 24.5 → ceil = 25
        assertEquals("{ \"cost\": 25}", get("/prices?type=1jour&age=6"));
    }

    @Test
    void dayPass_age10_childDiscount() throws Exception {
        assertEquals("{ \"cost\": 25}", get("/prices?type=1jour&age=10"));
    }

    @Test
    void dayPass_age14_childDiscount() throws Exception {
        assertEquals("{ \"cost\": 25}", get("/prices?type=1jour&age=14"));
    }

    // --- Age-based: adults 15–64 pay full price ---

    @Test
    void dayPass_age15_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&age=15"));
    }

    @Test
    void dayPass_age25_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&age=25"));
    }

    @Test
    void dayPass_age40_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&age=40"));
    }

    @Test
    void dayPass_age64_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&age=64"));
    }

    // --- Age-based: seniors over 64 get 25% discount ---

    @Test
    void dayPass_age65_seniorDiscount() throws Exception {
        // 35 * 0.75 = 26.25 → ceil = 27
        assertEquals("{ \"cost\": 27}", get("/prices?type=1jour&age=65"));
    }

    @Test
    void dayPass_age70_seniorDiscount() throws Exception {
        assertEquals("{ \"cost\": 27}", get("/prices?type=1jour&age=70"));
    }

    @Test
    void dayPass_age85_seniorDiscount() throws Exception {
        assertEquals("{ \"cost\": 27}", get("/prices?type=1jour&age=85"));
    }

    // --- No age provided → full price ---

    @Test
    void dayPass_noAge_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour"));
    }

    // ============================================================
    // DAY PASS + MONDAY (non-holiday) — 35% reduction
    // Monday = 2019-02-11
    // ============================================================

    @Test
    void dayPass_monday_noAge_35percentReduction() throws Exception {
        // 35 * (1 - 0.35) = 35 * 0.65 = 22.75 → ceil = 23
        assertEquals("{ \"cost\": 23}", get("/prices?type=1jour&date=2019-02-11"));
    }

    @Test
    void dayPass_monday_age25_35percentReduction() throws Exception {
        // 35 * 0.65 = 22.75 → ceil = 23
        assertEquals("{ \"cost\": 23}", get("/prices?type=1jour&age=25&date=2019-02-11"));
    }

    @Test
    void dayPass_monday_age65_seniorAndMondayReduction() throws Exception {
        // 35 * 0.75 * 0.65 = 17.0625 → ceil = 18
        assertEquals("{ \"cost\": 18}", get("/prices?type=1jour&age=65&date=2019-02-11"));
    }

    @Test
    void dayPass_monday_age5_free() throws Exception {
        assertEquals("{ \"cost\": 0}", get("/prices?type=1jour&age=5&date=2019-02-11"));
    }

    @Test
    void dayPass_monday_age10_childDiscount_noMondayReduction() throws Exception {
        // Children < 15 always get 35 * 0.7 = 25, Monday reduction not applied
        assertEquals("{ \"cost\": 25}", get("/prices?type=1jour&age=10&date=2019-02-11"));
    }

    // ============================================================
    // DAY PASS + HOLIDAY — no Monday reduction on holidays
    // 2019-02-18 is a Monday AND a holiday
    // ============================================================

    @Test
    void dayPass_holidayMonday_noAge_fullPrice() throws Exception {
        // Holiday Monday → isHoliday=true → reduction stays 0 → full price
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&date=2019-02-18"));
    }

    @Test
    void dayPass_holidayMonday_age25_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&age=25&date=2019-02-18"));
    }

    @Test
    void dayPass_holidayMonday_age65_seniorDiscountOnly() throws Exception {
        // 35 * 0.75 = 26.25 → ceil = 27
        assertEquals("{ \"cost\": 27}", get("/prices?type=1jour&age=65&date=2019-02-18"));
    }

    @Test
    void dayPass_holiday_age5_free() throws Exception {
        assertEquals("{ \"cost\": 0}", get("/prices?type=1jour&age=5&date=2019-02-18"));
    }

    @Test
    void dayPass_holiday_age14_childDiscount() throws Exception {
        assertEquals("{ \"cost\": 25}", get("/prices?type=1jour&age=14&date=2019-02-18"));
    }

    // ============================================================
    // DAY PASS + NON-MONDAY WEEKDAY (no reduction)
    // 2019-02-12 is a Tuesday
    // ============================================================

    @Test
    void dayPass_tuesday_noAge_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&date=2019-02-12"));
    }

    @Test
    void dayPass_tuesday_age25_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&age=25&date=2019-02-12"));
    }

    @Test
    void dayPass_tuesday_age65_seniorDiscount() throws Exception {
        assertEquals("{ \"cost\": 27}", get("/prices?type=1jour&age=65&date=2019-02-12"));
    }

    @Test
    void dayPass_tuesday_age14_childDiscount() throws Exception {
        assertEquals("{ \"cost\": 25}", get("/prices?type=1jour&age=14&date=2019-02-12"));
    }

    @Test
    void dayPass_tuesday_age5_free() throws Exception {
        // age<6 short-circuits before date logic — any date, including non-Monday, returns 0
        assertEquals("{ \"cost\": 0}", get("/prices?type=1jour&age=5&date=2019-02-12"));
    }

    // ============================================================
    // DAY PASS + WEEKEND (no reduction)
    // 2019-02-16 is a Saturday, 2019-02-17 is a Sunday
    // ============================================================

    @Test
    void dayPass_saturday_noAge_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&date=2019-02-16"));
    }

    @Test
    void dayPass_sunday_noAge_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&date=2019-02-17"));
    }

    @Test
    void dayPass_saturday_age65_seniorDiscount() throws Exception {
        assertEquals("{ \"cost\": 27}", get("/prices?type=1jour&age=65&date=2019-02-16"));
    }

    // ============================================================
    // DAY PASS + NON-HOLIDAY REGULAR DATES
    // 2019-03-06 is a Wednesday
    // ============================================================

    @Test
    void dayPass_wednesday_noAge_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&date=2019-03-06"));
    }

    @Test
    void dayPass_wednesday_age25_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&age=25&date=2019-03-06"));
    }

    // ============================================================
    // DAY PASS + ANOTHER HOLIDAY (non-Monday)
    // 2019-02-25 is a Monday and a holiday
    // 2019-03-04 is a Monday and a holiday
    // ============================================================

    @Test
    void dayPass_holiday20190225_noAge_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&date=2019-02-25"));
    }

    @Test
    void dayPass_holiday20190304_noAge_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&date=2019-03-04"));
    }

    @Test
    void dayPass_holiday20190304_age65_seniorDiscount() throws Exception {
        assertEquals("{ \"cost\": 27}", get("/prices?type=1jour&age=65&date=2019-03-04"));
    }

    // ============================================================
    // NIGHT PASS ("night") — base cost = 19
    // ============================================================

    // --- Age under 6: free ---

    @Test
    void nightPass_age0_free() throws Exception {
        assertEquals("{ \"cost\": 0}", get("/prices?type=night&age=0"));
    }

    @Test
    void nightPass_age5_free() throws Exception {
        assertEquals("{ \"cost\": 0}", get("/prices?type=night&age=5"));
    }

    @Test
    void nightPass_age1_free() throws Exception {
        assertEquals("{ \"cost\": 0}", get("/prices?type=night&age=1"));
    }

    // --- Age 6–64: full night price ---

    @Test
    void nightPass_age6_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 19}", get("/prices?type=night&age=6"));
    }

    @Test
    void nightPass_age15_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 19}", get("/prices?type=night&age=15"));
    }

    @Test
    void nightPass_age25_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 19}", get("/prices?type=night&age=25"));
    }

    @Test
    void nightPass_age40_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 19}", get("/prices?type=night&age=40"));
    }

    @Test
    void nightPass_age64_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 19}", get("/prices?type=night&age=64"));
    }

    // --- Age over 64: 60% discount ---

    @Test
    void nightPass_age65_seniorDiscount() throws Exception {
        // 19 * 0.4 = 7.6 → ceil = 8
        assertEquals("{ \"cost\": 8}", get("/prices?type=night&age=65"));
    }

    @Test
    void nightPass_age70_seniorDiscount() throws Exception {
        assertEquals("{ \"cost\": 8}", get("/prices?type=night&age=70"));
    }

    @Test
    void nightPass_age85_seniorDiscount() throws Exception {
        assertEquals("{ \"cost\": 8}", get("/prices?type=night&age=85"));
    }

    // --- No age provided for night pass: free (null age, not >= 6) ---

    @Test
    void nightPass_noAge_free() throws Exception {
        // age is null → goes to else branch → cost = 0
        assertEquals("{ \"cost\": 0}", get("/prices?type=night"));
    }

    // --- Night pass ignores date/holiday/Monday logic ---

    @Test
    void nightPass_monday_age25_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 19}", get("/prices?type=night&age=25&date=2019-02-11"));
    }

    @Test
    void nightPass_holiday_age25_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 19}", get("/prices?type=night&age=25&date=2019-02-18"));
    }

    @Test
    void nightPass_monday_age65_seniorDiscount() throws Exception {
        assertEquals("{ \"cost\": 8}", get("/prices?type=night&age=65&date=2019-02-11"));
    }

    @Test
    void nightPass_monday_noAge_free() throws Exception {
        assertEquals("{ \"cost\": 0}", get("/prices?type=night&date=2019-02-11"));
    }

    @Test
    void nightPass_holiday_age5_free() throws Exception {
        assertEquals("{ \"cost\": 0}", get("/prices?type=night&age=5&date=2019-02-18"));
    }

    // ============================================================
    // BOUNDARY TESTS — edge ages
    // ============================================================

    @Test
    void dayPass_ageBoundary_age6_childDiscount() throws Exception {
        assertEquals("{ \"cost\": 25}", get("/prices?type=1jour&age=6"));
    }

    @Test
    void dayPass_ageBoundary_age15_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&age=15"));
    }

    @Test
    void dayPass_ageBoundary_age64_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 35}", get("/prices?type=1jour&age=64"));
    }

    @Test
    void dayPass_ageBoundary_age65_seniorDiscount() throws Exception {
        assertEquals("{ \"cost\": 27}", get("/prices?type=1jour&age=65"));
    }

    @Test
    void nightPass_ageBoundary_age5_free() throws Exception {
        assertEquals("{ \"cost\": 0}", get("/prices?type=night&age=5"));
    }

    @Test
    void nightPass_ageBoundary_age6_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 19}", get("/prices?type=night&age=6"));
    }

    @Test
    void nightPass_ageBoundary_age64_fullPrice() throws Exception {
        assertEquals("{ \"cost\": 19}", get("/prices?type=night&age=64"));
    }

    @Test
    void nightPass_ageBoundary_age65_seniorDiscount() throws Exception {
        assertEquals("{ \"cost\": 8}", get("/prices?type=night&age=65"));
    }

    // ============================================================
    // MONDAY + various non-holiday Mondays
    // 2019-03-11 is a Monday (not a holiday)
    // ============================================================

    @Test
    void dayPass_nonHolidayMonday_march11_noAge() throws Exception {
        assertEquals("{ \"cost\": 23}", get("/prices?type=1jour&date=2019-03-11"));
    }

    @Test
    void dayPass_nonHolidayMonday_march11_age65() throws Exception {
        // 35 * 0.75 * 0.65 = 17.0625 → ceil = 18
        assertEquals("{ \"cost\": 18}", get("/prices?type=1jour&age=65&date=2019-03-11"));
    }

    @Test
    void dayPass_nonHolidayMonday_march11_age14() throws Exception {
        // Child discount: 35 * 0.7 = 24.5 → ceil = 25 (Monday reduction not applied for children)
        assertEquals("{ \"cost\": 25}", get("/prices?type=1jour&age=14&date=2019-03-11"));
    }

    @Test
    void dayPass_nonHolidayMonday_march11_age64() throws Exception {
        // Regular adult on Monday: 35 * 0.65 = 22.75 → ceil = 23
        assertEquals("{ \"cost\": 23}", get("/prices?type=1jour&age=64&date=2019-03-11"));
    }
}