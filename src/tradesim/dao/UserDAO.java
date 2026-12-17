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

/**
 * Handles all MySQL database operations (CRUD) for the "users" table.
 */
public class UserDAO {

    /**
     * Finds a user by username (case-insensitive). Returns null if not found.
     */
    public User findByUsername(String username) {
        if (username == null) {
            return null;
        }

        String sql = "SELECT user_id, username, password_hash, password_salt, " +
                     "cash_balance, reserved_cash, is_bot, created_at " +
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

    /**
     * Finds a user by primary key user_id. Returns null if not found.
     */
    public User findById(String userId) {
        if (userId == null) {
            return null;
        }

        String sql = "SELECT user_id, username, password_hash, password_salt, " +
                     "cash_balance, reserved_cash, is_bot, created_at " +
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

    /**
     * Loads all registered users (human traders and bots) from the database.
     */
    public List<User> loadAllUsers() {
        String sql = "SELECT user_id, username, password_hash, password_salt, " +
                     "cash_balance, reserved_cash, is_bot, created_at FROM users";
        List<User> users = new ArrayList<>();

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            while (rs.next()) {
                User user = mapRow(rs);
                users.add(user);
            }
            return users;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to load users: " + e.getMessage(), e);
        }
    }

    /**
     * Inserts a new user record into the "users" table.
     */
    public void insertUser(User user) {
        String sql = "INSERT INTO users (user_id, username, password_hash, password_salt, " +
                     "cash_balance, reserved_cash, is_bot, created_at) " +
                     "VALUES (?, ?, ?, ?, ?, ?, ?, ?)";

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, user.getUserId());
            ps.setString(2, user.getUsername());
            ps.setString(3, user.getPasswordHash());
            ps.setString(4, user.getPasswordSalt());
            ps.setDouble(5, user.getCashBalance());
            ps.setDouble(6, user.getReservedCash());

            // Store boolean isBot as 1 (true) or 0 (false) in TINYINT(1) column.
            if (user.isBot()) {
                ps.setInt(7, 1);
            } else {
                ps.setInt(7, 0);
            }

            ps.setLong(8, user.getCreatedAt());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DatabaseException("Failed to insert user: " + e.getMessage(), e);
        }
    }

    /**
     * Updates a user's cash_balance and reserved_cash using a new database connection.
     */
    public void updateBalances(User user) {
        try (Connection conn = DatabaseManager.getConnection()) {
            updateBalances(conn, user);
        } catch (SQLException e) {
            throw new DatabaseException("Failed to update user balances: " + e.getMessage(), e);
        }
    }

    /**
     * Updates a user's cash_balance and reserved_cash using an existing transaction connection.
     */
    public void updateBalances(Connection conn, User user) throws SQLException {
        String sql = "UPDATE users SET cash_balance = ?, reserved_cash = ? WHERE user_id = ?";

        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setDouble(1, user.getCashBalance());
            ps.setDouble(2, user.getReservedCash());
            ps.setString(3, user.getUserId());
            ps.executeUpdate();
        }
    }

    /**
     * Returns the highest numeric ID suffix among existing users (e.g., 105 for "USR-105").
     */
    public int getMaxNumericUserId() {
        return DatabaseManager.getMaxNumericId("SELECT user_id FROM users", "USR-", 100, "max user ID");
    }

    // Converts one ResultSet row from "users" into a User object.
    private User mapRow(ResultSet rs) throws SQLException {
        String userId = rs.getString("user_id");
        String username = rs.getString("username");
        String passwordHash = rs.getString("password_hash");
        String passwordSalt = rs.getString("password_salt");
        double cashBalance = rs.getDouble("cash_balance");
        double reservedCash = rs.getDouble("reserved_cash");
        boolean isBot = (rs.getInt("is_bot") == 1);
        long createdAt = rs.getLong("created_at");

        return new User(userId, username, passwordHash, passwordSalt, cashBalance, reservedCash, isBot, createdAt);
    }
}
