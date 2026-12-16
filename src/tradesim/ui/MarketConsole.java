package tradesim.ui;

import tradesim.concurrency.NotificationHub;
import tradesim.models.*;
import tradesim.services.OrderBookManager;
import tradesim.services.PortfolioValuationService;

import java.util.*;

/** Console views for NIFTY 50 Market Watch, Level-2 Order Book Depth, and Live Feed. */
public class MarketConsole {
    private static final String[] SPOTLIGHT = {"RELIANCE", "TCS", "HDFCBANK", "INFY", "SBIN", "TATAMOTORS"};

    private final ConsolePrompt prompt;
    private final Map<String, Stock> marketQuotes;
    private final OrderBookManager bookManager;
    private final PortfolioValuationService valuationService;
    private final NotificationHub notificationHub;

    public MarketConsole(ConsolePrompt prompt, Map<String, Stock> marketQuotes,
                         OrderBookManager bookManager, PortfolioValuationService valuationService,
                         NotificationHub notificationHub) {
        this.prompt = prompt;
        this.marketQuotes = marketQuotes;
        this.bookManager = bookManager;
        this.valuationService = valuationService;
        this.notificationHub = notificationHub;
    }

    public void showMarketWatchMenu() {
        ConsolePrompt.printLines(
            "\n--- NIFTY 50 MARKET WATCH ---",
            "  1. Show All 50 NIFTY Stocks",
            "  2. Top 10 Gainers & Top 10 Losers",
            "  3. Search Stock by Ticker / Name / Sector",
            "  4. Sector Overview Matrix (Sorted TreeMap)",
            "  0. Back"
        );
        String ch = prompt.readText("Choice [0-4]: ");
        if (ch == null || "0".equals(ch)) return;

        List<Stock> list;
        synchronized (marketQuotes) { list = new ArrayList<Stock>(marketQuotes.values()); }
        Comparator<Stock> byTicker = new Comparator<Stock>() {
            @Override public int compare(Stock a, Stock b) { return a.getTicker().compareTo(b.getTicker()); }
        };

        if ("1".equals(ch)) {
            Collections.sort(list, byTicker);
            printStockTable("ALL NIFTY 50 STOCKS (NSE)", list);
        } else if ("2".equals(ch)) {
            Collections.sort(list, new Comparator<Stock>() {
                @Override public int compare(Stock a, Stock b) { return Double.compare(b.getPercentChange(), a.getPercentChange()); }
            });
            printStockTable("TOP 10 NIFTY GAINERS", list.subList(0, Math.min(10, list.size())));
            List<Stock> losers = new ArrayList<Stock>(list.subList(Math.max(0, list.size() - 10), list.size()));
            Collections.reverse(losers);
            printStockTable("TOP 10 NIFTY LOSERS", losers);
        } else if ("3".equals(ch)) {
            String query = prompt.readText("Enter Ticker or Keyword (e.g. RELIANCE, TATA, BANK): ");
            if (query == null) return;
            query = query.toUpperCase();
            List<Stock> matches = new ArrayList<Stock>();
            for (Stock s : list) {
                if (s.getTicker().contains(query)
                    || s.getCompanyName().toUpperCase().contains(query)
                    || s.getSector().toUpperCase().contains(query)) {
                    matches.add(s);
                }
            }
            Collections.sort(matches, byTicker);
            printStockTable("SEARCH RESULTS FOR '" + query + "'", matches);
        } else if ("4".equals(ch)) {
            System.out.println(valuationService.generateNiftySectorMatrix(list));
        } else {
            System.out.println("[!] Invalid choice.");
        }
    }

