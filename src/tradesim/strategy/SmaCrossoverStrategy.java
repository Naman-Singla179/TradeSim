package tradesim.strategy;

import tradesim.models.HistoricalCandle;
import tradesim.models.PortfolioHolding;

import java.util.List;

public class SmaCrossoverStrategy implements TradingStrategy {
    private final int shortWindow;
    private final int longWindow;

    public SmaCrossoverStrategy(int shortWindow, int longWindow) {
        if (shortWindow < 1 || longWindow <= shortWindow) {
            throw new IllegalArgumentException("Require 1 <= shortWindow < longWindow.");
        }
        this.shortWindow = shortWindow;
        this.longWindow = longWindow;
    }

    @Override
    public String getName() {
        return String.format("SMA Crossover (%d / %d)", shortWindow, longWindow);
    }

    @Override
    public Decision evaluate(List<HistoricalCandle> candles, int currentIndex, PortfolioHolding holding) {
        if (candles == null || currentIndex < longWindow || currentIndex >= candles.size()) {
            return new Decision(TradeSignal.HOLD, "Warming up SMA windows");
        }

        double prevShort = calculateSma(candles, currentIndex - 1, shortWindow);
        double prevLong = calculateSma(candles, currentIndex - 1, longWindow);
        double currShort = calculateSma(candles, currentIndex, shortWindow);
        double currLong = calculateSma(candles, currentIndex, longWindow);

        int heldQty = (holding == null) ? 0 : holding.getQuantity();

        if (prevShort <= prevLong && currShort > currLong && heldQty == 0) {
            return new Decision(TradeSignal.BUY,
                String.format("SMA(%d)=%.2f crossed ABOVE SMA(%d)=%.2f", shortWindow, currShort, longWindow, currLong));
        }

        if (prevShort >= prevLong && currShort < currLong && heldQty > 0) {
            return new Decision(TradeSignal.SELL,
                String.format("SMA(%d)=%.2f crossed BELOW SMA(%d)=%.2f", shortWindow, currShort, longWindow, currLong));
        }

        return new Decision(TradeSignal.HOLD,
            String.format("SMA(%d)=%.2f | SMA(%d)=%.2f", shortWindow, currShort, longWindow, currLong));
    }

    private double calculateSma(List<HistoricalCandle> candles, int endIndex, int window) {
        double sum = 0.0;
        int start = endIndex - window + 1;
        for (int i = start; i <= endIndex; i++) {
            sum += candles.get(i).getClosePrice();
        }
        return sum / window;
    }
}
