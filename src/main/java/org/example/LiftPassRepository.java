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

    void saveBaseCost(PassType type, int cost) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(
                "INSERT INTO base_price (type, cost) VALUES (?, ?) ON DUPLICATE KEY UPDATE cost = ?")) {
            stmt.setString(1, type.value);
            stmt.setInt(2, cost);
            stmt.setInt(3, cost);
            stmt.execute();
        }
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
