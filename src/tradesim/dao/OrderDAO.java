package tradesim.dao;

import tradesim.config.DatabaseManager;
import tradesim.exceptions.DatabaseException;
import tradesim.models.*;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Handles MySQL database operations (CRUD) for the "orders" table.
 */
public class OrderDAO {

    /**
     * Inserts a new order (LIMIT, MARKET, or STOP-LOSS) into the "orders" table.
     */
    public void insertOrder(Order order) {
        String sql = "INSERT INTO orders (order_id, user_id, ticker, order_type, execution_type, " +
                     "quantity, remaining_quantity, limit_price, trigger_price, reserved_cash, " +
                     "trigger_as_market, status, created_at) " +
                     "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, order.getOrderId());
            ps.setString(2, order.getUserId());
            ps.setString(3, order.getTicker());
            ps.setString(4, order.getOrderType().name());
            ps.setString(5, order.getExecutionType().name());
            ps.setInt(6, order.getQuantity());
            ps.setInt(7, order.getRemainingQuantity());
            ps.setDouble(8, sanitizePrice(order.getLimitPrice()));

            if (order instanceof StopLossOrder) {
                StopLossOrder stopOrder = (StopLossOrder) order;
                ps.setDouble(9, stopOrder.getTriggerPrice());
                ps.setDouble(10, order.getReservedCash());
                if (stopOrder.isTriggerAsMarket()) {
                    ps.setInt(11, 1);
                } else {
                    ps.setInt(11, 0);
                }
            } else {
                ps.setDouble(9, 0.0);
                ps.setDouble(10, order.getReservedCash());
                ps.setInt(11, 0);
            }

            ps.setString(12, order.getStatus().name());
            ps.setLong(13, order.getTimestamp());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DatabaseException("Failed to insert order: " + e.getMessage(), e);
        }
    }

    /**
     * Updates an order's remaining_quantity, reserved_cash, and status using a new connection.
     */
    public void updateOrderState(Order order) {
        try (Connection conn = DatabaseManager.getConnection()) {
            updateOrderState(conn, order);
        } catch (SQLException e) {
            throw new DatabaseException("Failed to update order state: " + e.getMessage(), e);
        }
    }

    /**
     * Updates an order's state using an existing transaction connection.
     */
    public void updateOrderState(Connection conn, Order order) throws SQLException {
        String sql = "UPDATE orders SET remaining_quantity = ?, reserved_cash = ?, status = ? WHERE order_id = ?";

        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, order.getRemainingQuantity());
            ps.setDouble(2, order.getReservedCash());
            ps.setString(3, order.getStatus().name());
            ps.setString(4, order.getOrderId());
            ps.executeUpdate();
        }
    }

    /**
     * Loads all PENDING and PARTIALLY_FILLED orders so open books can be rebuilt on startup.
     */
    public List<Order> loadOpenOrders() {
        String sql = "SELECT order_id, user_id, ticker, order_type, execution_type, quantity, " +
                     "remaining_quantity, limit_price, trigger_price, reserved_cash, " +
                     "trigger_as_market, status, created_at " +
                     "FROM orders WHERE status IN ('PENDING', 'PARTIALLY_FILLED') " +
                     "ORDER BY created_at ASC";
        List<Order> openOrders = new ArrayList<>();

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            while (rs.next()) {
                Order order = mapRow(rs);
                openOrders.add(order);
            }
            return openOrders;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to load open orders: " + e.getMessage(), e);
        }
    }

    /**
     * Returns the highest numeric suffix among existing order IDs (e.g., 105 for "ORD-B-105").
     */
    public int getMaxNumericOrderId() {
        return DatabaseManager.getMaxNumericId("SELECT order_id FROM orders", "ORD-", 100, "max order ID");
    }

    /**
     * Deletes CANCELLED and REJECTED order records belonging to a user.
     * Returns the number of deleted rows.
     */
    public int deleteClosedOrdersForUser(String userId) {
        if (userId == null) {
            return 0;
        }

        String sql = "DELETE FROM orders WHERE user_id = ? AND status IN ('CANCELLED', 'REJECTED')";

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, userId);
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new DatabaseException("Failed to delete closed orders: " + e.getMessage(), e);
        }
    }

    // Replaces NaN, Infinite, or extreme placeholder prices (such as MARKET order placeholders) with 0.0.
    private static double sanitizePrice(double price) {
        if (Double.isInfinite(price) || Double.isNaN(price) || price > 1e12) {
            return 0.0;
        }
        return price;
    }

    // Converts one ResultSet row into BuyOrder, SellOrder, or StopLossOrder and restores its saved state.
    private Order mapRow(ResultSet rs) throws SQLException {
        String orderId = rs.getString("order_id");
        String userId = rs.getString("user_id");
        String ticker = rs.getString("ticker");
        OrderType side = OrderType.valueOf(rs.getString("order_type"));
        OrderExecutionType execType = OrderExecutionType.valueOf(rs.getString("execution_type"));
        int quantity = rs.getInt("quantity");
        int remainingQty = rs.getInt("remaining_quantity");
        double limitPrice = rs.getDouble("limit_price");
        double triggerPrice = rs.getDouble("trigger_price");
        double reservedCash = rs.getDouble("reserved_cash");
        boolean triggerAsMarket = (rs.getInt("trigger_as_market") == 1);
        OrderStatus status = OrderStatus.valueOf(rs.getString("status"));
        long createdAt = rs.getLong("created_at");

        Order order;
        if (execType == OrderExecutionType.STOP_LOSS) {
            order = new StopLossOrder(
                orderId, userId, ticker, side, quantity,
                triggerPrice, limitPrice, triggerAsMarket, createdAt
            );
        } else if (side == OrderType.BUY) {
            order = new BuyOrder(orderId, userId, ticker, execType, quantity, limitPrice, createdAt);
        } else {
            order = new SellOrder(orderId, userId, ticker, execType, quantity, limitPrice, createdAt);
        }

        // Restore remaining quantity, status, and reserved cash saved in MySQL.
        order.restoreState(remainingQty, status, reservedCash);
        return order;
    }
}
