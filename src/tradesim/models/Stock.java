package tradesim.models;

public class Stock {
    private final String ticker;
    private final String companyName;
    private final String exchange;
    private final String sector;
    private final double basePrice;
    private double currentPrice;
    private double dayHigh;
    private double dayLow;
    private long volume;
    private double volatility;

    public Stock(String ticker, String companyName, String exchange, double initialPrice) {
        this(ticker, companyName, exchange, "NIFTY 50",
             initialPrice, initialPrice, initialPrice, initialPrice, 0L, 0.015);
    }

    public Stock(String ticker, String companyName, String exchange, String sector,
                 double basePrice, double currentPrice, double dayHigh, double dayLow,
                 long volume, double volatility) {
        if (ticker == null || ticker.trim().isEmpty()) {
            throw new IllegalArgumentException("Ticker cannot be null or empty.");
        }
        if (basePrice <= 0.0 || currentPrice <= 0.0) {
            throw new IllegalArgumentException("Stock prices must be greater than 0.0.");
        }
        this.ticker = ticker.trim().toUpperCase();
        this.companyName = (companyName == null || companyName.trim().isEmpty()) ? this.ticker : companyName.trim();
        this.exchange = (exchange == null || exchange.trim().isEmpty()) ? "NSE" : exchange.trim().toUpperCase();
        this.sector = (sector == null || sector.trim().isEmpty()) ? "NIFTY 50" : sector.trim();
        this.basePrice = basePrice;
        this.currentPrice = currentPrice;
        this.dayHigh = Math.max(dayHigh, currentPrice);
        this.dayLow = (dayLow > 0.0) ? Math.min(dayLow, currentPrice) : currentPrice;
        this.volume = Math.max(0L, volume);
        this.volatility = (volatility > 0.0) ? volatility : 0.015;
    }

    public synchronized void updatePrice(double newPrice) {
        if (newPrice <= 0.0) return;
        this.currentPrice = newPrice;
        if (newPrice > dayHigh) dayHigh = newPrice;
        if (newPrice < dayLow) dayLow = newPrice;
    }

    public synchronized void addVolume(long tradedQty) {
        if (tradedQty > 0) {
            this.volume += tradedQty;
        }
    }

    public synchronized double getPercentChange() {
        return ((currentPrice - basePrice) / basePrice) * 100.0;
    }

    public String getTicker() { return ticker; }
    public String getCompanyName() { return companyName; }
    public String getExchange() { return exchange; }
    public String getSector() { return sector; }
    public double getBasePrice() { return basePrice; }
    public synchronized double getCurrentPrice() { return currentPrice; }
    public synchronized double getDayHigh() { return dayHigh; }
    public synchronized double getDayLow() { return dayLow; }
    public synchronized long getVolume() { return volume; }
    public synchronized double getVolatility() { return volatility; }

    /** Rounds a rupee amount to 2 decimal places using half-up precision. */
    public static double round2(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return 0.0;
        if (value >= 0.0) {
            return Math.round((value + 1e-9) * 100.0) / 100.0;
        }
        return -Math.round((-value + 1e-9) * 100.0) / 100.0;
    }

    /** Rounds a stock price to the nearest NSE Rs. 0.05 tick size. */
    public static double roundToTick(double price) {
        return Math.round(price * 20.0) / 20.0;
    }

    @Override
    public synchronized String toString() {
        return String.format("%s (%s - %s) | Live: Rs. %.2f | Chg: %+.2f%% | H: Rs. %.2f L: Rs. %.2f | Vol: %d",
            ticker, companyName, exchange, currentPrice, getPercentChange(), dayHigh, dayLow, volume);
    }
}
