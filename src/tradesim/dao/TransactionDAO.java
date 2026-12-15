package tradesim.dao;

import tradesim.config.DatabaseManager;
import tradesim.exceptions.DatabaseException;
import tradesim.models.TransactionReceipt;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class TransactionDAO {

    public void insertReceipt(Connection conn, TransactionReceipt receipt) throws SQLException {
        String sql = "INSERT INTO transaction_ledger (receipt_id, buy_order_id, sell_order_id, buyer_user_id, seller_user_id, " +
                     "ticker, executed_qty, executed_price, brokerage_fee, total_amount, execution_time) " +
                     "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, receipt.getReceiptId());
            ps.setString(2, receipt.getBuyOrderId());
            ps.setString(3, receipt.getSellOrderId());
            ps.setString(4, receipt.getBuyerUserId());
            ps.setString(5, receipt.getSellerUserId());
            ps.setString(6, receipt.getTicker());
            ps.setInt(7, receipt.getExecutedQuantity());
            ps.setDouble(8, receipt.getExecutedPrice());
            ps.setDouble(9, receipt.getBrokerageFee());
            ps.setDouble(10, receipt.getTotalAmount());
            ps.setLong(11, receipt.getExecutionTime());
            ps.executeUpdate();
        }
    }

    public List<TransactionReceipt> loadAllReceipts() {
        String sql = "SELECT receipt_id, buy_order_id, sell_order_id, buyer_user_id, seller_user_id, " +
                     "ticker, executed_qty, executed_price, brokerage_fee, execution_time " +
                     "FROM transaction_ledger ORDER BY execution_time ASC";
        List<TransactionReceipt> list = new ArrayList<>();
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(new TransactionReceipt(
                    rs.getString("receipt_id"),
                    rs.getString("buy_order_id"),
                    rs.getString("sell_order_id"),
                    rs.getString("buyer_user_id"),
                    rs.getString("seller_user_id"),
                    rs.getString("ticker"),
                    rs.getInt("executed_qty"),
                    rs.getDouble("executed_price"),
                    rs.getDouble("brokerage_fee"),
                    rs.getLong("execution_time")
                ));
            }
            return list;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to load transaction ledger: " + e.getMessage(), e);
        }
    }

    public int getMaxNumericReceiptId() {
        return DatabaseManager.getMaxNumericId("SELECT receipt_id FROM transaction_ledger", "RCP-", 1000, "max receipt ID");
    }
}