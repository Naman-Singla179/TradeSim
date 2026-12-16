package tradesim.services;

import tradesim.dao.HistoricalDataDAO;
import tradesim.exceptions.DatabaseException;
import tradesim.models.*;
import tradesim.strategy.TradeSignal;
import tradesim.strategy.TradingStrategy;

import java.sql.Date;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;

public class StrategySimulationService {
    private static final int WARMUP_CANDLES = 60;
    private final HistoricalDataDAO historicalDataDAO;
    private int reportSeq = 100;

    public StrategySimulationService(HistoricalDataDAO historicalDataDAO) {
        this.historicalDataDAO = historicalDataDAO;
    }

    public synchronized void syncReportCounter(int maxExistingId) {
        if (maxExistingId > reportSeq) {
            reportSeq = maxExistingId;
        }
    }

    private synchronized int nextReportNumber() {
        return ++reportSeq;
    }

    public SimulationReport runHistoricalBacktest(User trader, List<String> tickers,
            Date fromDate, Date toDate,
            double startingCapital, int qtyPerTrade,
            TradingStrategy strategy, boolean printLive) {
        validateInputs(tickers, startingCapital, qtyPerTrade);
        if (fromDate == null || toDate == null || fromDate.after(toDate)) {
            throw new IllegalArgumentException("Invalid date range.");
        }

        List<String> uniqueTickers = deduplicateTickers(tickers);
        Date queryFrom = addDays(fromDate, -120);

        Map<String, List<HistoricalCandle>> seriesMap = new LinkedHashMap<String, List<HistoricalCandle>>();
        Map<String, Map<String, Integer>> dateIndexMap = new HashMap<String, Map<String, Integer>>();
        List<Date> timelineDates = new ArrayList<Date>();
        LinkedHashSet<String> seenDates = new LinkedHashSet<String>();

        for (String ticker : uniqueTickers) {
            List<HistoricalCandle> candles = historicalDataDAO.getCandles(ticker, queryFrom, toDate);
            if (candles.isEmpty())
                continue;

            seriesMap.put(ticker, candles);
            Map<String, Integer> idxByDate = new HashMap<String, Integer>(candles.size() * 2);
            for (int i = 0; i < candles.size(); i++) {
                HistoricalCandle c = candles.get(i);
                String key = c.getTradeDate().toString();
                idxByDate.put(key, Integer.valueOf(i));
                if (!c.getTradeDate().before(fromDate) && seenDates.add(key)) {
                    timelineDates.add(c.getTradeDate());
                }
            }
            dateIndexMap.put(ticker, idxByDate);
        }
        Collections.sort(timelineDates);

        if (timelineDates.isEmpty()) {
            throw new IllegalArgumentException("No NSE historical candles found for that date range.");
        }

        SimulationSession session = new SimulationSession(trader, startingCapital, 100);
        Map<String, Double> latestPrice = new LinkedHashMap<String, Double>();

        if (printLive) {
            System.out.println("\n[MySQL] Running Historical NSE Strategy Simulation...");
            System.out.println("--------------------------------------------------------------------------------");
        }

        for (Date date : timelineDates) {
            String dateKey = date.toString();
            for (String ticker : uniqueTickers) {
                List<HistoricalCandle> candles = seriesMap.get(ticker);
                Map<String, Integer> idxMap = dateIndexMap.get(ticker);
                if (candles == null || idxMap == null)
                    continue;
                Integer idxObj = idxMap.get(dateKey);
                if (idxObj == null)
                    continue;

                int idx = idxObj.intValue();
                HistoricalCandle candle = candles.get(idx);
                latestPrice.put(ticker, Double.valueOf(candle.getClosePrice()));

                PortfolioHolding holding = session.portfolio.getHolding(ticker);
                TradingStrategy.Decision decision = strategy.evaluate(candles, idx, holding);
                session.applyDecision(dateKey, ticker, candle.getClosePrice(), qtyPerTrade, decision, printLive);
            }
            session.updateDrawdown(latestPrice);
        }

        double buyHold = calculateBuyAndHold(seriesMap, timelineDates.get(0),
                timelineDates.get(timelineDates.size() - 1));
        String periodLabel = fromDate + " to " + toDate + " (" + timelineDates.size() + " NSE days)";
        return buildAndSaveReport(session, "HISTORICAL", uniqueTickers, strategy, periodLabel, latestPrice, buyHold);
    }

