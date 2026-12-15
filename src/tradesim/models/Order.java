package tradesim.models;

import tradesim.exceptions.InvalidOrderException;

public abstract class Order implements Comparable<Order> {
    private static long lastTimestamp = System.currentTimeMillis() * 1000L;

    private final String orderId;
    private final String userId;
    private final String ticker;
    private final OrderType orderType;
    private final OrderExecutionType executionType;
    private final int quantity;
    private int remainingQuantity;
    private final double limitPrice;
    private double reservedCash;
    private OrderStatus status;
    private final long timestamp;

    public Order(String orderId, String userId, String ticker, OrderType orderType,
                 OrderExecutionType executionType, int quantity, double limitPrice) {
        this(orderId, userId, ticker, orderType, executionType, quantity, limitPrice, nextMonotonicTimestamp());
    }

    public Order(String orderId, String userId, String ticker, OrderType orderType,
                 OrderExecutionType executionType, int quantity, double limitPrice, long timestamp) {
        if (orderId == null || orderId.trim().isEmpty() || userId == null || userId.trim().isEmpty() ||
            ticker == null || ticker.trim().isEmpty() || quantity <= 0 || orderType == null || executionType == null) {
            throw new InvalidOrderException("Invalid order: ID, User, Ticker, Qty > 0, and OrderType required.");
        }
        if (executionType == OrderExecutionType.LIMIT && limitPrice <= 0.0) {
            throw new InvalidOrderException("Limit order requires a positive limit price.");
        }
        if (limitPrice < 0.0) {
            throw new InvalidOrderException("Order price cannot be negative.");
        }
        this.orderId = orderId;
        this.userId = userId;
        this.ticker = ticker.trim().toUpperCase();
        this.orderType = orderType;
        this.executionType = executionType;
        this.quantity = quantity;
        this.remainingQuantity = quantity;
        this.limitPrice = limitPrice;
        this.reservedCash = 0.0;
        this.status = OrderStatus.PENDING;
        this.timestamp = timestamp;
    }

    private static synchronized long nextMonotonicTimestamp() {
        long nowMicros = System.currentTimeMillis() * 1000L;
        lastTimestamp = Math.max(nowMicros, lastTimestamp + 1L);
        return lastTimestamp;
    }

    public synchronized void reduceQuantity(int filledQuantity) {
        if (filledQuantity <= 0 || filledQuantity > this.remainingQuantity) {
            throw new IllegalArgumentException("Invalid filled quantity: " + filledQuantity);
        }
        this.remainingQuantity -= filledQuantity;
        this.status = (this.remainingQuantity == 0) ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED;
    }

    public synchronized void cancel() {
        if (this.status == OrderStatus.FILLED) {
            throw new IllegalStateException("Cannot cancel an order that is already FILLED.");
        }
        this.status = OrderStatus.CANCELLED;
    }

    public synchronized void restoreState(int remainingQuantity, OrderStatus status, double reservedCash) {
        this.remainingQuantity = Math.max(0, Math.min(this.quantity, remainingQuantity));
        this.status = status;
        this.reservedCash = Math.max(0.0, reservedCash);
    }

    public synchronized boolean isClosed() {
        return this.status == OrderStatus.FILLED ||
               this.status == OrderStatus.CANCELLED ||
               this.status == OrderStatus.REJECTED;
    }

    public String getOrderId() { return orderId; }
    public String getUserId() { return userId; }
    public String getTicker() { return ticker; }
    public OrderType getOrderType() { return orderType; }
    public OrderExecutionType getExecutionType() { return executionType; }
    public int getQuantity() { return quantity; }
    public synchronized int getRemainingQuantity() { return remainingQuantity; }
    public double getLimitPrice() { return limitPrice; }
    public synchronized double getReservedCash() { return reservedCash; }
    public synchronized void setReservedCash(double reservedCash) { this.reservedCash = Math.max(0.0, reservedCash); }
    public synchronized OrderStatus getStatus() { return status; }
    public synchronized void setStatus(OrderStatus status) { this.status = status; }
    public long getTimestamp() { return timestamp; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Order)) return false;
        Order order = (Order) o;
        return orderId.equals(order.orderId);
    }

    @Override
    public int hashCode() {
        return orderId.hashCode();
    }

    @Override
    public synchronized String toString() {
        String priceLabel = (executionType == OrderExecutionType.MARKET)
            ? "MARKET"
            : String.format("Rs. %,.2f", limitPrice);
        return String.format("[%s] %s %s %d/%d %s @ %s (%s)",
            orderId, executionType, orderType, remainingQuantity, quantity, ticker, priceLabel, status);
    }
}
