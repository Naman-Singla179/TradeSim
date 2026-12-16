package tradesim.strategy;

import tradesim.models.HistoricalCandle;
import tradesim.models.PortfolioHolding;

import java.util.List;

/**
 * Contract for algorithmic trading strategies evaluated over historical or simulated candle series.
 */
public interface TradingStrategy {

    /** Immutable decision returned for a single candle evaluation. */
    class Decision {
        private final TradeSignal signal;
        private final String reason;

        public Decision(TradeSignal signal, String reason) {
            this.signal = (signal == null) ? TradeSignal.HOLD : signal;
            this.reason = (reason == null) ? "" : reason;
        }

        public static Decision buy(String reason) {
            return new Decision(TradeSignal.BUY, reason);
        }

        public static Decision sell(String reason) {
            return new Decision(TradeSignal.SELL, reason);
        }

        public static Decision hold(String reason) {
            return new Decision(TradeSignal.HOLD, reason);
        }

        public TradeSignal getSignal() {
            return signal;
        }

        public String getReason() {
            return reason;
        }
    }

    /** Returns the human-readable strategy name stored in simulation reports. */
    String getName();

    /** Evaluates the strategy at index currentIndex of candles given the current position holding. */
    Decision evaluate(List<HistoricalCandle> candles, int currentIndex, PortfolioHolding currentHolding);
}
