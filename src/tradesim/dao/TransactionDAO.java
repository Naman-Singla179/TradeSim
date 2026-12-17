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

/**
 * Handles MySQL database operations for the "transaction_ledger" table.
 */
public class TransactionDAO {

    /**
     * Inserts a settled trade receipt using an existing transaction connection.
     * Accepting Connection lets TradeSettlementService commit this receipt together
     * with buyer/seller balance and portfolio updates.
     */
    public void insertReceipt(Connection conn, TransactionReceipt receipt) throws SQLException {
        String sql = "INSERT INTO transaction_ledger " +
                     "(receipt_id, buy_order_id, sell_order_id, buyer_user_id, seller_user_id, " +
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

    /**
     * Loads all settled trade receipts from the ledger, sorted oldest to newest.
     */
    public List<TransactionReceipt> loadAllReceipts() {
        String sql = "SELECT receipt_id, buy_order_id, sell_order_id, buyer_user_id, seller_user_id, " +
                     "ticker, executed_qty, executed_price, brokerage_fee, execution_time " +
                     "FROM transaction_ledger ORDER BY execution_time ASC";
        List<TransactionReceipt> receipts = new ArrayList<>();

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            while (rs.next()) {
                String receiptId = rs.getString("receipt_id");
                String buyOrderId = rs.getString("buy_order_id");
                String sellOrderId = rs.getString("sell_order_id");
                String buyerUserId = rs.getString("buyer_user_id");
                String sellerUserId = rs.getString("seller_user_id");
                String ticker = rs.getString("ticker");
                int executedQty = rs.getInt("executed_qty");
                double executedPrice = rs.getDouble("executed_price");
                double brokerageFee = rs.getDouble("brokerage_fee");
                long executionTime = rs.getLong("execution_time");

                TransactionReceipt receipt = new TransactionReceipt(
                    receiptId, buyOrderId, sellOrderId, buyerUserId, sellerUserId,
                    ticker, executedQty, executedPrice, brokerageFee, executionTime
                );
                receipts.add(receipt);
            }
            return receipts;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to load transaction ledger: " + e.getMessage(), e);
        }
    }

    /**
     * Returns the highest numeric suffix among existing receipts (e.g., 1005 for "RCP-1005").
     */
    public int getMaxNumericReceiptId() {
        return DatabaseManager.getMaxNumericId("SELECT receipt_id FROM transaction_ledger", "RCP-", 1000, "max receipt ID");
    }
}
