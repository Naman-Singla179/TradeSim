package tradesim.services;

import tradesim.models.Portfolio;
import tradesim.models.PortfolioHolding;
import tradesim.models.Stock;
import tradesim.models.User;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public class PortfolioValuationService {

    public double calculateStockHoldingValue(Portfolio portfolio, Map<String, Stock> marketQuotes) {
        if (portfolio == null || marketQuotes == null) return 0.0;
        double totalValue = 0.0;
        for (PortfolioHolding holding : portfolio.getHoldings().values()) {
            if (holding.getQuantity() > 0) {
                totalValue += holding.getQuantity() * livePriceOf(holding, marketQuotes);
            }
        }
        return totalValue;
    }

    public double calculateTotalNetWorth(User user, Portfolio portfolio, Map<String, Stock> marketQuotes) {
        if (user == null) return 0.0;
        return user.getTotalCash() + calculateStockHoldingValue(portfolio, marketQuotes);
    }

    public double calculateUnrealizedPnL(Portfolio portfolio, Map<String, Stock> marketQuotes) {
        if (portfolio == null || marketQuotes == null) return 0.0;
        double totalPnL = 0.0;
        for (PortfolioHolding holding : portfolio.getHoldings().values()) {
            if (holding.getQuantity() > 0) {
                totalPnL += (livePriceOf(holding, marketQuotes) - holding.getAverageBuyPrice()) * holding.getQuantity();
            }
        }
        return totalPnL;
    }

    private double livePriceOf(PortfolioHolding holding, Map<String, Stock> marketQuotes) {
        Stock stock = marketQuotes.get(holding.getTicker());
        return (stock != null) ? stock.getCurrentPrice() : holding.getAverageBuyPrice();
    }

    public double calculateRealizedPnL(Portfolio portfolio) {
        if (portfolio == null) return 0.0;
        double totalRealized = 0.0;
        for (PortfolioHolding holding : portfolio.getHoldings().values()) {
            totalRealized += holding.getRealizedPnL();
        }
        return totalRealized;
    }

    public double calculateTotalInvested(Portfolio portfolio) {
        if (portfolio == null) return 0.0;
        double totalInvested = 0.0;
        for (PortfolioHolding holding : portfolio.getHoldings().values()) {
            if (holding.getQuantity() > 0) {
                totalInvested += (holding.getQuantity() * holding.getAverageBuyPrice());
            }
        }
        return totalInvested;
    }

    public String generateValuationReport(User user, Portfolio portfolio, Map<String, Stock> marketQuotes) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("=== DELIVERY (CNC) PORTFOLIO REPORT: %s ===%n", user.getUsername()));
        sb.append(String.format("Available Cash Balance : Rs. %,.2f%n", user.getCashBalance()));
        sb.append(String.format("Reserved Cash (Orders) : Rs. %,.2f%n", user.getReservedCash()));

        double totalInvested = calculateTotalInvested(portfolio);
        double currentValuation = calculateStockHoldingValue(portfolio, marketQuotes);
        double netWorth = calculateTotalNetWorth(user, portfolio, marketQuotes);
        double unrealizedPnL = calculateUnrealizedPnL(portfolio, marketQuotes);
        double realizedPnL = calculateRealizedPnL(portfolio);
        double pnlPercent = totalInvested > 0 ? (unrealizedPnL / totalInvested) * 100.0 : 0.0;

        sb.append(String.format("Invested Capital       : Rs. %,.2f%n", totalInvested));
        sb.append(String.format("Current Stock Value    : Rs. %,.2f%n", currentValuation));
        sb.append(String.format("Total Net Worth        : Rs. %,.2f%n", netWorth));
        sb.append(String.format("Unrealized P&L         : Rs. %,.2f (%+.2f%%)%n", unrealizedPnL, pnlPercent));
        sb.append(String.format("Realized P&L           : Rs. %+,.2f%n", realizedPnL));
        sb.append("------------------------------------------------------------------------------------\n");
        sb.append(String.format("%-12s %-12s %-12s %-12s %-14s %-14s%n",
            "Ticker", "Qty(Avail)", "Avg Buy", "Live Price", "Current Val", "Unreal. P&L"));
        sb.append("------------------------------------------------------------------------------------\n");

        boolean hasHoldings = false;
        for (PortfolioHolding h : portfolio.getHoldings().values()) {
            if (h.getQuantity() > 0) {
                hasHoldings = true;
                double live = livePriceOf(h, marketQuotes);
                double val = h.getQuantity() * live;
                double pnl = (live - h.getAverageBuyPrice()) * h.getQuantity();
                String qtyText = String.format("%d(%d)", h.getQuantity(), h.getAvailableQuantity());
                sb.append(String.format("%-12s %-12s Rs. %,-8.2f Rs. %,-8.2f Rs. %,-10.2f Rs. %+,-10.2f%n",
                    h.getTicker(), qtyText, h.getAverageBuyPrice(), live, val, pnl));
            }
        }
        if (!hasHoldings) {
            sb.append("  (No active Delivery stock holdings yet)\n");
        }
        sb.append("====================================================================================\n");
        return sb.toString();
    }

    /**
     * Groups NIFTY 50 equities by sector in a sorted TreeMap and builds a 2D tabular matrix.
     */
    public String generateNiftySectorMatrix(Collection<Stock> stocks) {
        if (stocks == null || stocks.isEmpty()) {
            return "No NIFTY 50 stock data available.";
        }
        TreeMap<String, List<Stock>> sectorGroups = new TreeMap<>();
        Iterator<Stock> it = stocks.iterator();
        while (it.hasNext()) {
            Stock s = it.next();
            String sector = s.getSector();
            List<Stock> group = sectorGroups.get(sector);
            if (group == null) {
                group = new ArrayList<Stock>();
                sectorGroups.put(sector, group);
            }
            group.add(s);
        }

        String[][] matrix = new String[sectorGroups.size()][4];
        int row = 0;
        for (Map.Entry<String, List<Stock>> entry : sectorGroups.entrySet()) {
            String sector = entry.getKey();
            List<Stock> group = entry.getValue();
            double sumChange = 0.0;
            Stock topMover = group.get(0);
            for (Stock s : group) {
                sumChange += s.getPercentChange();
                if (Math.abs(s.getPercentChange()) > Math.abs(topMover.getPercentChange())) {
                    topMover = s;
                }
            }
            double avgChg = sumChange / group.size();
            matrix[row][0] = sector;
            matrix[row][1] = String.valueOf(group.size());
            matrix[row][2] = String.format("%+.2f%%", avgChg);
            matrix[row][3] = String.format("%s (%+.2f%%)", topMover.getTicker(), topMover.getPercentChange());
            row++;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("\n===================== NIFTY 50 SECTOR OVERVIEW MATRIX =====================\n");
        sb.append(String.format("%-18s %-8s %-12s %-28s%n", "Sector", "Stocks", "Avg Chg %", "Most Active Mover"));
        sb.append("---------------------------------------------------------------------------\n");
        for (int r = 0; r < matrix.length; r++) {
            sb.append(String.format("%-18s %-8s %-12s %-28s%n",
                matrix[r][0], matrix[r][1], matrix[r][2], matrix[r][3]));
        }
        sb.append("===========================================================================\n");
        return sb.toString();
    }
}
