package tradesim.strategy;

import tradesim.models.HistoricalCandle;
import tradesim.models.PortfolioHolding;

import java.util.List;

public interface TradingStrategy {
    class Decision {
        private final TradeSignal signal;
        private final String reason;

        public Decision(TradeSignal signal, String reason) {
            this.signal = signal;
            this.reason = reason;
        }

        public TradeSignal getSignal() { return signal; }
        public String getReason() { return reason; }
    }

    String getName();

    Decision evaluate(List<HistoricalCandle> candles, int currentIndex, PortfolioHolding holding);
}
