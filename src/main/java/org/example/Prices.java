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
            int      liftPassCost = Integer.parseInt(req.queryParams("cost"));
            PassType liftPassType = PassType.from(req.queryParams("type"));

            try (PreparedStatement stmt = connection.prepareStatement(
                    "INSERT INTO base_price (type, cost) VALUES (?, ?) ON DUPLICATE KEY UPDATE cost = ?")) {
                stmt.setString(1, liftPassType.value);
                stmt.setInt(2, liftPassCost);
                stmt.setInt(3, liftPassCost);
                stmt.execute();
            }

            return "";
        });

        get("/prices", (req, res) -> {
            final Integer age = req.queryParams("age") != null ? Integer.valueOf(req.queryParams("age")) : null;

            PassType type      = PassType.from(req.queryParams("type"));
            int      baseCost  = repository.findBaseCost(type.value);
            boolean  isHoliday = isHoliday(req.queryParams("date"), repository.getHolidays());

            return "{ \"cost\": " + PricingCalculator.price(baseCost, age, type, req.queryParams("date"), isHoliday) + "}";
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

}