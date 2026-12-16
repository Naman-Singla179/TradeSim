package tradesim.ui;

import tradesim.dao.HistoricalDataDAO;
import tradesim.models.*;
import tradesim.services.StrategySimulationService;
import tradesim.strategy.*;

import java.sql.Date;
import java.util.*;

/** Console wizard for Historical NSE Backtests, Live-Tick Simulations, and Saved Reports. */
public class StrategyConsole {
    private final ConsolePrompt prompt;
    private final Map<String, Stock> marketQuotes;
    private final HistoricalDataDAO historicalDataDAO;
    private final StrategySimulationService simulationService;

    public StrategyConsole(ConsolePrompt prompt, Map<String, Stock> marketQuotes,
                           HistoricalDataDAO historicalDataDAO, StrategySimulationService simulationService) {
        this.prompt = prompt;
        this.marketQuotes = marketQuotes;
        this.historicalDataDAO = historicalDataDAO;
        this.simulationService = simulationService;
    }

    public void showSimulatorMenu(User activeUser) {
        ConsolePrompt.printLines(
            "\n================ STRATEGY SIMULATOR (NIFTY 50 + NSE DATA) ================",
            "  1. Historical NSE Date-Range Simulation (MySQL Past Candles)",
            "  2. Live Ticking Simulation (NSE Reference Warm-Up -> Ticks Forward)",
            "  3. View My Past Strategy Simulation Reports",
            "  0. Back",
            "--------------------------------------------------------------------------"
        );
        String mode = prompt.readText("Select [0-3]: ");
        if (mode == null || "0".equals(mode)) return;
        if ("3".equals(mode)) { showAndManageSavedReports(activeUser); return; }
        if (!"1".equals(mode) && !"2".equals(mode)) { System.out.println("[!] Invalid option."); return; }

        String rawTickers = prompt.readTextOrDefault("Enter NIFTY 50 Ticker(s) (e.g. RELIANCE or RELIANCE,TCS or ALL) [Default: RELIANCE]: ", "RELIANCE");
        if (rawTickers == null) return;
        List<String> tickers = parseTickerSelection(rawTickers.toUpperCase());
        if (tickers.isEmpty()) { System.out.println("[!] No valid NIFTY 50 tickers entered."); return; }

        double startingCapital = prompt.readDouble("Starting Simulation Capital (Rs.) [Default: 200000]: ", 200000.0);
        if (startingCapital <= 0.0) { System.out.println("[!] Starting capital must be positive."); return; }

        int qtyPerTrade = prompt.readInt("Target Shares per BUY Trade [Default: 15]: ", 15);
        if (qtyPerTrade <= 0) { System.out.println("[!] Trade quantity must be positive."); return; }

        TradingStrategy strategy = promptUserStrategy();
        if (strategy == null) return;

        try {
            String previewTicker = tickers.get(0);
            List<HistoricalCandle> recent = historicalDataDAO.getRecentCandles(previewTicker, 5);
            if (!recent.isEmpty()) {
                System.out.println("\nRecent NSE Reference Candles (" + previewTicker + "):");
                for (HistoricalCandle c : recent) System.out.println("  " + c);
            }

            if ("1".equals(mode)) {
                Date[] avail = historicalDataDAO.getAvailableDateRange(previewTicker);
                if (avail == null) { System.out.println("[!] No historical NSE candles found in MySQL for " + previewTicker); return; }
                System.out.printf("Available NSE History in MySQL for %s: %s to %s%n", previewTicker, avail[0], avail[1]);
                Date fromDate = prompt.readDate("From Date (YYYY-MM-DD) [Enter for " + avail[0] + "]: ", avail[0]);
                Date toDate = prompt.readDate("To Date (YYYY-MM-DD)   [Enter for " + avail[1] + "]: ", avail[1]);
                SimulationReport report = simulationService.runHistoricalBacktest(
                    activeUser, tickers, fromDate, toDate, startingCapital, qtyPerTrade, strategy, true);
                System.out.println(report.toFormattedSummary());
            } else {
                int ticks = prompt.readInt("Number of Ticks in Simulation Period [Default: 20]: ", 20);
                if (ticks <= 0) { System.out.println("[!] Number of ticks must be positive."); return; }
                long intervalMs = prompt.readInt("Delay per Tick in ms (0=instant, 500=live feel) [Default: 400]: ", 400);
                if (intervalMs < 0) intervalMs = 400;
                SimulationReport report = simulationService.runLiveTickSimulation(
                    activeUser, tickers, marketQuotes, ticks, intervalMs, startingCapital, qtyPerTrade, strategy, true);
                System.out.println(report.toFormattedSummary());
            }
        } catch (IllegalArgumentException e) {
            System.out.println("[!] Simulation Error: " + e.getMessage());
        }
    }

