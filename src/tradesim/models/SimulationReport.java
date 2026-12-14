package tradesim.models;

import java.util.ArrayList;
import java.util.List;

public class SimulationReport {
    public static class SimulatedTrade {
        private final String stepLabel;
        private final String orderId;
        private final String ticker;
        private final OrderType side;
        private final int quantity;
        private final double price;
        private final double tradePnL;
        private final double cashAfter;
        private final String reason;

        public SimulatedTrade(String stepLabel, String orderId, String ticker, OrderType side,
                              int quantity, double price, double tradePnL,
                              double cashAfter, String reason) {
            this.stepLabel = stepLabel;
            this.orderId = orderId;
            this.ticker = ticker;
            this.side = side;
            this.quantity = quantity;
            this.price = price;
            this.tradePnL = tradePnL;
            this.cashAfter = cashAfter;
            this.reason = reason;
        }

        public String getStepLabel() { return stepLabel; }
        public String getOrderId() { return orderId; }
        public String getTicker() { return ticker; }
        public OrderType getSide() { return side; }
        public int getQuantity() { return quantity; }
        public double getPrice() { return price; }
        public double getTradePnL() { return tradePnL; }
        public double getCashAfter() { return cashAfter; }
        public String getReason() { return reason; }
    }

    private final String reportId;
    private final String userId;
    private final String mode;
    private final String tickers;
    private final String strategyName;
    private final String periodLabel;
    private final double startingCapital;
    private final double finalNetWorth;
    private final double returnPercent;
    private final int totalTrades;
    private final int winningTrades;
    private final double maxDrawdownPercent;
    private final double buyAndHoldReturnPercent;
    private final long createdAt;
    private final List<SimulatedTrade> trades;

    public SimulationReport(String reportId, String userId, String mode, String tickers,
                            String strategyName, String periodLabel, double startingCapital,
                            double finalNetWorth, double returnPercent, int totalTrades,
                            int winningTrades, double maxDrawdownPercent,
                            double buyAndHoldReturnPercent, long createdAt,
                            List<SimulatedTrade> trades) {
        this.reportId = reportId;
        this.userId = userId;
        this.mode = mode;
        this.tickers = tickers;
        this.strategyName = strategyName;
        this.periodLabel = periodLabel;
        this.startingCapital = startingCapital;
        this.finalNetWorth = finalNetWorth;
        this.returnPercent = returnPercent;
        this.totalTrades = totalTrades;
        this.winningTrades = winningTrades;
        this.maxDrawdownPercent = maxDrawdownPercent;
        this.buyAndHoldReturnPercent = buyAndHoldReturnPercent;
        this.createdAt = createdAt;
        this.trades = (trades == null) ? new ArrayList<>() : new ArrayList<>(trades);
    }

    public String getReportId() { return reportId; }
    public String getUserId() { return userId; }
    public String getMode() { return mode; }
    public String getTickers() { return tickers; }
    public String getStrategyName() { return strategyName; }
    public String getPeriodLabel() { return periodLabel; }
    public double getStartingCapital() { return startingCapital; }
    public double getFinalNetWorth() { return finalNetWorth; }
    public double getReturnPercent() { return returnPercent; }
    public int getTotalTrades() { return totalTrades; }
    public int getWinningTrades() { return winningTrades; }
    public double getMaxDrawdownPercent() { return maxDrawdownPercent; }
    public long getCreatedAt() { return createdAt; }

    public int getClosedSellTradesCount() {
        int count = 0;
        for (SimulatedTrade t : trades) {
            if (t.getSide() == OrderType.SELL) count++;
        }
        return count;
    }

    public String toFormattedSummary() {
        StringBuilder sb = new StringBuilder();
        int sellCount = getClosedSellTradesCount();
        double winRate = (sellCount > 0) ? (winningTrades * 100.0 / sellCount) : 0.0;
        double netProfit = finalNetWorth - startingCapital;

        sb.append("\n======================== STRATEGY SIMULATION REPORT ========================\n");
        sb.append(String.format("  Report ID         : %s [%s]%n", reportId, mode));
        sb.append(String.format("  Ticker(s)         : %s%n", tickers));
        sb.append(String.format("  Strategy          : %s%n", strategyName));
        sb.append(String.format("  Period            : %s%n", periodLabel));
        sb.append("----------------------------------------------------------------------------\n");
        sb.append(String.format("  Starting Capital  : Rs. %,.2f%n", startingCapital));
        sb.append(String.format("  Final Net Worth   : Rs. %,.2f%n", finalNetWorth));
        sb.append(String.format("  Net Profit / Loss : Rs. %+,.2f (%+.2f%%)%n", netProfit, returnPercent));
        if (!Double.isNaN(buyAndHoldReturnPercent)) {
            sb.append(String.format("  Buy & Hold Return : %+.2f%% (Diff: %+.2f%%)%n",
                buyAndHoldReturnPercent, (returnPercent - buyAndHoldReturnPercent)));
        }
        sb.append(String.format("  Orders Executed   : %d total (%d closed exits | Wins: %d | Win Rate: %.1f%%)%n",
            totalTrades, sellCount, winningTrades, winRate));
        sb.append(String.format("  Max Drawdown      : -%.2f%%%n", maxDrawdownPercent));
        sb.append("============================================================================\n");
        return sb.toString();
    }
}
