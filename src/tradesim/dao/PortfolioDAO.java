package tradesim.dao;

import tradesim.config.DatabaseManager;
import tradesim.exceptions.DatabaseException;
import tradesim.models.Portfolio;
import tradesim.models.PortfolioHolding;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

/**
 * Handles MySQL database operations for the "portfolio_holdings" table.
 */
public class PortfolioDAO {

    /**
     * Loads all stock holdings belonging to one user into a Portfolio object.
     */
    public Portfolio loadPortfolio(String userId) {
        Portfolio portfolio = new Portfolio(userId);
        String sql = "SELECT user_id, ticker, quantity, reserved_quantity, avg_buy_price, realized_pnl " +
                     "FROM portfolio_holdings WHERE user_id = ?";

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, userId);

            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    PortfolioHolding holding = mapHolding(rs, userId);
                    portfolio.putHolding(holding);
                }
            }
            return portfolio;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to load portfolio: " + e.getMessage(), e);
        }
    }

    /**
     * Loads all holdings for all users and groups them into a Map keyed by userId.
     */
    public Map<String, Portfolio> loadAllPortfolios() {
        Map<String, Portfolio> portfolioMap = new HashMap<>();
        String sql = "SELECT user_id, ticker, quantity, reserved_quantity, avg_buy_price, realized_pnl " +
                     "FROM portfolio_holdings";

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            while (rs.next()) {
                String uid = rs.getString("user_id");
                Portfolio portfolio = portfolioMap.get(uid);

                if (portfolio == null) {
                    portfolio = new Portfolio(uid);
                    portfolioMap.put(uid, portfolio);
                }

                PortfolioHolding holding = mapHolding(rs, uid);
                portfolio.putHolding(holding);
            }
            return portfolioMap;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to load all portfolios: " + e.getMessage(), e);
        }
    }

    /**
     * Inserts a new holding or updates an existing holding using a new database connection.
     */
    public void upsertHolding(String userId, PortfolioHolding holding) {
        if (holding == null) {
            return;
        }

        try (Connection conn = DatabaseManager.getConnection()) {
            upsertHolding(conn, userId, holding);
        } catch (SQLException e) {
            throw new DatabaseException("Failed to save portfolio holding: " + e.getMessage(), e);
        }
    }

    /**
     * Inserts or updates a holding using an existing transaction connection.
     * ON DUPLICATE KEY UPDATE updates quantity, reserved shares, average price, and P&L
     * if (user_id, ticker) already exists in the table.
     */
    public void upsertHolding(Connection conn, String userId, PortfolioHolding holding) throws SQLException {
        if (holding == null) {
            return;
        }

        String sql = "INSERT INTO portfolio_holdings (user_id, ticker, quantity, reserved_quantity, avg_buy_price, realized_pnl) " +
                     "VALUES (?, ?, ?, ?, ?, ?) " +
                     "ON DUPLICATE KEY UPDATE " +
                     "quantity = VALUES(quantity), " +
                     "reserved_quantity = VALUES(reserved_quantity), " +
                     "avg_buy_price = VALUES(avg_buy_price), " +
                     "realized_pnl = VALUES(realized_pnl)";

        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, userId);
            ps.setString(2, holding.getTicker());
            ps.setInt(3, holding.getQuantity());
            ps.setInt(4, holding.getReservedQuantity());
            ps.setDouble(5, holding.getAverageBuyPrice());
            ps.setDouble(6, holding.getRealizedPnL());
            ps.executeUpdate();
        }
    }

    // Converts one ResultSet row into a PortfolioHolding object.
    private PortfolioHolding mapHolding(ResultSet rs, String userId) throws SQLException {
        String ticker = rs.getString("ticker");
        int quantity = rs.getInt("quantity");
        int reservedQuantity = rs.getInt("reserved_quantity");
        double avgBuyPrice = rs.getDouble("avg_buy_price");
        double realizedPnL = rs.getDouble("realized_pnl");

        return new PortfolioHolding(userId, ticker, quantity, reservedQuantity, avgBuyPrice, realizedPnL);
    }
}