    private void showAndManageSavedReports(User activeUser) {
        List<SimulationReport> reports = historicalDataDAO.loadSimulationReports(activeUser.getUserId(), 15);
        System.out.println("\n=== SAVED STRATEGY SIMULATION REPORTS ===");
        if (reports.isEmpty()) { System.out.println("  (No simulation reports saved yet)"); return; }

        for (SimulationReport rep : reports) {
            System.out.printf("[%s] %-10s | %-28s | %-18s | Return: %+6.2f%% | Trades: %2d | DD: -%.2f%%%n",
                rep.getReportId(), rep.getMode(), rep.getStrategyName(),
                rep.getTickers(), rep.getReturnPercent(), rep.getTotalTrades(), rep.getMaxDrawdownPercent());
        }

        String delId = prompt.readText("\nEnter Report ID to DELETE from MySQL (or press Enter to go back): ");
        if (delId != null && !delId.isEmpty()) {
            if (historicalDataDAO.deleteSimulationReport(delId, activeUser.getUserId())) {
                System.out.println("[MySQL] Report " + delId + " deleted successfully.");
            } else {
                System.out.println("[!] Report ID not found for your account.");
            }
        }
    }

    private TradingStrategy promptUserStrategy() {
        ConsolePrompt.printLines(
            "\nChoose Trading Strategy:",
            "  1. SMA Crossover (Short Moving Avg vs Long Moving Avg)",
            "  2. RSI Mean Reversion (Oversold BUY / Overbought SELL)",
            "  3. Custom Rule (% Dip Entry + Profit Target % / Stop-Loss %)"
        );
        String ch = prompt.readText("Select Strategy [1-3]: ");
        if (ch == null) return null;

        try {
            if ("1".equals(ch)) {
                int shortWindow = prompt.readInt("Short SMA Window [Default: 5]: ", 5);
                int longWindow = prompt.readInt("Long SMA Window  [Default: 20]: ", 20);
                return new SmaCrossoverStrategy(shortWindow, longWindow);
            } else if ("2".equals(ch)) {
                int period = prompt.readInt("RSI Period [Default: 14]: ", 14);
                double buyRsi = prompt.readDouble("Buy when RSI <= [Default: 35]: ", 35.0);
                double sellRsi = prompt.readDouble("Sell when RSI >= [Default: 65]: ", 65.0);
                return new RsiStrategy(period, buyRsi, sellRsi);
            } else if ("3".equals(ch)) {
                double dropPct = prompt.readDouble("Buy when single-step drop >= % [Default: 1.5]: ", 1.5);
                double profitPct = prompt.readDouble("Sell at Profit Target % [Default: 4.0]: ", 4.0);
                double stopLossPct = prompt.readDouble("Sell at Stop-Loss % [Default: 2.5]: ", 2.5);
                return new CustomRuleStrategy(dropPct, profitPct, stopLossPct);
            }
            System.out.println("[!] Invalid strategy option.");
            return null;
        } catch (IllegalArgumentException e) {
            System.out.println("[!] Invalid strategy parameters: " + e.getMessage());
            return null;
        }
    }

    private List<String> parseTickerSelection(String input) {
        if ("ALL".equalsIgnoreCase(input)) {
            List<String> all;
            synchronized (marketQuotes) { all = new ArrayList<String>(marketQuotes.keySet()); }
            Collections.sort(all);
            return all;
        }

        List<String> selected = new ArrayList<String>();
        for (String part : input.split(",")) {
            String sym = part.trim().toUpperCase();
            if (marketQuotes.containsKey(sym) && !selected.contains(sym)) selected.add(sym);
        }
        return selected;
    }
}
