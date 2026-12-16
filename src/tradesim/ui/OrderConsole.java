package tradesim.ui;

import tradesim.concurrency.StopLossMonitorTask;
import tradesim.dao.OrderDAO;
import tradesim.exceptions.*;
import tradesim.models.*;
import tradesim.services.OrderBookManager;
import tradesim.services.OrderMatchingEngine;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Console UI for placing Delivery (CNC) orders and viewing/cancelling open orders. */
public class OrderConsole {
    private final ConsolePrompt prompt;
    private final Map<String, Stock> marketQuotes;
    private final OrderBookManager bookManager;
    private final OrderMatchingEngine matchingEngine;
    private final StopLossMonitorTask stopLossMonitor;
    private final OrderDAO orderDAO;

    public OrderConsole(ConsolePrompt prompt, Map<String, Stock> marketQuotes,
                        OrderBookManager bookManager, OrderMatchingEngine matchingEngine,
                        StopLossMonitorTask stopLossMonitor, OrderDAO orderDAO) {
        this.prompt = prompt;
        this.marketQuotes = marketQuotes;
        this.bookManager = bookManager;
        this.matchingEngine = matchingEngine;
        this.stopLossMonitor = stopLossMonitor;
        this.orderDAO = orderDAO;
    }

    public void placeDeliveryOrder(User user, Portfolio portfolio) {
        System.out.println("\n--- PLACE DELIVERY (CNC) ORDER ---");
        String raw = prompt.readText("Enter NIFTY 50 Ticker (e.g. RELIANCE, TCS, SBIN): ");
        if (raw == null) return;
        String ticker = raw.toUpperCase();
        if (!bookManager.hasStock(ticker)) {
            System.out.println("[!] Ticker '" + ticker + "' is not in NIFTY 50.");
            return;
        }

        double livePrice = marketQuotes.get(ticker).getCurrentPrice();
        PortfolioHolding holding = portfolio.getHolding(ticker);
        int ownedShares = (holding == null) ? 0 : holding.getAvailableQuantity();
        System.out.printf("Selected: %s | Live Price: Rs. %,.2f | Available Cash: Rs. %,.2f | Owned Avail Shares: %d%n",
            ticker, livePrice, user.getCashBalance(), ownedShares);

        Order order = buildOrderFromPrompts(user, ticker, livePrice);
        if (order == null) return;

        try {
            System.out.println("Submitting " + order + "...");
            List<TransactionReceipt> receipts = matchingEngine.submitOrder(order);
            printOrderOutcome(order, receipts, user);
        } catch (InsufficientFundsException | InsufficientSharesException | InvalidOrderException e) {
            System.out.println("[!] Order Rejected: " + e.getMessage());
        } catch (TradeSimException e) {
            System.out.println("[!] Execution Error: " + e.getMessage());
        }
    }

    private Order buildOrderFromPrompts(User user, String ticker, double livePrice) {
        int sideOpt = prompt.readInt("Select Side [1=BUY, 2=SELL]: ", -1);
        if (sideOpt != 1 && sideOpt != 2) { System.out.println("[!] Invalid side."); return null; }
        OrderType side = (sideOpt == 1) ? OrderType.BUY : OrderType.SELL;

        int typeOpt = prompt.readInt("Order Type [1=LIMIT, 2=MARKET, 3=STOP-LOSS]: ", -1);
        if (typeOpt < 1 || typeOpt > 3) { System.out.println("[!] Invalid order type."); return null; }

        int qty = prompt.readInt("Quantity (shares): ", -1);
        if (qty <= 0) { System.out.println("[!] Quantity must be a positive integer."); return null; }

        String oid = matchingEngine.nextOrderId(side);
        if (typeOpt == 3) {
            String condition = (side == OrderType.SELL) ? "live <= trigger" : "live >= trigger";
            double suggested = (side == OrderType.SELL) ? livePrice * 0.98 : livePrice * 1.02;
            String triggerPrompt = String.format("Trigger Price (fires when %s) [e.g. %.2f]: ", condition, suggested);

            double triggerPrice = prompt.readDouble(triggerPrompt, -1.0);
            if (triggerPrice <= 0.0) { System.out.println("[!] Trigger price must be positive."); return null; }

            double limitPrice = prompt.readDouble("Limit Price after trigger (Rs.) [Press Enter for MARKET on trigger]: ", 0.0);
            if (limitPrice < 0.0) { System.out.println("[!] Invalid limit price."); return null; }
            return new StopLossOrder(oid, user.getUserId(), ticker, side, qty, triggerPrice, limitPrice);
        }

        OrderExecutionType execType = (typeOpt == 1) ? OrderExecutionType.LIMIT : OrderExecutionType.MARKET;
        double limitPrice = 0.0;
        if (execType == OrderExecutionType.LIMIT) {
            String limitPrompt = String.format("Limit Price (Rs.) [Enter for live Rs. %,.2f]: ", livePrice);
            limitPrice = prompt.readDouble(limitPrompt, livePrice);
            if (limitPrice <= 0.0) { System.out.println("[!] Limit price must be positive."); return null; }
        }

        return (side == OrderType.BUY)
            ? new BuyOrder(oid, user.getUserId(), ticker, execType, qty, limitPrice)
            : new SellOrder(oid, user.getUserId(), ticker, execType, qty, limitPrice);
    }