    private void printStockTable(String title, List<Stock> stocks) {
        System.out.println("\n=== " + title + " ===");
        if (stocks.isEmpty()) { System.out.println("  (No matching stocks found)"); return; }

        System.out.printf("%-12s %-32s %-14s %-9s %-14s %-14s %-10s%n",
            "Ticker", "Company Name", "Live Price", "Chg %", "Day High", "Day Low", "Book");
        System.out.println("--------------------------------------------------------------------------------------------------------------");
        for (Stock s : stocks) {
            OrderBook book = bookManager.getOrderBook(s.getTicker());
            String name = s.getCompanyName();
            if (name.length() > 30) name = name.substring(0, 29) + ".";
            System.out.printf("%-12s %-32s Rs. %,-10.2f %+7.2f%% Rs. %,-10.2f Rs. %,-10.2f B:%-2d|A:%-2d%n",
                s.getTicker(), name, s.getCurrentPrice(), s.getPercentChange(),
                s.getDayHigh(), s.getDayLow(), book.getBuyOrderCount(), book.getSellOrderCount());
        }
        System.out.println("==============================================================================================================");
    }

    public void showMarketDepth() {
        String raw = prompt.readTextOrDefault("\nEnter NIFTY 50 Ticker [Default: RELIANCE]: ", "RELIANCE");
        if (raw == null) return;
        String ticker = raw.toUpperCase();
        if (!bookManager.hasStock(ticker)) {
            System.out.println("[!] Ticker '" + ticker + "' is not registered in NIFTY 50.");
            return;
        }

        OrderBook book = bookManager.getOrderBook(ticker);
        Stock stock = marketQuotes.get(ticker);
        List<BuyOrder> bids = book.getTopBids(5);
        List<SellOrder> asks = book.getTopAsks(5);

        System.out.println("\n================ LEVEL-2 ORDER BOOK: " + ticker + " ================");
        System.out.printf("Company: %s | Sector: %s%n", stock.getCompanyName(), stock.getSector());
        System.out.printf("Live Price: Rs. %,.2f (%+.2f%%) | Volume: %,d%n",
            stock.getCurrentPrice(), stock.getPercentChange(), stock.getVolume());
        if (!bids.isEmpty() && !asks.isEmpty()) {
            double bestBid = bids.get(0).getLimitPrice();
            double bestAsk = asks.get(0).getLimitPrice();
            System.out.printf("Best Bid: Rs. %,.2f | Best Ask: Rs. %,.2f | Spread: Rs. %,.2f%n",
                bestBid, bestAsk, bestAsk - bestBid);
        }
        System.out.println("--------------------------------------------------------------------");
        printDepthSide("BIDS (Buy Orders - Max-Heap):", "  (No resting bids)", bids);
        System.out.println();
        printDepthSide("ASKS (Sell Orders - Min-Heap):", "  (No resting asks)", asks);
        System.out.println("====================================================================");
    }

    private void printDepthSide(String title, String emptyMsg, List<? extends Order> orders) {
        System.out.println(title);
        if (orders.isEmpty()) {
            System.out.println(emptyMsg);
            return;
        }
        for (Order o : orders) {
            System.out.printf("  [%s] %d shares @ Rs. %,.2f%n",
                o.getOrderId(), o.getRemainingQuantity(), o.getLimitPrice());
        }
    }

    public void showLiveFeed() {
        int cycles = prompt.readInt("\nWatch how many 2-second live market snapshots? [Default: 5]: ", 5);
        if (cycles <= 0) cycles = 5;

        System.out.println("\n================ LIVE NIFTY 50 TICKER & BOT STREAM ================");
        for (int i = 1; i <= cycles; i++) {
            StringBuilder bar = new StringBuilder(String.format("[Update %d/%d] ", i, cycles));
            for (int j = 0; j < SPOTLIGHT.length; j++) {
                Stock s = marketQuotes.get(SPOTLIGHT[j]);
                if (s != null) {
                    if (j > 0) bar.append(" | ");
                    bar.append(String.format("%s: %.2f (%+.2f%%)", s.getTicker(), s.getCurrentPrice(), s.getPercentChange()));
                }
            }
            System.out.println(bar);
            for (String event : notificationHub.getRecentMarketEvents(5)) System.out.println("   " + event);
            System.out.println("-------------------------------------------------------------------");

            if (i < cycles) {
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }
}
