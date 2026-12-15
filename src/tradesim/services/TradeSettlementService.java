package tradesim.services;

import tradesim.config.DatabaseManager;
import tradesim.dao.OrderDAO;
import tradesim.dao.PortfolioDAO;
import tradesim.dao.TransactionDAO;
import tradesim.dao.UserDAO;
import tradesim.exceptions.DatabaseException;
import tradesim.exceptions.InsufficientFundsException;
import tradesim.exceptions.InsufficientSharesException;
import tradesim.exceptions.UserNotFoundException;
import tradesim.models.*;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class TradeSettlementService {
    public static final double BROKERAGE_RATE = 0.0005; // 0.05% per executed side

    private int receiptCounter = 1000;
    private final Map<String, User> userRegistry = Collections.synchronizedMap(new HashMap<String, User>());
    private final Map<String, Portfolio> portfolioRegistry = Collections.synchronizedMap(new HashMap<String, Portfolio>());
    private final List<TransactionReceipt> transactionLedger = Collections.synchronizedList(new ArrayList<TransactionReceipt>());

    private UserDAO userDAO;
    private PortfolioDAO portfolioDAO;
    private OrderDAO orderDAO;
    private TransactionDAO transactionDAO;
    private boolean persistenceEnabled = false;

    public void enablePersistence(UserDAO userDAO, PortfolioDAO portfolioDAO,
                                  OrderDAO orderDAO, TransactionDAO transactionDAO) {
        this.userDAO = userDAO;
        this.portfolioDAO = portfolioDAO;
        this.orderDAO = orderDAO;
        this.transactionDAO = transactionDAO;
        this.persistenceEnabled = (userDAO != null && portfolioDAO != null && orderDAO != null && transactionDAO != null);
    }

    public synchronized void syncReceiptCounter(int minValue) {
        if (minValue > receiptCounter) receiptCounter = minValue;
    }

    private synchronized int nextReceiptNumber() {
        return ++receiptCounter;
    }

    public void loadExistingReceipts(List<TransactionReceipt> receipts) {
        if (receipts == null) return;
        synchronized (transactionLedger) {
            transactionLedger.clear();
            transactionLedger.addAll(receipts);
        }
    }

    public void registerUser(User user, Portfolio portfolio) {
        if (user == null || portfolio == null) {
            throw new IllegalArgumentException("User and Portfolio cannot be null.");
        }
        userRegistry.put(user.getUserId(), user);
        portfolioRegistry.put(user.getUserId(), portfolio);
    }

    public User getUser(String userId) {
        User user = userRegistry.get(userId);
        if (user == null) throw new UserNotFoundException("User not found: " + userId);
        return user;
    }

    public User findUserOrNull(String userId) {
        return (userId == null) ? null : userRegistry.get(userId);
    }

    public Portfolio getPortfolio(String userId) {
        Portfolio portfolio = portfolioRegistry.get(userId);
        if (portfolio == null) throw new UserNotFoundException("Portfolio not found: " + userId);
        return portfolio;
    }

    public Map<String, User> getAllUsers() {
        synchronized (userRegistry) {
            return Collections.unmodifiableMap(new HashMap<String, User>(userRegistry));
        }
    }

    public void depositFunds(User user, double amount) {
        if (user == null || amount <= 0.0) {
            throw new IllegalArgumentException("Deposit amount must be positive.");
        }
        synchronized (user) {
            user.credit(amount);
            if (persistenceEnabled) {
                userDAO.updateBalances(user);
            }
        }
    }

    public TransactionReceipt settleTrade(BuyOrder buyOrder, SellOrder sellOrder,
                                          int matchQty, double execPrice, double brokerageFee) {
        User buyer = getUser(buyOrder.getUserId());
        User seller = getUser(sellOrder.getUserId());
        Portfolio buyerPortfolio = getPortfolio(buyOrder.getUserId());
        Portfolio sellerPortfolio = getPortfolio(sellOrder.getUserId());

        double tradeValue = calcTradeValue(matchQty, execPrice);
        double defaultFee = (brokerageFee > 0.0) ? Stock.round2(brokerageFee) : calcBrokerage(tradeValue);

        // Lock both users in alphabetical userId order to eliminate deadlocks
        User first = buyer.getUserId().compareTo(seller.getUserId()) <= 0 ? buyer : seller;
        User second = (first == buyer) ? seller : buyer;

        synchronized (first) {
            synchronized (second) {
                double reservedOnOrder = buyOrder.getReservedCash();
                boolean useReservedCash = (reservedOnOrder > 0.0);
                double reservedSlice = computeReservedSlice(buyOrder, matchQty, reservedOnOrder);
                double buyerFee = adjustBuyerFeeIfRoundingShort(
                    buyer, buyOrder, execPrice, tradeValue, defaultFee, useReservedCash, reservedSlice
                );

                double totalCost = Stock.round2(tradeValue + buyerFee);
                double netProceeds = Stock.round2(Math.max(0.0, tradeValue - defaultFee));
                validateFundsAndShares(buyer, seller, sellerPortfolio, sellOrder.getTicker(),
                    matchQty, totalCost, useReservedCash, reservedSlice);

                PortfolioHolding sellerHolding = sellerPortfolio.getHolding(sellOrder.getTicker());
                boolean useReservedShares = (sellerHolding != null && sellerHolding.getReservedQuantity() >= matchQty);
                TradeSnapshot snapshot = new TradeSnapshot(
                    buyer, seller, buyerPortfolio, sellerHolding, buyOrder, sellOrder
                );

                try {
                    if (useReservedCash) {
                        buyer.settleReservedBuy(reservedSlice, totalCost);
                        buyOrder.setReservedCash(Stock.round2(Math.max(0.0, reservedOnOrder - reservedSlice)));
                    } else {
                        buyer.debit(totalCost);
                    }

                    if (netProceeds > 0.0) seller.credit(netProceeds);
                    if (useReservedShares) {
                        sellerPortfolio.settleReservedSell(sellOrder.getTicker(), matchQty, execPrice);
                    } else {
                        sellerPortfolio.recordSell(sellOrder.getTicker(), matchQty, execPrice);
                    }
                    buyerPortfolio.recordBuy(buyOrder.getTicker(), matchQty, execPrice);

                    buyOrder.reduceQuantity(matchQty);
                    sellOrder.reduceQuantity(matchQty);

                    String receiptId = "RCP-" + nextReceiptNumber();
                    TransactionReceipt receipt = new TransactionReceipt(
                        receiptId, buyOrder.getOrderId(), sellOrder.getOrderId(),
                        buyer.getUserId(), seller.getUserId(),
                        buyOrder.getTicker(), matchQty, execPrice, buyerFee, System.currentTimeMillis()
                    );

                    if (persistenceEnabled) {
                        persistSettlementAtomically(
                            buyer, seller,
                            buyerPortfolio.getHolding(buyOrder.getTicker()),
                            sellerPortfolio.getHolding(sellOrder.getTicker()),
                            buyOrder, sellOrder, receipt
                        );
                    }

                    transactionLedger.add(receipt);
                    return receipt;
                } catch (RuntimeException ex) {
                    snapshot.restore();
                    throw ex;
                }
            }
        }
    }

    private double computeReservedSlice(BuyOrder buyOrder, int matchQty, double reservedOnOrder) {
        if (reservedOnOrder <= 0.0) return 0.0;
        if (buyOrder.getRemainingQuantity() == matchQty) return reservedOnOrder;
        return Math.min(reservedOnOrder, calcReserveRequired(matchQty, buyOrder.getLimitPrice()));
    }

    private double adjustBuyerFeeIfRoundingShort(User buyer, BuyOrder buyOrder, double execPrice,
                                                 double tradeValue, double fee,
                                                 boolean useReservedCash, double reservedSlice) {
        if (!useReservedCash || buyOrder.getLimitPrice() < execPrice) return fee;
        double maxBuyerCanPay = Stock.round2(availableFundsForBuy(buyer, true, reservedSlice));
        if (tradeValue <= maxBuyerCanPay + 1e-4 && Stock.round2(tradeValue + fee) > maxBuyerCanPay + 1e-4) {
            return Math.max(0.0, Stock.round2(maxBuyerCanPay - tradeValue));
        }
        return fee;
    }

    private void validateFundsAndShares(User buyer, User seller, Portfolio sellerPortfolio, String ticker,
                                        int matchQty, double totalCost, boolean useReservedCash, double reservedSlice) {
        double availableForBuy = availableFundsForBuy(buyer, useReservedCash, reservedSlice);

        if (availableForBuy + 1e-4 < totalCost) {
            throw new InsufficientFundsException(
                String.format("Buyer [%s] has insufficient funds. Required: Rs. %,.2f, Available: Rs. %,.2f",
                    buyer.getUsername(), totalCost, availableForBuy)
            );
        }

        PortfolioHolding sellerHolding = sellerPortfolio.getHolding(ticker);
        int availShares = 0;
        if (sellerHolding != null) {
            availShares = (sellerHolding.getReservedQuantity() >= matchQty)
                ? sellerHolding.getReservedQuantity()
                : sellerHolding.getAvailableQuantity();
        }
        if (availShares < matchQty) {
            throw new InsufficientSharesException(
                String.format("Seller [%s] has insufficient shares of %s. Required: %d, Available: %d",
                    seller.getUsername(), ticker, matchQty, availShares)
            );
        }
    }

    private void persistSettlementAtomically(User buyer, User seller,
                                             PortfolioHolding buyerHolding, PortfolioHolding sellerHolding,
                                             Order buyOrder, Order sellOrder, TransactionReceipt receipt) {
        try (Connection conn = DatabaseManager.getConnection()) {
            conn.setAutoCommit(false);
            try {
                userDAO.updateBalances(conn, buyer);
                userDAO.updateBalances(conn, seller);
                portfolioDAO.upsertHolding(conn, buyer.getUserId(), buyerHolding);
                portfolioDAO.upsertHolding(conn, seller.getUserId(), sellerHolding);
                orderDAO.updateOrderState(conn, buyOrder);
                orderDAO.updateOrderState(conn, sellOrder);
                transactionDAO.insertReceipt(conn, receipt);
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Atomic JDBC trade settlement failed: " + e.getMessage(), e);
        }
    }

    public List<TransactionReceipt> getTransactionLedger() {
        synchronized (transactionLedger) {
            return Collections.unmodifiableList(new ArrayList<TransactionReceipt>(transactionLedger));
        }
    }

    private static double availableFundsForBuy(User buyer, boolean useReservedCash, double reservedSlice) {
        return useReservedCash
            ? (buyer.getCashBalance() + Math.min(buyer.getReservedCash(), reservedSlice))
            : buyer.getCashBalance();
    }

    public List<TransactionReceipt> getTransactionsByTicker(String ticker) {
        return filterReceipts(null, ticker);
    }

    public List<TransactionReceipt> getReceiptsForUser(String userId) {
        return filterReceipts(userId, null);
    }

    private List<TransactionReceipt> filterReceipts(String userId, String ticker) {
        List<TransactionReceipt> filtered = new ArrayList<TransactionReceipt>();
        if (userId == null && ticker == null) return filtered;
        String cleanTicker = (ticker == null) ? null : ticker.trim();
        synchronized (transactionLedger) {
            for (TransactionReceipt r : transactionLedger) {
                boolean matchUser = (userId != null)
                    && (userId.equals(r.getBuyerUserId()) || userId.equals(r.getSellerUserId()));
                boolean matchTicker = (cleanTicker != null) && r.getTicker().equalsIgnoreCase(cleanTicker);
                if (matchUser || matchTicker) {
                    filtered.add(r);
                }
            }
        }
        return filtered;
    }

    public static double calcTradeValue(int qty, double price) {
        return Stock.round2(qty * price);
    }

    public static double calcBrokerage(double tradeValue) {
        return Stock.round2(tradeValue * BROKERAGE_RATE);
    }

    public static double calcReserveRequired(int qty, double limitPrice) {
        double tv = calcTradeValue(qty, limitPrice);
        return Stock.round2(tv + calcBrokerage(tv));
    }

    private static class HoldingState {
        final PortfolioHolding target;
        final int qty, reservedQty;
        final double avgBuy, realizedPnL;

        HoldingState(PortfolioHolding h) {
            this.target = h;
            this.qty = (h == null) ? 0 : h.getQuantity();
            this.reservedQty = (h == null) ? 0 : h.getReservedQuantity();
            this.avgBuy = (h == null) ? 0.0 : h.getAverageBuyPrice();
            this.realizedPnL = (h == null) ? 0.0 : h.getRealizedPnL();
        }

        void restore(PortfolioHolding fallback) {
            PortfolioHolding h = (target != null) ? target : fallback;
            if (h != null) h.restoreState(qty, reservedQty, avgBuy, realizedPnL);
        }
    }

    private static class OrderState {
        final Order order;
        final int remaining;
        final OrderStatus status;
        final double reservedCash;

        OrderState(Order order) {
            this.order = order;
            this.remaining = order.getRemainingQuantity();
            this.status = order.getStatus();
            this.reservedCash = order.getReservedCash();
        }

        void restore() {
            order.restoreState(remaining, status, reservedCash);
        }
    }

    private static class TradeSnapshot {
        final User buyer, seller;
        final double buyerCash, buyerRes, sellerCash, sellerRes;
        final Portfolio buyerPortfolio;
        final HoldingState buyerHolding, sellerHolding;
        final OrderState buyOrder, sellOrder;

        TradeSnapshot(User buyer, User seller, Portfolio buyerPortfolio,
                      PortfolioHolding sellerHolding, Order buyOrder, Order sellOrder) {
            this.buyer = buyer;
            this.seller = seller;
            this.buyerCash = buyer.getCashBalance();
            this.buyerRes = buyer.getReservedCash();
            this.sellerCash = seller.getCashBalance();
            this.sellerRes = seller.getReservedCash();
            this.buyerPortfolio = buyerPortfolio;
            this.buyerHolding = new HoldingState(buyerPortfolio.getHolding(buyOrder.getTicker()));
            this.sellerHolding = new HoldingState(sellerHolding);
            this.buyOrder = new OrderState(buyOrder);
            this.sellOrder = new OrderState(sellOrder);
        }

        void restore() {
            buyer.restoreBalances(buyerCash, buyerRes);
            seller.restoreBalances(sellerCash, sellerRes);
            buyerHolding.restore(buyerPortfolio.getHolding(buyOrder.order.getTicker()));
            sellerHolding.restore(null);
            buyOrder.restore();
            sellOrder.restore();
        }
    }
}