    public SimulationReport runLiveTickSimulation(User trader, List<String> tickers,
            Map<String, Stock> marketQuotes,
            int totalTicks, long tickIntervalMs,
            double startingCapital, int qtyPerTrade,
            TradingStrategy strategy, boolean printLive) {
        validateInputs(tickers, startingCapital, qtyPerTrade);
        if (totalTicks <= 0) {
            throw new IllegalArgumentException("Positive tick count is required.");
        }

        final List<String> uniqueTickers = deduplicateTickers(tickers);
        final Map<String, List<HistoricalCandle>> seriesMap = new LinkedHashMap<String, List<HistoricalCandle>>();
        final Map<String, Double> latestPrice = new LinkedHashMap<String, Double>();
        Map<String, Double> initialRefPrice = new LinkedHashMap<String, Double>();
        Date todaySql = addDays(new Date(System.currentTimeMillis()), 0);

        loadLiveWarmUp(uniqueTickers, marketQuotes, todaySql, seriesMap, latestPrice, initialRefPrice);

        final SimulationSession session = new SimulationSession(trader, startingCapital, 200);
        Random rnd = new Random();

        try {
            if (printLive) {
                System.out.printf("%n[MySQL] Loaded NSE reference warm-up candles for %d NIFTY ticker(s).%n",
                        uniqueTickers.size());
                System.out.printf("[SIM] Running %d live ticks from NSE reference data...%n", totalTicks);
                System.out.println("--------------------------------------------------------------------------------");
            }

            for (int tick = 1; tick <= totalTicks; tick++) {
                String tickLabel = String.format("Tick %02d", tick);
                Date tickDate = addDays(todaySql, tick);

                boolean anyTrade = false;
                for (String ticker : uniqueTickers) {
                    if (evaluateLiveTickerStep(ticker, marketQuotes, seriesMap, latestPrice,
                            session, strategy, tickDate, tickLabel, qtyPerTrade, printLive, rnd)) {
                        anyTrade = true;
                    }
                }

                if (printLive && !anyTrade) {
                    printHoldTickLine(tickLabel, uniqueTickers, latestPrice);
                }

                session.updateDrawdown(latestPrice);
                if (tick < totalTicks && tickIntervalMs > 0) {
                    Thread.sleep(tickIntervalMs);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        double avgBuyHold = computeAverageBuyHold(uniqueTickers, initialRefPrice, latestPrice);
        String periodLabel = totalTicks + " Live Ticks (from NSE Reference)";
        return buildAndSaveReport(session, "LIVE_TICK", uniqueTickers, strategy, periodLabel, latestPrice, avgBuyHold);
    }

    private void loadLiveWarmUp(List<String> tickers, Map<String, Stock> marketQuotes, Date todaySql,
            Map<String, List<HistoricalCandle>> seriesMap,
            Map<String, Double> latestPrice, Map<String, Double> initialRefPrice) {
        for (String ticker : tickers) {
            List<HistoricalCandle> warmUp = historicalDataDAO.getRecentCandles(ticker, WARMUP_CANDLES);
            Stock s = marketQuotes.get(ticker);
            double anchor;
            if (s != null) {
                anchor = s.getCurrentPrice();
                if (warmUp.isEmpty()) {
                    warmUp.add(new HistoricalCandle(ticker, todaySql, anchor, anchor, anchor, anchor, 500000L));
                }
            } else if (!warmUp.isEmpty()) {
                anchor = warmUp.get(warmUp.size() - 1).getClosePrice();
            } else {
                throw new IllegalArgumentException("Unknown ticker with no market quote or NSE history: " + ticker);
            }
            latestPrice.put(ticker, Double.valueOf(anchor));
            initialRefPrice.put(ticker, Double.valueOf(anchor));
            seriesMap.put(ticker, warmUp);
        }
    }

    private boolean evaluateLiveTickerStep(String ticker, Map<String, Stock> marketQuotes,
            Map<String, List<HistoricalCandle>> seriesMap,
            Map<String, Double> latestPrice, SimulationSession session,
            TradingStrategy strategy, Date tickDate, String tickLabel,
            int qtyPerTrade, boolean printLive, Random rnd) {
        List<HistoricalCandle> history = seriesMap.get(ticker);
        Stock stock = marketQuotes.get(ticker);
        Double lastVal = latestPrice.get(ticker);
        double prevClose = (lastVal != null) ? lastVal.doubleValue()
                : history.get(history.size() - 1).getClosePrice();
        double vol = (stock != null) ? stock.getVolatility() : 0.015;
        double pctMove = (-vol) + ((2.05 * vol) * rnd.nextDouble());
        double nextClose = Math.max(1.0, Stock.roundToTick(prevClose * (1.0 + pctMove)));

        HistoricalCandle nextCandle = new HistoricalCandle(
                ticker, tickDate, prevClose, Math.max(prevClose, nextClose),
                Math.min(prevClose, nextClose), nextClose, 450000L);
        history.add(nextCandle);
        latestPrice.put(ticker, Double.valueOf(nextClose));
        TradingStrategy.Decision decision = strategy.evaluate(
                history, history.size() - 1, session.portfolio.getHolding(ticker));
        return session.applyDecision(tickLabel, ticker, nextClose, qtyPerTrade, decision, printLive);
    }

    private SimulationReport buildAndSaveReport(SimulationSession session, String mode, List<String> tickers,
            TradingStrategy strategy, String periodLabel,
            Map<String, Double> latestPrice, double buyHoldPct) {
        double finalNetWorth = session.computeEquity(latestPrice);
        double returnPct = ((finalNetWorth - session.startingCapital) / session.startingCapital) * 100.0;
        String joinedTickers = joinTickers(tickers);
        long now = System.currentTimeMillis();

        SimulationReport report = createReport(
                "SIM-" + nextReportNumber(), session, mode, joinedTickers,
                strategy, periodLabel, finalNetWorth, returnPct, buyHoldPct, now);
        try {
            historicalDataDAO.saveSimulationReport(report);
        } catch (DatabaseException firstEx) {
            try {
                syncReportCounter(historicalDataDAO.getMaxNumericReportId());
                report = createReport(
                        "SIM-" + nextReportNumber(), session, mode, joinedTickers,
                        strategy, periodLabel, finalNetWorth, returnPct, buyHoldPct, now);
                historicalDataDAO.saveSimulationReport(report);
            } catch (RuntimeException retryEx) {
                System.err.println("[!] Warning: Could not save simulation report to MySQL: " + retryEx.getMessage());
            }
        }
        return report;
    }

    private SimulationReport createReport(String reportId, SimulationSession session, String mode,
            String joinedTickers, TradingStrategy strategy, String periodLabel,
            double finalNetWorth, double returnPct, double buyHoldPct, long now) {
        return new SimulationReport(
                reportId, session.trader.getUserId(), mode, joinedTickers,
                strategy.getName(), periodLabel, session.startingCapital,
                Stock.round2(finalNetWorth), Stock.round2(returnPct), session.trades.size(),
                session.winningSells, Stock.round2(session.maxDrawdownPct), Stock.round2(buyHoldPct),
                now, session.trades);
    }

    private void printHoldTickLine(String tickLabel, List<String> tickers, Map<String, Double> latestPrice) {
        if (tickers.size() > 4) {
            System.out.printf("[%s] Evaluated all %d tickers -> HOLD%n", tickLabel, tickers.size());
            return;
        }
        StringBuilder line = new StringBuilder("[").append(tickLabel).append("] ");
        for (int i = 0; i < tickers.size(); i++) {
            String t = tickers.get(i);
            if (i > 0)
                line.append(" | ");
            line.append(String.format("%s: Rs. %,.2f", t, latestPrice.get(t)));
        }
        line.append(" -> HOLD");
        System.out.println(line);
    }

    private void validateInputs(List<String> tickers, double startingCapital, int qtyPerTrade) {
        if (tickers == null || tickers.isEmpty()) {
            throw new IllegalArgumentException("At least one ticker must be selected.");
        }
        if (startingCapital <= 0.0 || qtyPerTrade <= 0) {
            throw new IllegalArgumentException("Starting capital and trade quantity must be positive.");
        }
    }

    private double calculateBuyAndHold(Map<String, List<HistoricalCandle>> seriesMap, Date start, Date end) {
        double totalPct = 0.0;
        int counted = 0;
        for (List<HistoricalCandle> candles : seriesMap.values()) {
            HistoricalCandle first = null, last = null;
            for (HistoricalCandle c : candles) {
                if (!c.getTradeDate().before(start) && first == null)
                    first = c;
                if (!c.getTradeDate().after(end))
                    last = c;
            }
            if (first != null && last != null && first.getClosePrice() > 0.0) {
                totalPct += ((last.getClosePrice() - first.getClosePrice()) / first.getClosePrice()) * 100.0;
                counted++;
            }
        }
        return (counted > 0) ? (totalPct / counted) : 0.0;
    }

    private double computeAverageBuyHold(List<String> tickers, Map<String, Double> startMap,
            Map<String, Double> endMap) {
        double sum = 0.0;
        for (String t : tickers) {
            double startP = startMap.containsKey(t) ? startMap.get(t).doubleValue() : 1.0;
            double endP = endMap.containsKey(t) ? endMap.get(t).doubleValue() : startP;
            sum += ((endP - startP) / startP) * 100.0;
        }
        return sum / tickers.size();
    }

    private List<String> deduplicateTickers(List<String> tickers) {
        LinkedHashSet<String> set = new LinkedHashSet<String>();
        for (String t : tickers) {
            if (t != null && !t.trim().isEmpty())
                set.add(t.trim().toUpperCase());
        }
        return new ArrayList<String>(set);
    }

    private String joinTickers(List<String> tickers) {
        if (tickers.size() >= 45)
            return "NIFTY 50 (" + tickers.size() + " stocks)";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < tickers.size(); i++) {
            if (i > 0)
                sb.append(",");
            sb.append(tickers.get(i));
        }
        if (sb.length() > 250) {
            return "NIFTY BASKET (" + tickers.size() + " stocks)";
        }
        return sb.toString();
    }

    private static Date addDays(Date base, int deltaDays) {
        Calendar cal = Calendar.getInstance();
        cal.setTime(base);
        if (deltaDays != 0)
            cal.add(Calendar.DAY_OF_MONTH, deltaDays);
        return toSqlDate(cal);
    }

    private static Date toSqlDate(Calendar cal) {
        return Date.valueOf(String.format("%04d-%02d-%02d",
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH)));
    }

    private static class SimulationSession {
        final User trader;
        final User simUser;
        final Portfolio portfolio;
        final double startingCapital;
        final List<SimulationReport.SimulatedTrade> trades = new ArrayList<SimulationReport.SimulatedTrade>();
        int orderNum;
        int winningSells = 0;
        double peakEquity;
        double maxDrawdownPct = 0.0;

        SimulationSession(User trader, double startingCapital, int startingOrderNum) {
            this.trader = trader;
            this.startingCapital = startingCapital;
            this.simUser = new User("SIM-USR", trader.getUsername(), startingCapital);
            this.portfolio = new Portfolio("SIM-USR");
            this.orderNum = startingOrderNum;
            this.peakEquity = startingCapital;
        }

        boolean applyDecision(String stepLabel, String ticker, double price, int targetQty,
                TradingStrategy.Decision decision, boolean printLive) {
            SimulationReport.SimulatedTrade trade = null;
            if (decision.getSignal() == TradeSignal.BUY) {
                trade = buy(stepLabel, ticker, targetQty, price, decision.getReason());
            } else if (decision.getSignal() == TradeSignal.SELL) {
                trade = sell(stepLabel, ticker, price, decision.getReason());
                if (trade != null && trade.getTradePnL() > 0.0)
                    winningSells++;
            }
            if (trade == null)
                return false;

            trades.add(trade);
            if (printLive)
                printTradeLine(trade);
            return true;
        }

        private SimulationReport.SimulatedTrade buy(String stepLabel, String ticker, int targetQty,
                double price, String reason) {
            double perShareWithFee = price * (1.0 + TradeSettlementService.BROKERAGE_RATE);
            int qty = Math.min(targetQty, (int) Math.floor(simUser.getCashBalance() / perShareWithFee));
            if (qty <= 0)
                return null;

            double tv = TradeSettlementService.calcTradeValue(qty, price);
            double fee = TradeSettlementService.calcBrokerage(tv);
            simUser.debit(Stock.round2(tv + fee));
            portfolio.recordBuy(ticker, qty, price);
            return new SimulationReport.SimulatedTrade(
                    stepLabel, "ORD-SIM-" + (++orderNum), ticker, OrderType.BUY,
                    qty, price, 0.0, simUser.getCashBalance(), reason);
        }

        private SimulationReport.SimulatedTrade sell(String stepLabel, String ticker, double price, String reason) {
            PortfolioHolding holding = portfolio.getHolding(ticker);
            if (holding == null || holding.getQuantity() <= 0)
                return null;

            int qty = holding.getQuantity();
            double avgBuy = holding.getAverageBuyPrice();
            double tv = TradeSettlementService.calcTradeValue(qty, price);
            double fee = TradeSettlementService.calcBrokerage(tv);
            double proceeds = Stock.round2(Math.max(0.0, tv - fee));
            double pnl = Stock.round2(((price - avgBuy) * qty) - fee);

            portfolio.recordSell(ticker, qty, price);
            if (proceeds > 0.0)
                simUser.credit(proceeds);
            return new SimulationReport.SimulatedTrade(
                    stepLabel, "ORD-SIM-" + (++orderNum), ticker, OrderType.SELL,
                    qty, price, pnl, simUser.getCashBalance(), reason);
        }

        double computeEquity(Map<String, Double> latestPrice) {
            double total = simUser.getCashBalance();
            for (PortfolioHolding h : portfolio.getHoldings().values()) {
                if (h.getQuantity() > 0) {
                    Double p = latestPrice.get(h.getTicker());
                    total += h.getQuantity() * ((p != null) ? p.doubleValue() : h.getAverageBuyPrice());
                }
            }
            return total;
        }

        void updateDrawdown(Map<String, Double> latestPrice) {
            double equity = computeEquity(latestPrice);
            if (equity > peakEquity)
                peakEquity = equity;
            double dd = (peakEquity > 0.0) ? ((peakEquity - equity) / peakEquity) * 100.0 : 0.0;
            if (dd > maxDrawdownPct)
                maxDrawdownPct = dd;
        }

        private void printTradeLine(SimulationReport.SimulatedTrade t) {
            if (t.getSide() == OrderType.BUY) {
                System.out.printf("[%s] >>> BUY  %d %-10s @ Rs. %,.2f | %s%n",
                        t.getStepLabel(), t.getQuantity(), t.getTicker(), t.getPrice(), t.getOrderId());
                System.out.printf("          Reason: %s | Cash Left: Rs. %,.2f%n",
                        t.getReason(), t.getCashAfter());
            } else {
                System.out.printf("[%s] >>> SELL %d %-10s @ Rs. %,.2f | %s%n",
                        t.getStepLabel(), t.getQuantity(), t.getTicker(), t.getPrice(), t.getOrderId());
                System.out.printf("          Reason: %s | Trade P&L: Rs. %+,.2f | Cash: Rs. %,.2f%n",
                        t.getReason(), t.getTradePnL(), t.getCashAfter());
            }
        }
    }
}