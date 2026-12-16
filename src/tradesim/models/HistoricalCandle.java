package tradesim.models;

import java.sql.Date;

public class HistoricalCandle {
    private final String ticker;
    private final Date tradeDate;
    private final double openPrice;
    private final double highPrice;
    private final double lowPrice;
    private final double closePrice;
    private final long volume;

    public HistoricalCandle(String ticker, Date tradeDate, double openPrice, double highPrice,
            double lowPrice, double closePrice, long volume) {
        this.ticker = ticker.toUpperCase();
        this.tradeDate = tradeDate;
        this.openPrice = openPrice;
        this.highPrice = highPrice;
        this.lowPrice = lowPrice;
        this.closePrice = closePrice;
        this.volume = volume;
    }

    public String getTicker() {
        return ticker;
    }

    public Date getTradeDate() {
        return tradeDate;
    }

    public double getOpenPrice() {
        return openPrice;
    }

    public double getHighPrice() {
        return highPrice;
    }

    public double getLowPrice() {
        return lowPrice;
    }

    public double getClosePrice() {
        return closePrice;
    }

    public long getVolume() {
        return volume;
    }

    @Override
    public String toString() {
        return String.format("%s [%s] O:%.2f H:%.2f L:%.2f C:%.2f V:%d",
                ticker, tradeDate, openPrice, highPrice, lowPrice, closePrice, volume);
    }
}