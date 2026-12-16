package tradesim.concurrency;

import tradesim.models.*;
import tradesim.services.OrderBookManager;
import tradesim.services.OrderMatchingEngine;
import tradesim.services.TradeSettlementService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

public class TradingBotWorker implements Runnable {
    private final User botUser;
    private final Map<String, Stock> marketQuotes;
    private final OrderBookManager bookManager;
    private final OrderMatchingEngine matchingEngine;
    private final TradeSettlementService settlementService;
    private final NotificationHub notificationHub;
    private final MarketEventBuffer eventBuffer;
    private final EngineControlMonitor controlMonitor;
    private final Random random = new Random();
    private volatile boolean running = true;

    public TradingBotWorker(User botUser, Map<String, Stock> marketQuotes, OrderBookManager bookManager,
            OrderMatchingEngine matchingEngine, TradeSettlementService settlementService,
            NotificationHub notificationHub, MarketEventBuffer eventBuffer,
            EngineControlMonitor controlMonitor) {
        this.botUser = botUser;
        this.marketQuotes = marketQuotes;
        this.bookManager = bookManager;
        this.matchingEngine = matchingEngine;
        this.settlementService = settlementService;
        this.notificationHub = notificationHub;
        this.eventBuffer = eventBuffer;
        this.controlMonitor = controlMonitor;
    }

    public void stop() {
        running = false;
    }

    @Override
    public void run() {
        List<String> tickers;
        synchronized (marketQuotes) {
            tickers = new ArrayList<String>(marketQuotes.keySet());
        }
        if (tickers.isEmpty())
            return;

        while (running && controlMonitor.isRunning() && !Thread.currentThread().isInterrupted()) {
            try {
                controlMonitor.awaitIfBotsPaused();
                if (!running || !controlMonitor.isRunning())
                    break;

                Thread.sleep(2200L + random.nextInt(2000));
                if (!running || !controlMonitor.isRunning() || controlMonitor.isBotsPaused())
                    continue;

                cancelExcessOpenOrder();
                placeRandomOrder(tickers);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception ignored) {
                // Keep bot worker alive if a transient validation/conflict happens
            }
        }
    }

    private void cancelExcessOpenOrder() {
        List<Order> openOrders = bookManager.getActiveOrdersForUser(botUser.getUserId());
        if (openOrders.size() > 12) {
            Order stale = openOrders.get(random.nextInt(openOrders.size()));
            matchingEngine.cancelUserOrder(botUser.getUserId(), stale.getTicker(), stale.getOrderId());
        }
    }

    private void placeRandomOrder(List<String> tickers) throws InterruptedException {
        String ticker = tickers.get(random.nextInt(tickers.size()));
        Stock stock = marketQuotes.get(ticker);
        if (stock == null)
            return;

        int qty = 5 + random.nextInt(20);
        double spreadPct = -0.008 + (0.016 * random.nextDouble());
        double limitPrice = Math.max(1.0, Stock.roundToTick(stock.getCurrentPrice() * (1.0 + spreadPct)));

        if (random.nextBoolean()) {
            double required = TradeSettlementService.calcReserveRequired(qty, limitPrice);
            if (botUser.getCashBalance() >= required) {
                String oid = matchingEngine.nextOrderId(OrderType.BUY);
                matchingEngine.submitOrder(new BuyOrder(oid, botUser.getUserId(), ticker,
                        OrderExecutionType.LIMIT, qty, limitPrice));
                emitBotEvent(String.format("BOT   | %s placed BUY %d %s @ Rs. %,.2f",
                        botUser.getUsername(), qty, ticker, limitPrice));
            }
        } else {
            PortfolioHolding holding = settlementService.getPortfolio(botUser.getUserId()).getHolding(ticker);
            if (holding != null && holding.getAvailableQuantity() >= qty) {
                String oid = matchingEngine.nextOrderId(OrderType.SELL);
                matchingEngine.submitOrder(new SellOrder(oid, botUser.getUserId(), ticker,
                        OrderExecutionType.LIMIT, qty, limitPrice));
                emitBotEvent(String.format("BOT   | %s placed SELL %d %s @ Rs. %,.2f",
                        botUser.getUsername(), qty, ticker, limitPrice));
            }
        }
    }

    private void emitBotEvent(String msg) throws InterruptedException {
        if (eventBuffer != null) {
            eventBuffer.produce(msg);
        } else if (notificationHub != null) {
            notificationHub.pushMarketEvent(msg);
        }
    }
}