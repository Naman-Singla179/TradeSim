package tradesim.strategy;

import tradesim.models.HistoricalCandle;
import tradesim.models.PortfolioHolding;

import java.util.List;

public class CustomRuleStrategy implements TradingStrategy {
    private final double buyDropPercent;
    private final double profitTargetPercent;
    private final double stopLossPercent;

    public CustomRuleStrategy(double buyDropPercent, double profitTargetPercent, double stopLossPercent) {
        if (buyDropPercent <= 0.0 || profitTargetPercent <= 0.0 || stopLossPercent <= 0.0) {
            throw new IllegalArgumentException("Drop %, Profit Target %, and Stop-Loss % must all be positive.");
        }
        this.buyDropPercent = buyDropPercent;
        this.profitTargetPercent = profitTargetPercent;
        this.stopLossPercent = stopLossPercent;
    }

    @Override
    public String getName() {
        return String.format("Custom Rule (Dip -%.1f%% | Target +%.1f%% | SL -%.1f%%)",
            buyDropPercent, profitTargetPercent, stopLossPercent);
    }

    @Override
    public Decision evaluate(List<HistoricalCandle> candles, int currentIndex, PortfolioHolding holding) {
        if (candles == null || currentIndex < 1 || currentIndex >= candles.size()) {
            return new Decision(TradeSignal.HOLD, "Waiting for previous candle");
        }

        double currentClose = candles.get(currentIndex).getClosePrice();
        double prevClose = candles.get(currentIndex - 1).getClosePrice();
        int heldQty = (holding == null) ? 0 : holding.getQuantity();

        if (heldQty > 0) {
            double avgBuy = holding.getAverageBuyPrice();
            if (avgBuy <= 0.0) {
                return new Decision(TradeSignal.HOLD, "Invalid average buy price");
            }
            double pnlPct = ((currentClose - avgBuy) / avgBuy) * 100.0;
            if (pnlPct >= profitTargetPercent) {
                return new Decision(TradeSignal.SELL,
                    String.format("Profit Target Hit: %+.2f%% >= +%.2f%%", pnlPct, profitTargetPercent));
            }
            if (pnlPct <= -stopLossPercent) {
                return new Decision(TradeSignal.SELL,
                    String.format("Stop-Loss Hit: %+.2f%% <= -%.2f%%", pnlPct, stopLossPercent));
            }
            return new Decision(TradeSignal.HOLD, String.format("Holding P&L: %+.2f%%", pnlPct));
        }

        if (prevClose <= 0.0) {
            return new Decision(TradeSignal.HOLD, "Waiting for valid reference close");
        }
        double stepChangePct = ((currentClose - prevClose) / prevClose) * 100.0;
        if (stepChangePct <= -buyDropPercent) {
            return new Decision(TradeSignal.BUY,
                String.format("Dip Triggered: %+.2f%% <= -%.2f%%", stepChangePct, buyDropPercent));
        }

        return new Decision(TradeSignal.HOLD, String.format("Step Change: %+.2f%%", stepChangePct));
    }
}
