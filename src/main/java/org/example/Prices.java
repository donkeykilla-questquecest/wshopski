package org.example;

import static spark.Spark.after;
import static spark.Spark.get;
import static spark.Spark.port;
import static spark.Spark.put;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

public class Prices {

    public static Connection createApp() throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:mysql://localhost:3306/lift_pass", "root", "mysql");
        createApp(connection, 4567);
        return connection;
    }

    public static void createApp(Connection connection, int port) throws SQLException {
        LiftPassRepository repository = new LiftPassRepository(connection);
        port(port);

        put("/prices", (req, res) -> {
            int liftPassCost = Integer.parseInt(req.queryParams("cost"));
            String liftPassType = req.queryParams("type");

            try (PreparedStatement stmt = connection.prepareStatement( //
                    "INSERT INTO base_price (type, cost) VALUES (?, ?) " + //
                            "ON DUPLICATE KEY UPDATE cost = ?")) {
                stmt.setString(1, liftPassType);
                stmt.setInt(2, liftPassCost);
                stmt.setInt(3, liftPassCost);
                stmt.execute();
            }

            return "";
        });

        get("/prices", (req, res) -> {
            final Integer age = req.queryParams("age") != null ? Integer.valueOf(req.queryParams("age")) : null;

            int baseCost = fetchBaseCost(connection, req.queryParams("type"));

                    double mondayF = 1.0;
                    boolean isHoliday = isHoliday(req.queryParams("date"), repository.getHolidays());

                    double ageF;
                    if (age != null && age < 6)        ageF = 0.00;
                    else if (age != null && age < 15)  ageF = 0.70;
                    else if (age != null && age > 64)  ageF = 0.75;
                    else                               ageF = 1.00;

                    double nightF = req.queryParams("type").equals("night") ? 0.80 : 1.00;

                    SimpleDateFormat isoFormat = new SimpleDateFormat("yyyy-MM-dd");

                    if (req.queryParams("date") != null) {
                        Calendar calendar = Calendar.getInstance();
                        calendar.setTime(isoFormat.parse(req.queryParams("date")));
                        if (!isHoliday && calendar.get(Calendar.DAY_OF_WEEK) == 2) {
                            mondayF = 0.65;
                        }
                    }

                    return "{ \"cost\": " + (int) Math.ceil(baseCost * ageF * nightF * mondayF) + "}";
        });

        after((req, res) -> {
            res.type("application/json");
        });
    }

    private static boolean isHoliday(String date, List<Date> holidays) throws ParseException {
        if (date == null) return false;
        Date d = new SimpleDateFormat("yyyy-MM-dd").parse(date);
        for (Date holiday : holidays) {
            if (d.getYear() == holiday.getYear()
                    && d.getMonth() == holiday.getMonth()
                    && d.getDate() == holiday.getDate()) {
                return true;
            }
        }
        return false;
    }

    private static int fetchBaseCost(Connection connection, String type) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(
                "SELECT cost FROM base_price WHERE type = ?")) {
            stmt.setString(1, type);
            try (ResultSet rs = stmt.executeQuery()) {
                rs.next();
                return rs.getInt("cost");
            }
        }
    }

}