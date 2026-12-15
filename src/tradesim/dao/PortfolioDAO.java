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

public class PortfolioDAO {

    public Portfolio loadPortfolio(String userId) {
        Portfolio portfolio = new Portfolio(userId);
        String sql = "SELECT user_id, ticker, quantity, reserved_quantity, avg_buy_price, realized_pnl " +
                     "FROM portfolio_holdings WHERE user_id = ?";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    portfolio.putHolding(mapHolding(rs, userId));
                }
            }
            return portfolio;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to load portfolio: " + e.getMessage(), e);
        }
    }

    public Map<String, Portfolio> loadAllPortfolios() {
        Map<String, Portfolio> map = new HashMap<String, Portfolio>();
        String sql = "SELECT user_id, ticker, quantity, reserved_quantity, avg_buy_price, realized_pnl FROM portfolio_holdings";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String uid = rs.getString("user_id");
                Portfolio portfolio = map.get(uid);
                if (portfolio == null) {
                    portfolio = new Portfolio(uid);
                    map.put(uid, portfolio);
                }
                portfolio.putHolding(mapHolding(rs, uid));
            }
            return map;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to load all portfolios: " + e.getMessage(), e);
        }
    }

    private PortfolioHolding mapHolding(ResultSet rs, String userId) throws SQLException {
        return new PortfolioHolding(
            userId,
            rs.getString("ticker"),
            rs.getInt("quantity"),
            rs.getInt("reserved_quantity"),
            rs.getDouble("avg_buy_price"),
            rs.getDouble("realized_pnl")
        );
    }

    public void upsertHolding(String userId, PortfolioHolding holding) {
        if (holding == null) return;
        try (Connection conn = DatabaseManager.getConnection()) {
            upsertHolding(conn, userId, holding);
        } catch (SQLException e) {
            throw new DatabaseException("Failed to save portfolio holding: " + e.getMessage(), e);
        }
    }

    public void upsertHolding(Connection conn, String userId, PortfolioHolding holding) throws SQLException {
        if (holding == null) return;
        String sql = "INSERT INTO portfolio_holdings (user_id, ticker, quantity, reserved_quantity, avg_buy_price, realized_pnl) " +
                     "VALUES (?, ?, ?, ?, ?, ?) " +
                     "ON DUPLICATE KEY UPDATE quantity = VALUES(quantity), reserved_quantity = VALUES(reserved_quantity), " +
                     "avg_buy_price = VALUES(avg_buy_price), realized_pnl = VALUES(realized_pnl)";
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
}
