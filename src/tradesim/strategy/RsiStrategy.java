package tradesim.strategy;

import tradesim.models.HistoricalCandle;
import tradesim.models.PortfolioHolding;

import java.util.List;

public class RsiStrategy implements TradingStrategy {
    private final int period;
    private final double buyThreshold;
    private final double sellThreshold;

    public RsiStrategy(int period, double buyThreshold, double sellThreshold) {
        if (period < 2 || buyThreshold <= 0 || sellThreshold >= 100 || buyThreshold >= sellThreshold) {
            throw new IllegalArgumentException("Invalid RSI parameters. Require period >= 2 and 0 < buy < sell < 100.");
        }
        this.period = period;
        this.buyThreshold = buyThreshold;
        this.sellThreshold = sellThreshold;
    }

    @Override
    public String getName() {
        return String.format("RSI(%d) [Buy<%.0f / Sell>%.0f]", period, buyThreshold, sellThreshold);
    }

    @Override
    public Decision evaluate(List<HistoricalCandle> candles, int currentIndex, PortfolioHolding holding) {
        if (candles == null || currentIndex < period || currentIndex >= candles.size()) {
            return new Decision(TradeSignal.HOLD, "Warming up RSI period");
        }

        double gainSum = 0.0;
        double lossSum = 0.0;
        int start = currentIndex - period + 1;
        for (int i = start; i <= currentIndex; i++) {
            double change = candles.get(i).getClosePrice() - candles.get(i - 1).getClosePrice();
            if (change > 0.0) {
                gainSum += change;
            } else {
                lossSum += Math.abs(change);
            }
        }

        double avgGain = gainSum / period;
        double avgLoss = lossSum / period;
        double rsi;
        if (avgLoss == 0.0) {
            rsi = (avgGain == 0.0) ? 50.0 : 100.0;
        } else {
            double rs = avgGain / avgLoss;
            rsi = 100.0 - (100.0 / (1.0 + rs));
        }

        int heldQty = (holding == null) ? 0 : holding.getQuantity();
        if (rsi <= buyThreshold && heldQty == 0) {
            return new Decision(TradeSignal.BUY,
                String.format("RSI(%d)=%.2f <= %.2f (Oversold)", period, rsi, buyThreshold));
        }
        if (rsi >= sellThreshold && heldQty > 0) {
            return new Decision(TradeSignal.SELL,
                String.format("RSI(%d)=%.2f >= %.2f (Overbought)", period, rsi, sellThreshold));
        }
        return new Decision(TradeSignal.HOLD, String.format("RSI(%d)=%.2f", period, rsi));
    }
}
