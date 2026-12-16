package tradesim.concurrency;

import tradesim.dao.OrderDAO;
import tradesim.models.*;
import tradesim.services.OrderMatchingEngine;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Monitors active StopLossOrder entries against live stock quotes and dispatches triggered orders.
 */
public class StopLossMonitorTask implements Runnable {
    private static final long DEFAULT_POLL_INTERVAL_MS = 500L;

    private final Map<String, StopLossOrder> activeStopOrders = new LinkedHashMap<>();
    private final OrderMatchingEngine matchingEngine;
    private final Map<String, Stock> marketQuotes;
    private final OrderDAO orderDAO;
    private final NotificationHub notificationHub;
    private final long pollIntervalMs;
    private volatile boolean running = true;

    public StopLossMonitorTask(OrderMatchingEngine matchingEngine, Map<String, Stock> marketQuotes) {
        this(matchingEngine, marketQuotes, null, null, DEFAULT_POLL_INTERVAL_MS);
    }

    public StopLossMonitorTask(OrderMatchingEngine matchingEngine, Map<String, Stock> marketQuotes,
                               OrderDAO orderDAO, NotificationHub notificationHub) {
        this(matchingEngine, marketQuotes, orderDAO, notificationHub, DEFAULT_POLL_INTERVAL_MS);
    }

    public StopLossMonitorTask(OrderMatchingEngine matchingEngine, Map<String, Stock> marketQuotes,
                               OrderDAO orderDAO, NotificationHub notificationHub, long pollIntervalMs) {
        this.matchingEngine = matchingEngine;
        this.marketQuotes = marketQuotes;
        this.orderDAO = orderDAO;
        this.notificationHub = notificationHub;
        this.pollIntervalMs = Math.max(50L, pollIntervalMs);
    }

    /** Registers a stop-loss order for continuous trigger monitoring. */
    public void registerStopOrder(StopLossOrder order) {
        if (order == null || order.getOrderId() == null) {
            return;
        }
        synchronized (activeStopOrders) {
            activeStopOrders.put(order.getOrderId(), order);
        }
    }

    /** Removes and returns the stop-loss order matching orderId, or null if absent. */
    public StopLossOrder removeStopOrder(String orderId) {
        if (orderId == null) {
            return null;
        }
        synchronized (activeStopOrders) {
            return activeStopOrders.remove(orderId);
        }
    }

    /** Returns a snapshot of all currently monitored stop-loss orders. */
    public List<StopLossOrder> getActiveStopOrders() {
        synchronized (activeStopOrders) {
            return new ArrayList<>(activeStopOrders.values());
        }
    }

    /** Returns active stop-loss orders belonging to the specified user. */
    public List<StopLossOrder> getActiveStopOrdersForUser(String userId) {
        List<StopLossOrder> result = new ArrayList<>();
        if (userId == null) {
            return result;
        }
        synchronized (activeStopOrders) {
            for (StopLossOrder sl : activeStopOrders.values()) {
                if (userId.equals(sl.getUserId()) && !sl.isClosed()) {
                    result.add(sl);
                }
            }
        }
        return result;
    }

    /** Evaluates active stop-loss orders against live quotes and executes any triggered orders. */
    public void checkTriggers() {
        if (matchingEngine == null || marketQuotes == null) {
            return;
        }

        List<StopLossOrder> triggered = collectTriggeredOrders();
        for (StopLossOrder sl : triggered) {
            dispatchTriggeredOrder(sl);
        }
    }

    private List<StopLossOrder> collectTriggeredOrders() {
        List<StopLossOrder> triggered = new ArrayList<>();
        // Collect and remove under lock so matchingEngine calls execute outside activeStopOrders lock.
        synchronized (activeStopOrders) {
            List<String> triggeredIds = new ArrayList<>();
            for (Map.Entry<String, StopLossOrder> entry : activeStopOrders.entrySet()) {
                StopLossOrder sl = entry.getValue();
                if (sl.isClosed()) {
                    triggeredIds.add(entry.getKey());
                    continue;
                }
                Stock stock = marketQuotes.get(sl.getTicker());
                if (stock != null && sl.isTriggered(stock.getCurrentPrice())) {
                    triggered.add(sl);
                    triggeredIds.add(entry.getKey());
                }
            }
            for (String id : triggeredIds) {
                activeStopOrders.remove(id);
            }
        }
        return triggered;
    }

    private void dispatchTriggeredOrder(StopLossOrder sl) {
        boolean asMarket = sl.isTriggerAsMarket() || sl.getLimitPrice() <= 0.0;
        OrderExecutionType execType = asMarket ? OrderExecutionType.MARKET : OrderExecutionType.LIMIT;
        double limitPrice = asMarket ? 0.0 : sl.getLimitPrice();
        String childOrderId = matchingEngine.nextOrderId(sl.getOrderType());

        Order childOrder = (sl.getOrderType() == OrderType.BUY)
                ? new BuyOrder(childOrderId, sl.getUserId(), sl.getTicker(), execType, sl.getRemainingQuantity(), limitPrice)
                : new SellOrder(childOrderId, sl.getUserId(), sl.getTicker(), execType, sl.getRemainingQuantity(), limitPrice);

        double reserved = sl.getReservedCash();
        if (reserved > 0.0) {
            childOrder.setReservedCash(reserved);
            sl.setReservedCash(0.0);
        }
        sl.setStatus(OrderStatus.FILLED);
        if (orderDAO != null) {
            try {
                orderDAO.updateOrderState(sl);
            } catch (RuntimeException ignored) {
                // Continue executing triggered child order even if state persistence fails.
            }
        }

        if (notificationHub != null) {
            notificationHub.pushUserAlert(sl.getUserId(),
                    String.format("STOP-LOSS TRIGGERED: %s -> submitted %s %s (%s)",
                            sl.getOrderId(), childOrderId, sl.getTicker(), execType));
        }

        try {
            matchingEngine.submitPreReservedOrder(childOrder);
        } catch (RuntimeException ex) {
            if (notificationHub != null) {
                notificationHub.pushUserAlert(sl.getUserId(),
                        String.format("STOP-LOSS EXECUTION FAILED (%s): %s", sl.getOrderId(), ex.getMessage()));
            }
        }
    }

    /** Signals the monitor loop to stop cleanly. */
    public void stop() {
        running = false;
    }

    @Override
    public void run() {
        while (running && !Thread.currentThread().isInterrupted()) {
            checkTriggers();
            try {
                Thread.sleep(pollIntervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }
}