    private void printOrderOutcome(Order order, List<TransactionReceipt> receipts, User user) {
        if (order instanceof StopLossOrder) {
            System.out.println("[STOP-LOSS ARMED] Watching live price for " + order.getTicker() + ".");
            System.out.printf("Available Cash: Rs. %,.2f | Reserved Cash: Rs. %,.2f%n", user.getCashBalance(), user.getReservedCash());
            return;
        }

        int qty = order.getQuantity();
        if (receipts.isEmpty()) {
            if (order.getExecutionType() == OrderExecutionType.MARKET) {
                System.out.println("[MARKET ORDER CANCELLED] No counterparty liquidity available in OrderBook.");
            } else {
                System.out.println("[RESTING ORDER] Order added to " + order.getTicker() + " OrderBook.");
            }
        } else {
            int filled = 0;
            for (TransactionReceipt r : receipts) {
                filled += r.getExecutedQuantity();
                System.out.printf("==> FILLED: %d %s @ Rs. %,.2f | Fee: Rs. %,.2f | Total: Rs. %,.2f (%s)%n",
                    r.getExecutedQuantity(), r.getTicker(), r.getExecutedPrice(),
                    r.getBrokerageFee(), r.getTotalAmount(), r.getReceiptId());
            }
            if (filled >= qty) {
                System.out.printf("==> Complete Fill: All %d shares executed!%n", qty);
            } else if (order.getExecutionType() == OrderExecutionType.MARKET) {
                System.out.printf("==> Market Partial Fill: %d/%d filled; remaining %d cancelled (no book depth).%n",
                    filled, qty, qty - filled);
            } else {
                System.out.printf("==> Partial Fill: %d/%d filled; remaining %d resting in book.%n",
                    filled, qty, qty - filled);
            }
        }
        System.out.printf("Updated Balance -> Available: Rs. %,.2f | Reserved: Rs. %,.2f%n",
            user.getCashBalance(), user.getReservedCash());
    }

    public void showOpenOrdersMenu(User user) {
        List<Order> allOpen = new ArrayList<Order>(bookManager.getActiveOrdersForUser(user.getUserId()));
        allOpen.addAll(stopLossMonitor.getActiveStopOrdersForUser(user.getUserId()));

        System.out.println("\n=========================== MY OPEN / WATCHING ORDERS ===========================");
        if (allOpen.isEmpty()) System.out.println("  You have no open or watching orders.");
        for (int i = 0; i < allOpen.size(); i++) System.out.printf("  %d. %s%n", (i + 1), allOpen.get(i));
        System.out.println("  -------------------------------------------------------------------------------");
        if (!allOpen.isEmpty()) System.out.println("  99. Cancel ALL Open Orders");
        ConsolePrompt.printLines(
            "  98. Delete Cancelled/Rejected Order History from MySQL",
            "   0. Back",
            "================================================================================="
        );

        int idx = prompt.readInt("Select option: ", -1);
        if (idx == 99 && !allOpen.isEmpty()) {
            int count = 0;
            for (Order order : allOpen) {
                if (matchingEngine.cancelUserOrder(user.getUserId(), order.getTicker(), order.getOrderId())) count++;
            }
            System.out.printf("Cancelled %d open order(s). Available Cash: Rs. %,.2f | Reserved: Rs. %,.2f%n",
                count, user.getCashBalance(), user.getReservedCash());
        } else if (idx == 98) {
            int deleted = orderDAO.deleteClosedOrdersForUser(user.getUserId());
            System.out.println("[MySQL] Deleted " + deleted + " cancelled/rejected order record(s).");
        } else if (idx >= 1 && idx <= allOpen.size()) {
            Order selected = allOpen.get(idx - 1);
            boolean cancelled = matchingEngine.cancelUserOrder(user.getUserId(), selected.getTicker(), selected.getOrderId());
            if (cancelled) {
                System.out.printf("Order %s CANCELLED! Cash Available: Rs. %,.2f | Reserved: Rs. %,.2f%n",
                    selected.getOrderId(), user.getCashBalance(), user.getReservedCash());
            } else {
                System.out.println("[!] Order could not be cancelled (it may have already filled).");
            }
        }
    }
}
