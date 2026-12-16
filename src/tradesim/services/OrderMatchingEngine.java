package tradesim.services;

import tradesim.concurrency.NotificationHub;
import tradesim.concurrency.StopLossMonitorTask;
import tradesim.dao.OrderDAO;
import tradesim.dao.PortfolioDAO;
import tradesim.dao.StockDAO;
import tradesim.dao.UserDAO;
import tradesim.exceptions.InsufficientFundsException;
import tradesim.exceptions.InsufficientSharesException;
import tradesim.models.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class OrderMatchingEngine {
    private final OrderBookManager orderBookManager;
    private final TradeSettlementService settlementService;
    private int orderCounter = 100;

    private Map<String, Stock> marketQuotes;
    private OrderDAO orderDAO;
    private UserDAO userDAO;
    private PortfolioDAO portfolioDAO;
    private StockDAO stockDAO;
    private StopLossMonitorTask stopLossMonitor;
    private NotificationHub notificationHub;
    private boolean persistenceEnabled = false;

    public OrderMatchingEngine(OrderBookManager orderBookManager, TradeSettlementService settlementService) {
        if (orderBookManager == null || settlementService == null) {
            throw new IllegalArgumentException("Dependencies cannot be null.");
        }
        this.orderBookManager = orderBookManager;
        this.settlementService = settlementService;
    }

    public void configureRuntime(Map<String, Stock> marketQuotes, OrderDAO orderDAO, UserDAO userDAO,
                                 PortfolioDAO portfolioDAO, StockDAO stockDAO,
                                 StopLossMonitorTask stopLossMonitor, NotificationHub notificationHub) {
        this.marketQuotes = marketQuotes;
        this.orderDAO = orderDAO;
        this.userDAO = userDAO;
        this.portfolioDAO = portfolioDAO;
        this.stockDAO = stockDAO;
        this.stopLossMonitor = stopLossMonitor;
        this.notificationHub = notificationHub;
        this.persistenceEnabled = (orderDAO != null && userDAO != null && portfolioDAO != null);
    }

    public synchronized void syncOrderCounter(int minValue) {
        if (minValue > orderCounter) {
            orderCounter = minValue;
        }
    }

    public synchronized String nextOrderId(OrderType side) {
        int next = ++orderCounter;
        return String.format("ORD-%s-%d", (side == OrderType.BUY ? "B" : "S"), next);
    }

    public List<TransactionReceipt> submitOrder(Order order) {
        if (order == null) {
            throw new IllegalArgumentException("Cannot submit null order.");
        }
        reserveResourcesForOrder(order);
        return submitPreReservedOrder(order);
    }

    public List<TransactionReceipt> submitPreReservedOrder(Order order) {
        if (order == null) {
            throw new IllegalArgumentException("Cannot submit null order.");
        }
        try {
            return executeAndPersist(order);
        } catch (RuntimeException ex) {
            releaseOrderReservations(order);
            throw ex;
        }
    }

    private void reserveResourcesForOrder(Order order) {
        User user = settlementService.getUser(order.getUserId());
        Portfolio portfolio = settlementService.getPortfolio(order.getUserId());

        if (order.getOrderType() == OrderType.BUY) {
            boolean needsCashReserve = (order.getExecutionType() == OrderExecutionType.LIMIT)
                || (order instanceof StopLossOrder && !((StopLossOrder) order).isTriggerAsMarket());
            if (needsCashReserve) {
                double req = TradeSettlementService.calcReserveRequired(order.getQuantity(), order.getLimitPrice());
                user.reserveCash(req);
                order.setReservedCash(req);
                if (persistenceEnabled) {
                    userDAO.updateBalances(user);
                }
            } else if (order.getExecutionType() == OrderExecutionType.MARKET && user.getCashBalance() <= 0.0) {
                throw new InsufficientFundsException("Insufficient available cash for MARKET BUY order.");
            }
        } else {
            portfolio.reserveShares(order.getTicker(), order.getQuantity());
            if (persistenceEnabled) {
                portfolioDAO.upsertHolding(user.getUserId(), portfolio.getHolding(order.getTicker()));
            }
        }
    }

    private List<TransactionReceipt> executeAndPersist(Order order) {
        if (persistenceEnabled) {
            orderDAO.insertOrder(order);
        }
        if (order instanceof StopLossOrder) {
            if (stopLossMonitor != null) {
                stopLossMonitor.registerStopOrder((StopLossOrder) order);
            }
            return new ArrayList<TransactionReceipt>();
        }
        if (order.getExecutionType() == OrderExecutionType.MARKET) {
            return executeMarketOrder(order);
        }
        orderBookManager.addOrder(order);
        return matchOrders(order.getTicker());
    }

    private List<TransactionReceipt> executeMarketOrder(Order order) {
        OrderBook book = orderBookManager.getOrderBook(order.getTicker());
        List<TransactionReceipt> receipts = new ArrayList<TransactionReceipt>();
        boolean isMarketBuy = (order.getOrderType() == OrderType.BUY);

        synchronized (book) {
            while (order.getRemainingQuantity() > 0) {
                Order counterparty = peekOpenTop(book, !isMarketBuy);
                if (counterparty == null || counterparty.getUserId().equals(order.getUserId())) {
                    break;
                }

                BuyOrder bid = isMarketBuy ? (BuyOrder) order : (BuyOrder) counterparty;
                SellOrder ask = isMarketBuy ? (SellOrder) counterparty : (SellOrder) order;
                double execPrice = counterparty.getLimitPrice();
                int matchQty = Math.min(bid.getRemainingQuantity(), ask.getRemainingQuantity());

                if (!trySettleWithRejectionHandling(book, bid, ask, matchQty, execPrice, receipts, order)) {
                    break;
                }
            }

            if (order.getRemainingQuantity() > 0) {
                releaseOrderReservations(order);
                order.setStatus(OrderStatus.CANCELLED);
                if (persistenceEnabled) {
                    orderDAO.updateOrderState(order);
                }
            }
        }
        return receipts;
    }

    public List<TransactionReceipt> matchOrders(String ticker) {
        OrderBook book = orderBookManager.getOrderBook(ticker);
        List<TransactionReceipt> receipts = new ArrayList<TransactionReceipt>();

        synchronized (book) {
            while (true) {
                BuyOrder bestBid = (BuyOrder) peekOpenTop(book, true);
                SellOrder bestAsk = (SellOrder) peekOpenTop(book, false);
                if (bestBid == null || bestAsk == null || bestBid.getLimitPrice() < bestAsk.getLimitPrice()) {
                    break;
                }

                if (bestBid.getUserId().equals(bestAsk.getUserId())) {
                    handleSelfCross(book, bestBid, bestAsk);
                    continue;
                }

                double execPrice = (bestBid.getTimestamp() < bestAsk.getTimestamp())
                    ? bestBid.getLimitPrice()
                    : bestAsk.getLimitPrice();
                int matchQty = Math.min(bestBid.getRemainingQuantity(), bestAsk.getRemainingQuantity());

                trySettleWithRejectionHandling(book, bestBid, bestAsk, matchQty, execPrice, receipts, null);
            }
        }
        return receipts;
    }

    /** Settles a matched pair and rejects/removes any failing resting order; returns false if aggressive market order itself fails. */
    private boolean trySettleWithRejectionHandling(OrderBook book, BuyOrder bid, SellOrder ask,
                                                   int matchQty, double execPrice,
                                                   List<TransactionReceipt> receipts,
                                                   Order aggressiveMarketOrder) {
        try {
            settlePair(book, bid, ask, matchQty, execPrice, receipts);
            return true;
        } catch (InsufficientFundsException e) {
            if (aggressiveMarketOrder == bid) return false;
            rejectAndRemove(book, bid);
            return true;
        } catch (InsufficientSharesException e) {
            if (aggressiveMarketOrder == ask) return false;
            rejectAndRemove(book, ask);
            return true;
        }
    }

    private Order peekOpenTop(OrderBook book, boolean buySide) {
        while (true) {
            Order top = buySide ? book.peekBestBid() : book.peekBestAsk();
            if (top == null) return null;
            if (!top.isClosed() && top.getRemainingQuantity() > 0) {
                return top;
            }
            if (buySide) book.pollBestBid();
            else book.pollBestAsk();
        }
    }

    private void settlePair(OrderBook book, BuyOrder bid, SellOrder ask, int matchQty,
                            double execPrice, List<TransactionReceipt> receipts) {
        double tv = TradeSettlementService.calcTradeValue(matchQty, execPrice);
        double fee = TradeSettlementService.calcBrokerage(tv);
        TransactionReceipt receipt = settlementService.settleTrade(bid, ask, matchQty, execPrice, fee);
        receipts.add(receipt);
        updateQuoteAndNotify(receipt, bid, ask);

        if (bid.getRemainingQuantity() == 0 && bid.equals(book.peekBestBid())) {
            book.pollBestBid();
        }
        if (ask.getRemainingQuantity() == 0 && ask.equals(book.peekBestAsk())) {
            book.pollBestAsk();
        }
    }

    private void handleSelfCross(OrderBook book, BuyOrder bestBid, SellOrder bestAsk) {
        Order newerSelf = (bestBid.getTimestamp() >= bestAsk.getTimestamp()) ? bestBid : bestAsk;
        releaseOrderReservations(newerSelf);
        newerSelf.setStatus(OrderStatus.CANCELLED);
        if (persistenceEnabled) {
            orderDAO.updateOrderState(newerSelf);
        }
        if (newerSelf == bestBid) book.pollBestBid();
        else book.pollBestAsk();

        if (notificationHub != null) {
            notificationHub.pushUserAlert(newerSelf.getUserId(),
                "SELF-TRADE PREVENTED: Cancelled " + newerSelf.getOrderId());
        }
    }

    private void rejectAndRemove(OrderBook book, Order order) {
        releaseOrderReservations(order);
        order.setStatus(OrderStatus.REJECTED);
        if (persistenceEnabled) {
            orderDAO.updateOrderState(order);
        }
        if (order instanceof BuyOrder) book.pollBestBid();
        else book.pollBestAsk();
    }

    public boolean cancelUserOrder(String userId, String ticker, String orderId) {
        if (userId == null || orderId == null) return false;

        if (stopLossMonitor != null) {
            StopLossOrder sl = stopLossMonitor.removeStopOrder(orderId);
            if (sl != null) {
                if (!sl.getUserId().equals(userId)) {
                    stopLossMonitor.registerStopOrder(sl);
                    return false;
                }
                releaseOrderReservations(sl);
                sl.cancel();
                if (persistenceEnabled) orderDAO.updateOrderState(sl);
                return true;
            }
        }

        if (ticker == null || !orderBookManager.hasStock(ticker)) return false;
        OrderBook book = orderBookManager.getOrderBook(ticker);
        synchronized (book) {
            Order order = book.findOrder(orderId);
            if (order == null || !order.getUserId().equals(userId) || order.isClosed()) {
                return false;
            }
            releaseOrderReservations(order);
            boolean removed = book.cancelOrder(orderId);
            if (removed && persistenceEnabled) {
                orderDAO.updateOrderState(order);
            }
            return removed;
        }
    }

    private void releaseOrderReservations(Order order) {
        if (order == null) return;
        if (order.getOrderType() == OrderType.BUY && order.getReservedCash() > 0.0) {
            User user = settlementService.getUser(order.getUserId());
            user.releaseReservedCash(order.getReservedCash());
            order.setReservedCash(0.0);
            if (persistenceEnabled) {
                userDAO.updateBalances(user);
            }
        } else if (order.getOrderType() == OrderType.SELL && order.getRemainingQuantity() > 0) {
            Portfolio portfolio = settlementService.getPortfolio(order.getUserId());
            portfolio.releaseReservedShares(order.getTicker(), order.getRemainingQuantity());
            if (persistenceEnabled) {
                portfolioDAO.upsertHolding(order.getUserId(), portfolio.getHolding(order.getTicker()));
            }
        }
    }

    private void updateQuoteAndNotify(TransactionReceipt r, BuyOrder buyOrder, SellOrder sellOrder) {
        if (marketQuotes != null) {
            Stock stock = marketQuotes.get(r.getTicker());
            if (stock != null) {
                stock.updatePrice(r.getExecutedPrice());
                stock.addVolume(r.getExecutedQuantity());
                if (persistenceEnabled && stockDAO != null) {
                    stockDAO.updateStockQuote(stock);
                }
            }
        }
        if (notificationHub != null) {
            notificationHub.pushMarketEvent(String.format("MATCH | %s: %d %s @ Rs. %,.2f",
                r.getReceiptId(), r.getExecutedQuantity(), r.getTicker(), r.getExecutedPrice()));
            notificationHub.pushUserAlert(buyOrder.getUserId(),
                String.format("BUY FILLED: %s -> %d %s @ Rs. %,.2f (%s)",
                    buyOrder.getOrderId(), r.getExecutedQuantity(), r.getTicker(),
                    r.getExecutedPrice(), buyOrder.getStatus()));
            notificationHub.pushUserAlert(sellOrder.getUserId(),
                String.format("SELL FILLED: %s -> %d %s @ Rs. %,.2f (%s)",
                    sellOrder.getOrderId(), r.getExecutedQuantity(), r.getTicker(),
                    r.getExecutedPrice(), sellOrder.getStatus()));
        }
    }
}
