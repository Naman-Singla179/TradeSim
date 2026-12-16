package tradesim.concurrency;

import tradesim.dao.StockDAO;
import tradesim.models.Stock;
import tradesim.models.User;
import tradesim.services.OrderBookManager;
import tradesim.services.OrderMatchingEngine;
import tradesim.services.TradeSettlementService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class EngineCoordinator {
    private final EngineControlMonitor controlMonitor = new EngineControlMonitor();
    private final MarketEventBuffer eventBuffer = new MarketEventBuffer(64);
    private final MarketTickerTask tickerTask;
    private final StopLossMonitorTask stopLossMonitor;
    private final StockDAO stockDAO;
    private final Map<String, Stock> marketQuotes;
    private final List<TradingBotWorker> botWorkers = new ArrayList<>();
    private final List<Thread> threads = new ArrayList<>();

    public EngineCoordinator(List<User> botUsers, Map<String, Stock> marketQuotes,
            OrderBookManager bookManager, OrderMatchingEngine matchingEngine,
            TradeSettlementService settlementService, StockDAO stockDAO,
            StopLossMonitorTask stopLossMonitor, NotificationHub notificationHub) {
        this.stockDAO = stockDAO;
        this.marketQuotes = marketQuotes;
        this.stopLossMonitor = stopLossMonitor;
        this.tickerTask = new MarketTickerTask(marketQuotes, stockDAO, notificationHub, eventBuffer, controlMonitor);

        addDaemonThread(
                createEventDispatcherLoop(notificationHub),
                "MarketEventDispatcher-Thread", Thread.NORM_PRIORITY - 1);
        addDaemonThread(tickerTask, "MarketTicker-Thread", Thread.NORM_PRIORITY);
        addDaemonThread(createStopLossLoop(stopLossMonitor), "StopLossMonitor-Thread", Thread.NORM_PRIORITY + 1);

        for (User bot : botUsers) {
            TradingBotWorker worker = new TradingBotWorker(
                    bot, marketQuotes, bookManager, matchingEngine,
                    settlementService, notificationHub, eventBuffer, controlMonitor);
            botWorkers.add(worker);
            addDaemonThread(worker, bot.getUsername() + "-Thread", Thread.MIN_PRIORITY + 2);
        }
    }

    private void addDaemonThread(Runnable task, String name, int priority) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.setPriority(priority);
        threads.add(thread);
    }

    private Runnable createEventDispatcherLoop(final NotificationHub hub) {
        return new Runnable() {
            @Override
            public void run() {
                while (controlMonitor.isRunning() && !Thread.currentThread().isInterrupted()) {
                    try {
                        String event = eventBuffer.consume();
                        if (event == null)
                            break;
                        hub.pushMarketEvent(event);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        };
    }

    private Runnable createStopLossLoop(final StopLossMonitorTask monitor) {
        return new Runnable() {
            @Override
            public void run() {
                while (controlMonitor.isRunning() && !Thread.currentThread().isInterrupted()) {
                    try {
                        monitor.run();
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        };
    }

    public void start() {
        for (Thread t : threads) {
            t.start();
        }
    }

    public boolean toggleBotsPaused() {
        return controlMonitor.toggleBotsPaused();
    }

    public boolean toggleTickerPaused() {
        return controlMonitor.toggleTickerPaused();
    }

    public boolean isBotsPaused() {
        return controlMonitor.isBotsPaused();
    }

    public boolean isTickerPaused() {
        return controlMonitor.isTickerPaused();
    }

    public int getActiveThreadCount() {
        int alive = 0;
        for (Thread t : threads) {
            if (t.isAlive())
                alive++;
        }
        return alive;
    }

    public List<String> getThreadSnapshots() {
        List<String> info = new ArrayList<>();
        for (Thread t : threads) {
            info.add(String.format("%-28s | State: %-13s | Priority: %d | Daemon: %s",
                    t.getName(), t.getState(), t.getPriority(), t.isDaemon()));
        }
        return info;
    }

    public void shutdown() {
        for (TradingBotWorker w : botWorkers) {
            w.stop();
        }
        controlMonitor.shutdown();
        eventBuffer.shutdown();
        for (Thread t : threads) {
            t.interrupt();
        }
        for (Thread t : threads) {
            try {
                t.join(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        try {
            if (stockDAO != null && marketQuotes != null) {
                stockDAO.updateAllQuotes(marketQuotes.values());
            }
        } catch (Exception ignored) {
        }
    }
}