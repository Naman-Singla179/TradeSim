package tradesim.models;

import tradesim.exceptions.InsufficientSharesException;

public class PortfolioHolding {
    private final String userId;
    private final String ticker;
    private int quantity;
    private int reservedQuantity;
    private double averageBuyPrice;
    private double realizedPnL;

    public PortfolioHolding(String userId, String ticker, int quantity, double buyPrice) {
        this(userId, ticker, quantity, 0, buyPrice, 0.0);
    }

    public PortfolioHolding(String userId, String ticker, int quantity, int reservedQuantity,
                            double buyPrice, double realizedPnL) {
        if (quantity < 0 || reservedQuantity < 0 || reservedQuantity > quantity || buyPrice < 0.0) {
            throw new IllegalArgumentException("Invalid portfolio holding values.");
        }
        this.userId = userId;
        this.ticker = ticker.toUpperCase();
        this.quantity = quantity;
        this.reservedQuantity = reservedQuantity;
        this.averageBuyPrice = buyPrice;
        this.realizedPnL = realizedPnL;
    }

    public synchronized void addShares(int additionalQty, double buyPrice) {
        if (additionalQty <= 0 || buyPrice <= 0.0) {
            throw new IllegalArgumentException("Quantity and price must be positive.");
        }
        double totalCost = (this.quantity * this.averageBuyPrice) + (additionalQty * buyPrice);
        this.quantity += additionalQty;
        this.averageBuyPrice = totalCost / this.quantity;
    }

    public synchronized void removeShares(int qtySold, double sellPrice) {
        if (qtySold <= 0) {
            throw new IllegalArgumentException("Quantity sold must be positive.");
        }
        int available = getAvailableQuantity();
        if (qtySold > available) {
            throw new InsufficientSharesException(
                String.format("Insufficient available shares of %s. Requested: %d, Available: %d",
                    ticker, qtySold, available)
            );
        }
        this.realizedPnL += (sellPrice - this.averageBuyPrice) * qtySold;
        this.quantity -= qtySold;
    }

    public synchronized void reserveShares(int qty) {
        if (qty <= 0) {
            throw new IllegalArgumentException("Reserve quantity must be positive.");
        }
        int available = getAvailableQuantity();
        if (qty > available) {
            throw new InsufficientSharesException(
                String.format("Insufficient available shares of %s to reserve. Requested: %d, Available: %d",
                    ticker, qty, available)
            );
        }
        this.reservedQuantity += qty;
    }

    public synchronized void releaseReservedShares(int qty) {
        if (qty <= 0) return;
        this.reservedQuantity = Math.max(0, this.reservedQuantity - qty);
    }

    public synchronized void settleReservedSell(int qtySold, double sellPrice) {
        if (qtySold <= 0) {
            throw new IllegalArgumentException("Quantity sold must be positive.");
        }
        if (qtySold > this.reservedQuantity || qtySold > this.quantity) {
            throw new InsufficientSharesException(
                String.format("Insufficient reserved shares of %s during settlement. Requested: %d, Reserved: %d, Total: %d",
                    ticker, qtySold, this.reservedQuantity, this.quantity)
            );
        }
        this.realizedPnL += (sellPrice - this.averageBuyPrice) * qtySold;
        this.reservedQuantity -= qtySold;
        this.quantity -= qtySold;
    }

    public synchronized void restoreState(int quantity, int reservedQuantity, double averageBuyPrice, double realizedPnL) {
        this.quantity = Math.max(0, quantity);
        this.reservedQuantity = Math.max(0, Math.min(this.quantity, reservedQuantity));
        this.averageBuyPrice = Math.max(0.0, averageBuyPrice);
        this.realizedPnL = realizedPnL;
    }

    public String getUserId() { return userId; }
    public String getTicker() { return ticker; }
    public synchronized int getQuantity() { return quantity; }
    public synchronized int getReservedQuantity() { return reservedQuantity; }
    public synchronized int getAvailableQuantity() { return quantity - reservedQuantity; }
    public synchronized double getAverageBuyPrice() { return averageBuyPrice; }
    public synchronized double getRealizedPnL() { return realizedPnL; }

    @Override
    public synchronized String toString() {
        return String.format("%s | Qty: %d (Avail: %d, Res: %d) | Avg Buy: Rs. %.2f | Realized P&L: Rs. %.2f",
            ticker, quantity, getAvailableQuantity(), reservedQuantity, averageBuyPrice, realizedPnL);
    }
}
