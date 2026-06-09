package org.example;

/*
 * CHARACTERISATION SUITE — full permutation
 *
 * Seed  base_price: 1jour=35, night=19
 *       holidays:   2019-02-13(Wed) 2019-02-18(Mon) 2019-02-25(Mon) 2019-03-04(Mon)
 *
 * Test count breakdown
 *   dayPassFullPermutation  : 117 ages × 18 dates = 2 106
 *   nightPassFullPermutation: 117 ages × 10 dates = 1 170
 *   AgeBoundaries           :  10
 *   NegativePaths           :  14
 *   PutPrices               :   7
 *   ──────────────────────────────
 *   TOTAL                   : ≥ 3 307
 *
 * Ages swept: null, −5 … 110  (117 values)
 *
 * DAY PASS date scenarios (18 incl. null)
 *   Mon non-holiday  : 2019-02-11  2019-03-11  2019-04-01  2019-04-08  2019-04-15
 *   Mon holiday      : 2019-02-18  2019-02-25  2019-03-04
 *   non-Mon non-hol  : 2019-02-12(Tue) 2019-02-14(Thu) 2019-02-15(Fri)
 *                      2019-02-16(Sat) 2019-02-17(Sun) 2019-03-05(Tue)
 *                      2019-03-06(Wed) 2019-03-07(Thu)
 *   non-Mon holiday  : 2019-02-13(Wed)
 *   null             : (no date param)
 *
 * NIGHT PASS date scenarios (10 incl. null) — all must yield identical cost to no-date
 *   Mon non-holiday  : 2019-02-11  2019-04-01
 *   Mon holiday      : 2019-02-18  2019-02-25
 *   non-Mon non-hol  : 2019-02-12  2019-02-16  2019-03-06  2019-03-07
 *   non-Mon holiday  : 2019-02-13
 *   null             : (no date param)
 *
 * Expected-value rules (independent re-implementation)
 *   age < 6 (incl. negatives) → 0  (both types, fires before type branch)
 *   DAY (1jour, base 35)
 *     child  6–14  : ceil(35 × 0.70)         = 25   Monday reduction skipped
 *     adult  15–64 : ceil(35 × 1.00 × (1−r))        r=0.35 on Mon-non-hol, else 0
 *     null age     : same as adult
 *     senior >64   : ceil(35 × 0.75 × (1−r))
 *   NIGHT (night, base 19)
 *     null age     → 0  (null fails age>=6 check)
 *     6–64         → 19
 *     >64          → ceil(19 × 0.40) = 8
 *     date         → ignored entirely
 *
 * NEGATIVE PATHS
 *   type missing + adult        → 500  NPE at type.equals("night")
 *   type missing + infant       → {"cost":0}  age<6 fires first
 *   type="" + adult             → 500  empty ResultSet.getInt
 *   type="" + infant            → {"cost":0}
 *   type=unknown + adult        → 500  empty ResultSet.getInt
 *   type=unknown + infant       → {"cost":0}
 *   age=−1 (both types)         → {"cost":0}  −1 < 6 satisfies infant guard
 *   age=non-numeric             → 500  NumberFormatException
 *   date malformed              → 500  ParseException
 *   date="" (empty)             → 500  ParseException on ""
 *   date=2019-02-30 (lenient)   → rolls to 2019-03-02 Sat → no reduction
 */

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("Prices characterisation — full permutation suite")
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
        connection = DriverManager.getConnection(mysql.getJdbcUrl(), "root", "mysql");
        try (Statement stmt = connection.createStatement()) {
            stmt.execute("CREATE TABLE IF NOT EXISTS base_price (type VARCHAR(255) PRIMARY KEY, cost INT NOT NULL)");
            stmt.execute("CREATE TABLE IF NOT EXISTS holidays (holiday DATE NOT NULL)");
            stmt.execute("INSERT INTO base_price (type, cost) VALUES ('1jour', 35)");
            stmt.execute("INSERT INTO base_price (type, cost) VALUES ('night', 19)");
            stmt.execute("INSERT INTO holidays (holiday) VALUES ('2019-02-13')"); // Wed — only non-Monday holiday
            stmt.execute("INSERT INTO holidays (holiday) VALUES ('2019-02-18')"); // Mon holiday
            stmt.execute("INSERT INTO holidays (holiday) VALUES ('2019-02-25')"); // Mon holiday
            stmt.execute("INSERT INTO holidays (holiday) VALUES ('2019-03-04')"); // Mon holiday
        }
        startApp();
    }

    private void startApp() throws SQLException {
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
        if (connection != null) connection.close();
    }

    // ------------------------------------------------------------------
    // HTTP helpers
    // ------------------------------------------------------------------

    private HttpResponse<String> getResponse(String path) throws IOException, InterruptedException {
        return httpClient.send(
                HttpRequest.newBuilder().uri(URI.create("http://localhost:4567" + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String get(String path) throws IOException, InterruptedException {
        return getResponse(path).body();
    }

    private HttpResponse<String> putResponse(String path) throws IOException, InterruptedException {
        return httpClient.send(
                HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:4567" + path))
                        .PUT(HttpRequest.BodyPublishers.ofString(""))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String pricesUrl(String type, Integer age, String date) {
        StringBuilder sb = new StringBuilder("/prices?type=").append(type);
        if (age != null) sb.append("&age=").append(age);
        if (date != null) sb.append("&date=").append(date);
        return sb.toString();
    }

    private static String cost(int c) {
        return "{ \"cost\": " + c + "}";
    }

    // ------------------------------------------------------------------
    // Independent expected-value calculators
    // These re-implement the rules without touching production code.
    // Any divergence between calculator and server == a characterisation
    // boundary that must be recorded explicitly.
    // ------------------------------------------------------------------

    private static final Set<String> HOLIDAYS = Set.of(
            "2019-02-13", "2019-02-18", "2019-02-25", "2019-03-04");

    private static boolean isMonday(String date) {
        return LocalDate.parse(date).getDayOfWeek() == DayOfWeek.MONDAY;
    }

    /**
     * Day-pass (1jour, base=35) expected cost.
     * age null  → adult rate, reduction applies
     * age < 6   → 0  (short-circuit; date irrelevant)
     * age 6–14  → ceil(35×0.70); Monday reduction NOT applied to children
     * age 15–64 → ceil(35×(1−r))
     * age >64   → ceil(35×0.75×(1−r))
     * r = 0.35 only when date is a non-holiday Monday, else 0
     */
    private static int expectedDayPassCost(Integer age, String date) {
        if (age != null && age < 6) return 0;
        if (age != null && age < 15) return (int) Math.ceil(35 * 0.7);   // 25, no Monday reduction
        double ageFactor = (age != null && age > 64) ? 0.75 : 1.0;
        double r = (date != null && !HOLIDAYS.contains(date) && isMonday(date)) ? 0.35 : 0.0;
        return (int) Math.ceil(35 * ageFactor * (1 - r));
    }

    /**
     * Night-pass (night, base=19) expected cost.
     * age < 6 (incl. negatives) → 0  (short-circuit before type branch)
     * age null                  → 0  (null fails age>=6 check in night branch)
     * age 6–64                  → 19 (no child discount for night)
     * age >64                   → ceil(19×0.40) = 8
     * date                      → always ignored
     */
    private static int expectedNightPassCost(Integer age) {
        if (age != null && age < 6) return 0;
        if (age == null) return 0;
        if (age > 64) return (int) Math.ceil(19 * 0.4);   // 8
        return 19;
    }

    // ------------------------------------------------------------------
    // Test-data factories
    // ------------------------------------------------------------------

    /** null plus every integer from −5 to 110 (117 values total). */
    private static List<Integer> allAges() {
        List<Integer> ages = new ArrayList<>();
        ages.add(null);
        for (int a = -5; a <= 110; a++) ages.add(a);
        return ages;
    }

    private static final List<String> DAY_PASS_DATES = List.of(
            // Monday non-holidays
            "2019-02-11", "2019-03-11", "2019-04-01", "2019-04-08", "2019-04-15",
            // Monday holidays (cancels reduction)
            "2019-02-18", "2019-02-25", "2019-03-04",
            // Non-Monday non-holidays — one per remaining day-of-week
            "2019-02-12",  // Tuesday
            "2019-02-14",  // Thursday
            "2019-02-15",  // Friday
            "2019-02-16",  // Saturday
            "2019-02-17",  // Sunday
            "2019-03-05",  // Tuesday (different month)
            "2019-03-06",  // Wednesday
            "2019-03-07",  // Thursday (different month)
            // Non-Monday holiday
            "2019-02-13"   // Wednesday
    );

    private static final List<String> NIGHT_PASS_DATES = List.of(
            // All categories represented — result must equal no-date in every case
            "2019-02-11",  // Mon non-hol
            "2019-04-01",  // Mon non-hol (different month)
            "2019-02-18",  // Mon holiday
            "2019-02-25",  // Mon holiday (second)
            "2019-02-12",  // Tue non-hol
            "2019-02-16",  // Sat non-hol
            "2019-03-06",  // Wed non-hol
            "2019-03-07",  // Thu non-hol
            "2019-02-13"   // Wed holiday
    );

    /** 117 ages × 18 dates (null + 17) = 2 106 test cases. */
    static Stream<Arguments> dayPassPermutations() {
        List<Arguments> rows = new ArrayList<>();
        for (Integer age : allAges()) {
            rows.add(Arguments.of(age, null, expectedDayPassCost(age, null)));
            for (String date : DAY_PASS_DATES) {
                rows.add(Arguments.of(age, date, expectedDayPassCost(age, date)));
            }
        }
        return rows.stream();
    }

    /** 117 ages × 10 dates (null + 9) = 1 170 test cases. */
    static Stream<Arguments> nightPassPermutations() {
        List<Arguments> rows = new ArrayList<>();
        for (Integer age : allAges()) {
            rows.add(Arguments.of(age, null, expectedNightPassCost(age)));
            for (String date : NIGHT_PASS_DATES) {
                rows.add(Arguments.of(age, date, expectedNightPassCost(age)));
            }
        }
        return rows.stream();
    }

    // ==================================================================
    // MAIN PERMUTATION TESTS
    // ==================================================================

    @ParameterizedTest(name = "[1jour] age={0} date={1} → cost={2}")
    @MethodSource("dayPassPermutations")
    void dayPassFullPermutation(Integer age, String date, int expected) throws Exception {
        assertEquals(cost(expected), get(pricesUrl("1jour", age, date)));
    }

    @ParameterizedTest(name = "[night] age={0} date={1} → cost={2}")
    @MethodSource("nightPassPermutations")
    void nightPassFullPermutation(Integer age, String date, int expected) throws Exception {
        assertEquals(cost(expected), get(pricesUrl("night", age, date)));
    }

    // ==================================================================
    // AGE BOUNDARY TRANSITIONS — adjacent pairs at every cutoff
    // ==================================================================

    @Nested
    @DisplayName("Age boundary transitions")
    class AgeBoundaries {

        @Test @DisplayName("1jour  5(infant,0) → 6(child,25)")
        void dayPass_infantToChild() throws Exception {
            assertEquals(cost(0),  get(pricesUrl("1jour", 5,  null)));
            assertEquals(cost(25), get(pricesUrl("1jour", 6,  null)));
        }

        @Test @DisplayName("1jour 14(child,25) → 15(adult,35)")
        void dayPass_childToAdult() throws Exception {
            assertEquals(cost(25), get(pricesUrl("1jour", 14, null)));
            assertEquals(cost(35), get(pricesUrl("1jour", 15, null)));
        }

        @Test @DisplayName("1jour 64(adult,35) → 65(senior,27)")
        void dayPass_adultToSenior() throws Exception {
            assertEquals(cost(35), get(pricesUrl("1jour", 64, null)));
            assertEquals(cost(27), get(pricesUrl("1jour", 65, null)));
        }

        @Test @DisplayName("1jour Monday: 14(child,25 no-reduction) → 15(adult,23 with-reduction)")
        void dayPass_childVsAdult_monday() throws Exception {
            assertEquals(cost(25), get(pricesUrl("1jour", 14, "2019-02-11")));
            assertEquals(cost(23), get(pricesUrl("1jour", 15, "2019-02-11")));
        }

        @Test @DisplayName("1jour Monday: 64(adult,23) → 65(senior,18)")
        void dayPass_adultVsSenior_monday() throws Exception {
            assertEquals(cost(23), get(pricesUrl("1jour", 64, "2019-02-11")));
            assertEquals(cost(18), get(pricesUrl("1jour", 65, "2019-02-11")));
        }

        @Test @DisplayName("night  5(infant,0) → 6(regular,19)")
        void nightPass_infantToRegular() throws Exception {
            assertEquals(cost(0),  get(pricesUrl("night", 5,  null)));
            assertEquals(cost(19), get(pricesUrl("night", 6,  null)));
        }

        @Test @DisplayName("night 14(regular,19) — no child discount for night")
        void nightPass_childAgeStillFullPrice() throws Exception {
            assertEquals(cost(19), get(pricesUrl("night", 14, null)));
        }

        @Test @DisplayName("night 64(regular,19) → 65(senior,8)")
        void nightPass_regularToSenior() throws Exception {
            assertEquals(cost(19), get(pricesUrl("night", 64, null)));
            assertEquals(cost(8),  get(pricesUrl("night", 65, null)));
        }

        @Test @DisplayName("night null-age → 0  (null fails age>=6, distinct from age=6)")
        void nightPass_nullAgeVsAge6() throws Exception {
            assertEquals(cost(0),  get("/prices?type=night"));
            assertEquals(cost(19), get("/prices?type=night&age=6"));
        }

        @Test @DisplayName("1jour null-age → adult price  (distinct from age=6 child price)")
        void dayPass_nullAgeVsAge6() throws Exception {
            assertEquals(cost(35), get("/prices?type=1jour"));
            assertEquals(cost(25), get("/prices?type=1jour&age=6"));
        }
    }

    // ==================================================================
    // NEGATIVE PATHS — invalid / missing / edge inputs
    // ==================================================================

    @Nested
    @DisplayName("Negative paths")
    class NegativePaths {

        @Test @DisplayName("type missing, adult age → 500  (NPE: null.equals(\"night\"))")
        void missingType_adultAge_serverError() throws Exception {
            assertEquals(500, getResponse("/prices?age=25").statusCode());
        }

        @Test @DisplayName("type missing, infant age → free  (age<6 fires before line 60)")
        void missingType_infantAge_free() throws Exception {
            assertEquals(cost(0), get("/prices?age=5"));
        }

        @Test @DisplayName("type=\"\" empty, adult age → 500  (empty ResultSet.getInt)")
        void emptyType_adultAge_serverError() throws Exception {
            assertEquals(500, getResponse("/prices?type=&age=25").statusCode());
        }

        @Test @DisplayName("type=\"\" empty, infant age → free  (age<6 early return)")
        void emptyType_infantAge_free() throws Exception {
            assertEquals(cost(0), get("/prices?type=&age=5"));
        }

        @Test @DisplayName("type=unknown, adult age → 500  (empty ResultSet.getInt)")
        void unknownType_adultAge_serverError() throws Exception {
            assertEquals(500, getResponse("/prices?type=unknown&age=25").statusCode());
        }

        @Test @DisplayName("type=unknown, infant age → free  (age<6 early return before result read)")
        void unknownType_infantAge_free() throws Exception {
            assertEquals(cost(0), get("/prices?type=unknown&age=5"));
        }

        @Test @DisplayName("age=−1 → free for both types  (−1 < 6 satisfies infant guard)")
        void negativeAge_treatedAsInfant() throws Exception {
            assertEquals(cost(0), get("/prices?type=1jour&age=-1"));
            assertEquals(cost(0), get("/prices?type=night&age=-1"));
        }

        @Test @DisplayName("non-numeric age → 500  (NumberFormatException)")
        void nonNumericAge_serverError() throws Exception {
            assertEquals(500, getResponse("/prices?type=1jour&age=abc").statusCode());
            assertEquals(500, getResponse("/prices?type=night&age=abc").statusCode());
        }

        @Test @DisplayName("malformed date string → 500  (SimpleDateFormat ParseException)")
        void malformedDate_serverError() throws Exception {
            assertEquals(500, getResponse("/prices?type=1jour&age=25&date=not-a-date").statusCode());
        }

        @Test @DisplayName("empty date param → 500  (parse of \"\" throws ParseException)")
        void emptyDate_serverError() throws Exception {
            assertEquals(500, getResponse("/prices?type=1jour&age=25&date=").statusCode());
        }

        @Test @DisplayName("out-of-range date 2019-02-30 → lenient roll to 2019-03-02 (Sat) → no reduction")
        void outOfRangeDate_lenientRoll() throws Exception {
            // SimpleDateFormat lenient=true by default: Feb 30 2019 → March 2 2019 (Saturday)
            assertEquals(cost(35), get("/prices?type=1jour&age=25&date=2019-02-30"));
        }

        @Test @DisplayName("no params at all → 500  (type=null → NPE)")
        void noParams_serverError() throws Exception {
            assertEquals(500, getResponse("/prices").statusCode());
        }

        @Test @DisplayName("only type param, 1jour → full adult price  (null age = adult)")
        void onlyType_dayPass_fullPrice() throws Exception {
            assertEquals(cost(35), get("/prices?type=1jour"));
        }

        @Test @DisplayName("only type param, night → 0  (null age fails age>=6)")
        void onlyType_nightPass_free() throws Exception {
            assertEquals(cost(0), get("/prices?type=night"));
        }
    }

    // ==================================================================
    // PUT /prices — update base price
    // ==================================================================

    @Nested
    @DisplayName("PUT /prices")
    class PutPrices {

        @AfterEach
        void restoreOriginalPrices() throws Exception {
            putResponse("/prices?type=1jour&cost=35");
            putResponse("/prices?type=night&cost=19");
        }

        @Test @DisplayName("update existing type — reflected in subsequent GET")
        void updateExistingType() throws Exception {
            putResponse("/prices?type=1jour&cost=40");
            assertEquals(cost(40), get("/prices?type=1jour&age=40"));
        }

        @Test @DisplayName("insert new type — retrievable via GET")
        void insertNewType() throws Exception {
            putResponse("/prices?type=vip&cost=100");
            assertEquals(cost(100), get("/prices?type=vip&age=40"));
        }

        @Test @DisplayName("zero cost stored and returned as-is")
        void zeroCost() throws Exception {
            putResponse("/prices?type=1jour&cost=0");
            assertEquals(cost(0), get("/prices?type=1jour&age=40"));
        }

        @Test @DisplayName("negative cost stored as-is  (no server-side validation)")
        void negativeCost_storedAsIs() throws Exception {
            putResponse("/prices?type=1jour&cost=-10");
            // adult: ceil(−10 × 1.0 × 1.0) = −10
            assertEquals(cost(-10), get("/prices?type=1jour&age=40"));
        }

        @Test @DisplayName("missing cost param → 500  (parseInt(null) throws NFE)")
        void missingCostParam_serverError() throws Exception {
            assertEquals(500, putResponse("/prices?type=1jour").statusCode());
        }

        @Test @DisplayName("missing type param → 500  (null PRIMARY KEY rejected by MySQL)")
        void missingTypeParam_serverError() throws Exception {
            assertEquals(500, putResponse("/prices?cost=50").statusCode());
        }

        @Test @DisplayName("on-duplicate-key update — idempotent second PUT")
        void updateIsDuplicate_idempotent() throws Exception {
            putResponse("/prices?type=1jour&cost=40");
            putResponse("/prices?type=1jour&cost=40");
            assertEquals(cost(40), get("/prices?type=1jour&age=40"));
        }
    }
}
