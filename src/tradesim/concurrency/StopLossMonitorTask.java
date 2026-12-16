package tradesim.concurrency;

import tradesim.dao.OrderDAO;
import tradesim.models.*;
import tradesim.services.OrderMatchingEngine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class StopLossMonitorTask implements Runnable {
    private final Map<String, StopLossOrder> watchingOrders = new HashMap<String, StopLossOrder>();
    private final Map<String, Stock> marketQuotes;
    private final OrderMatchingEngine matchingEngine;
    private final OrderDAO orderDAO;
    private final NotificationHub notificationHub;
    private final boolean persistenceEnabled;

    public StopLossMonitorTask(Map<String, Stock> marketQuotes, OrderMatchingEngine matchingEngine,
                               OrderDAO orderDAO, NotificationHub notificationHub, boolean persistenceEnabled) {
        this.marketQuotes = marketQuotes;
        this.matchingEngine = matchingEngine;
        this.orderDAO = orderDAO;
        this.notificationHub = notificationHub;
        this.persistenceEnabled = persistenceEnabled;
    }

    public synchronized void registerStopOrder(StopLossOrder order) {
        if (order != null && !order.isClosed()) {
            watchingOrders.put(order.getOrderId(), order);
        }
    }

    public synchronized StopLossOrder removeStopOrder(String orderId) {
        return (orderId == null) ? null : watchingOrders.remove(orderId);
    }

    public synchronized List<StopLossOrder> getActiveStopOrdersForUser(String userId) {
        List<StopLossOrder> list = new ArrayList<StopLossOrder>();
        if (userId == null) return list;
        for (StopLossOrder sl : watchingOrders.values()) {
            if (sl.getUserId().equals(userId) && !sl.isClosed()) {
                list.add(sl);
            }
        }
        return list;
    }

    @Override
    public void run() {
        try {
            List<StopLossOrder> snapshot;
            synchronized (this) {
                snapshot = new ArrayList<StopLossOrder>(watchingOrders.values());
            }

            for (StopLossOrder sl : snapshot) {
                if (sl.isClosed()) {
                    removeStopOrder(sl.getOrderId());
                    continue;
                }
                Stock stock = marketQuotes.get(sl.getTicker());
                if (stock == null) continue;

                double livePrice = stock.getCurrentPrice();
                if (sl.isTriggered(livePrice)) {
                    StopLossOrder claimed = removeStopOrder(sl.getOrderId());
                    if (claimed != null) {
                        triggerOrder(claimed, livePrice);
                    }
                }
            }
        } catch (Exception ignored) {
            // Keep stop-loss monitor alive
        }
    }

    private void triggerOrder(StopLossOrder sl, double livePrice) {
        try {
            double reservedCash = sl.getReservedCash();
            sl.setReservedCash(0.0);
            sl.setStatus(OrderStatus.FILLED);
            if (persistenceEnabled) {
                orderDAO.updateOrderState(sl);
            }

            OrderExecutionType childExec = sl.isTriggerAsMarket()
                ? OrderExecutionType.MARKET
                : OrderExecutionType.LIMIT;
            String childId = matchingEngine.nextOrderId(sl.getOrderType());
            Order triggeredOrder;

            if (sl.getOrderType() == OrderType.BUY) {
                triggeredOrder = new BuyOrder(childId, sl.getUserId(), sl.getTicker(),
                    childExec, sl.getRemainingQuantity(), sl.getLimitPrice());
                triggeredOrder.setReservedCash(reservedCash);
            } else {
                triggeredOrder = new SellOrder(childId, sl.getUserId(), sl.getTicker(),
                    childExec, sl.getRemainingQuantity(), sl.getLimitPrice());
            }

            if (notificationHub != null) {
                notificationHub.pushUserAlert(sl.getUserId(),
                    String.format("STOP-LOSS TRIGGERED: %s @ live Rs. %,.2f -> Submitted %s [%s]",
                        sl.getOrderId(), livePrice, childExec, childId));
            }

            matchingEngine.submitPreReservedOrder(triggeredOrder);
        } catch (Exception e) {
            if (notificationHub != null) {
                notificationHub.pushUserAlert(sl.getUserId(),
                    "STOP-LOSS TRIGGER FAILED for " + sl.getOrderId() + ": " + e.getMessage());
            }
        }
    }
}
