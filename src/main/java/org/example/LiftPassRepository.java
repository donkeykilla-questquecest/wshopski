package org.example;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

class LiftPassRepository {

    private final Connection connection;

    LiftPassRepository(Connection connection) {
        this.connection = connection;
    }

    int findBaseCost(String type) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(
                "SELECT cost FROM base_price WHERE type = ?")) {
            stmt.setString(1, type);
            try (ResultSet rs = stmt.executeQuery()) {
                rs.next();
                return rs.getInt("cost");
            }
        }
    }

    List<Date> getHolidays() throws SQLException {
        List<Date> holidays = new ArrayList<>();
        try (PreparedStatement stmt = connection.prepareStatement("SELECT * FROM holidays");
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                holidays.add(rs.getDate("holiday"));
            }
        }
        return holidays;
    }
}
