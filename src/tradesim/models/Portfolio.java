package tradesim.models;

import tradesim.exceptions.InsufficientSharesException;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public class Portfolio {
    private final String userId;
    private final Map<String, PortfolioHolding> holdings = Collections.synchronizedMap(new HashMap<String, PortfolioHolding>());

    public Portfolio(String userId) {
        this.userId = userId;
    }

    public synchronized void putHolding(PortfolioHolding holding) {
        if (holding != null) {
            holdings.put(holding.getTicker().toUpperCase(), holding);
        }
    }

    public synchronized void recordBuy(String ticker, int quantity, double price) {
        String symbol = ticker.toUpperCase();
        PortfolioHolding holding = holdings.get(symbol);
        if (holding == null) {
            holdings.put(symbol, new PortfolioHolding(userId, symbol, quantity, price));
        } else {
            holding.addShares(quantity, price);
        }
    }

    public synchronized void recordSell(String ticker, int quantity, double price) {
        requireAvailableHolding(ticker, quantity, "Cannot sell").removeShares(quantity, price);
    }

    public synchronized void reserveShares(String ticker, int quantity) {
        requireAvailableHolding(ticker, quantity, "Insufficient shares to reserve").reserveShares(quantity);
    }

    private PortfolioHolding requireAvailableHolding(String ticker, int quantity, String action) {
        String symbol = ticker.toUpperCase();
        PortfolioHolding holding = holdings.get(symbol);
        int available = (holding == null) ? 0 : holding.getAvailableQuantity();
        if (available < quantity) {
            throw new InsufficientSharesException(
                String.format("%s %d shares of %s. Available: %d", action, quantity, symbol, available)
            );
        }
        return holding;
    }

    public synchronized void releaseReservedShares(String ticker, int quantity) {
        String symbol = ticker.toUpperCase();
        PortfolioHolding holding = holdings.get(symbol);
        if (holding != null) {
            holding.releaseReservedShares(quantity);
        }
    }

    public synchronized void settleReservedSell(String ticker, int quantity, double sellPrice) {
        String symbol = ticker.toUpperCase();
        PortfolioHolding holding = holdings.get(symbol);
        if (holding == null) {
            throw new InsufficientSharesException("No holding found for " + symbol);
        }
        holding.settleReservedSell(quantity, sellPrice);
    }

    public synchronized PortfolioHolding getHolding(String ticker) {
        return holdings.get(ticker.toUpperCase());
    }

    public synchronized Map<String, PortfolioHolding> getHoldings() {
        return Collections.unmodifiableMap(new HashMap<String, PortfolioHolding>(holdings));
    }

    public String getUserId() { return userId; }

    @Override
    public synchronized String toString() {
        return String.format("Portfolio[%s | Active Positions: %d]", userId, holdings.size());
    }
}
