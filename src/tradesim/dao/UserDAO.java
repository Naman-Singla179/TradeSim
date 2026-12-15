package tradesim.dao;

import tradesim.config.DatabaseManager;
import tradesim.exceptions.DatabaseException;
import tradesim.models.User;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class UserDAO {

    public User findByUsername(String username) {
        if (username == null) return null;
        String sql = "SELECT user_id, username, password_hash, password_salt, cash_balance, reserved_cash, is_bot, created_at " +
                     "FROM users WHERE LOWER(username) = LOWER(?)";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username.trim());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapRow(rs);
                }
                return null;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to look up user by username: " + e.getMessage(), e);
        }
    }

    public User findById(String userId) {
        if (userId == null) return null;
        String sql = "SELECT user_id, username, password_hash, password_salt, cash_balance, reserved_cash, is_bot, created_at " +
                     "FROM users WHERE user_id = ?";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapRow(rs);
                }
                return null;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to look up user by ID: " + e.getMessage(), e);
        }
    }

    public List<User> loadAllUsers() {
        String sql = "SELECT user_id, username, password_hash, password_salt, cash_balance, reserved_cash, is_bot, created_at FROM users";
        List<User> list = new ArrayList<>();
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapRow(rs));
            }
            return list;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to load users: " + e.getMessage(), e);
        }
    }

    public void insertUser(User user) {
        String sql = "INSERT INTO users (user_id, username, password_hash, password_salt, cash_balance, reserved_cash, is_bot, created_at) " +
                     "VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, user.getUserId());
            ps.setString(2, user.getUsername());
            ps.setString(3, user.getPasswordHash());
            ps.setString(4, user.getPasswordSalt());
            ps.setDouble(5, user.getCashBalance());
            ps.setDouble(6, user.getReservedCash());
            ps.setInt(7, user.isBot() ? 1 : 0);
            ps.setLong(8, user.getCreatedAt());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DatabaseException("Failed to insert user: " + e.getMessage(), e);
        }
    }

    public void updateBalances(User user) {
        try (Connection conn = DatabaseManager.getConnection()) {
            updateBalances(conn, user);
        } catch (SQLException e) {
            throw new DatabaseException("Failed to update user balances: " + e.getMessage(), e);
        }
    }

    public void updateBalances(Connection conn, User user) throws SQLException {
        String sql = "UPDATE users SET cash_balance = ?, reserved_cash = ? WHERE user_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setDouble(1, user.getCashBalance());
            ps.setDouble(2, user.getReservedCash());
            ps.setString(3, user.getUserId());
            ps.executeUpdate();
        }
    }

    public int getMaxNumericUserId() {
        return DatabaseManager.getMaxNumericId("SELECT user_id FROM users", "USR-", 100, "max user ID");
    }

    private User mapRow(ResultSet rs) throws SQLException {
        return new User(
            rs.getString("user_id"),
            rs.getString("username"),
            rs.getString("password_hash"),
            rs.getString("password_salt"),
            rs.getDouble("cash_balance"),
            rs.getDouble("reserved_cash"),
            rs.getInt("is_bot") == 1,
            rs.getLong("created_at")
        );
    }
}
