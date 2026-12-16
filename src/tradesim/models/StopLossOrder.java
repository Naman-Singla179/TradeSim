package tradesim.models;

import tradesim.exceptions.InvalidOrderException;

public class StopLossOrder extends Order {
    private final double triggerPrice;
    private final boolean triggerAsMarket;

    public StopLossOrder(String orderId, String userId, String ticker, OrderType side,
            int quantity, double triggerPrice, double limitPrice) {
        super(orderId, userId, ticker, side, OrderExecutionType.STOP_LOSS, quantity, limitPrice);
        if (triggerPrice <= 0.0) {
            throw new InvalidOrderException("Trigger price must be positive.");
        }
        this.triggerPrice = triggerPrice;
        this.triggerAsMarket = (limitPrice <= 0.0);
    }

    public StopLossOrder(String orderId, String userId, String ticker, OrderType side,
            int quantity, double triggerPrice, double limitPrice,
            boolean triggerAsMarket, long timestamp) {
        super(orderId, userId, ticker, side, OrderExecutionType.STOP_LOSS, quantity, limitPrice, timestamp);
        if (triggerPrice <= 0.0) {
            throw new InvalidOrderException("Trigger price must be positive.");
        }
        this.triggerPrice = triggerPrice;
        this.triggerAsMarket = triggerAsMarket;
    }

    public boolean isTriggered(double livePrice) {
        if (getOrderType() == OrderType.SELL) {
            return livePrice <= triggerPrice;
        }
        return livePrice >= triggerPrice;
    }

    public double getTriggerPrice() {
        return triggerPrice;
    }

    public boolean isTriggerAsMarket() {
        return triggerAsMarket;
    }

    @Override
    public int compareTo(Order other) {
        if (other == null)
            return -1;
        int timeComparison = Long.compare(this.getTimestamp(), other.getTimestamp());
        if (timeComparison != 0) {
            return timeComparison;
        }
        return this.getOrderId().compareTo(other.getOrderId());
    }

    @Override
    public synchronized String toString() {
        String execDesc = triggerAsMarket
                ? "MARKET on trigger"
                : String.format("LIMIT @ Rs. %,.2f", getLimitPrice());
        return String.format("[%s] STOP-LOSS %s %d %s | Trigger: Rs. %,.2f -> %s (%s)",
                getOrderId(), getOrderType(), getRemainingQuantity(), getTicker(),
                triggerPrice, execDesc, getStatus());
    }
}