package tradesim.concurrency;

import tradesim.dao.StockDAO;
import tradesim.models.Stock;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

public class MarketTickerTask implements Runnable {
    private final Map<String, Stock> marketQuotes;
    private final StockDAO stockDAO;
    private final NotificationHub notificationHub;
    private final MarketEventBuffer eventBuffer;
    private final EngineControlMonitor controlMonitor;
    private final Random random = new Random();
    private int cycleCounter = 0;

    public MarketTickerTask(Map<String, Stock> marketQuotes, StockDAO stockDAO, NotificationHub notificationHub,
            MarketEventBuffer eventBuffer, EngineControlMonitor controlMonitor) {
        this.marketQuotes = marketQuotes;
        this.stockDAO = stockDAO;
        this.notificationHub = notificationHub;
        this.eventBuffer = eventBuffer;
        this.controlMonitor = controlMonitor;
    }

    @Override
    public void run() {
        while (controlMonitor.isRunning() && !Thread.currentThread().isInterrupted()) {
            try {
                controlMonitor.awaitIfTickerPaused();
                if (!controlMonitor.isRunning())
                    break;

                Thread.sleep(3000);
                if (!controlMonitor.isRunning() || controlMonitor.isTickerPaused())
                    continue;

                tickOnce();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception ignored) {
                // Keep ticker thread alive on transient errors
            }
        }
    }

    public void tickOnce() throws InterruptedException {
        List<Stock> stocks;
        synchronized (marketQuotes) {
            stocks = new ArrayList<Stock>(marketQuotes.values());
        }
        if (stocks.isEmpty())
            return;

        for (Stock stock : stocks) {
            double vol = stock.getVolatility() * 0.45;
            double deltaPct = (-vol) + (2.0 * vol * random.nextDouble());
            double nextPrice = Math.max(1.0, Stock.roundToTick(stock.getCurrentPrice() * (1.0 + deltaPct)));
            stock.updatePrice(nextPrice);
        }

        Stock sample = stocks.get(random.nextInt(stocks.size()));
        String msg = String.format("TICK  | %s: Rs. %,.2f (%+.2f%%)",
                sample.getTicker(), sample.getCurrentPrice(), sample.getPercentChange());
        if (eventBuffer != null) {
            eventBuffer.produce(msg);
        } else if (notificationHub != null) {
            notificationHub.pushMarketEvent(msg);
        }

        cycleCounter++;
        if (stockDAO != null && cycleCounter % 5 == 0) {
            stockDAO.updateAllQuotes(stocks);
        }
    }
}