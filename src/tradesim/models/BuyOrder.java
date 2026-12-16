package tradesim.models;

public class BuyOrder extends Order {

    public BuyOrder(String orderId, String userId, String ticker, int quantity, double limitPrice) {
        this(orderId, userId, ticker, OrderExecutionType.LIMIT, quantity, limitPrice);
    }

    public BuyOrder(String orderId, String userId, String ticker, OrderExecutionType executionType,
                    int quantity, double limitPrice) {
        super(orderId, userId, ticker, OrderType.BUY, executionType, quantity, limitPrice);
    }

    public BuyOrder(String orderId, String userId, String ticker, OrderExecutionType executionType,
                    int quantity, double limitPrice, long timestamp) {
        super(orderId, userId, ticker, OrderType.BUY, executionType, quantity, limitPrice, timestamp);
    }

    @Override
    public int compareTo(Order other) {
        if (other == null) return -1;
        int priceComparison = Double.compare(other.getLimitPrice(), this.getLimitPrice());
        if (priceComparison != 0) {
            return priceComparison;
        }
        int timeComparison = Long.compare(this.getTimestamp(), other.getTimestamp());
        if (timeComparison != 0) {
            return timeComparison;
        }
        return this.getOrderId().compareTo(other.getOrderId());
    }
}
