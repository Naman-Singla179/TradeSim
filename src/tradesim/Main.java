package tradesim;

import tradesim.concurrency.*;
import tradesim.config.DatabaseManager;
import tradesim.dao.*;
import tradesim.exceptions.*;
import tradesim.models.*;
import tradesim.services.*;
import tradesim.ui.*;

import java.util.*;

public class Main {
    private static final String[] BOT_NAMES = {"Bot-Alpha", "Bot-Beta", "Bot-Gamma"};

    private final ConsolePrompt prompt;
    private final UserDAO userDAO = new UserDAO();
    private final StockDAO stockDAO = new StockDAO();
    private final PortfolioDAO portfolioDAO = new PortfolioDAO();
    private final OrderDAO orderDAO = new OrderDAO();
    private final TransactionDAO transactionDAO = new TransactionDAO();
    private final HistoricalDataDAO historicalDataDAO = new HistoricalDataDAO();

    private final OrderBookManager bookManager = new OrderBookManager();
    private final TradeSettlementService settlementService = new TradeSettlementService();
    private final OrderMatchingEngine matchingEngine = new OrderMatchingEngine(bookManager, settlementService);
    private final PortfolioValuationService valuationService = new PortfolioValuationService();
    private final AuthService authService = new AuthService(userDAO, portfolioDAO, settlementService);
    private final StrategySimulationService simulationService = new StrategySimulationService(historicalDataDAO);
    private final NotificationHub notificationHub = new NotificationHub();
    private final Map<String, Stock> marketQuotes = Collections.synchronizedMap(new HashMap<String, Stock>());

    private StopLossMonitorTask stopLossMonitor;
    private EngineCoordinator engineCoordinator;
    private MarketConsole marketConsole;
    private OrderConsole orderConsole;
    private StrategyConsole strategyConsole;

    private Main(Scanner scanner) {
        this.prompt = new ConsolePrompt(scanner);
    }

    public static void main(String[] args) {
        try (Scanner scanner = new Scanner(System.in)) {
            new Main(scanner).run();
        }
    }

    private void run() {
        ConsolePrompt.printLines(
            "================================================================================",
            "        TRADESIM v2.0 - NIFTY 50 PAPER TRADING & STRATEGY SIMULATOR",
            "================================================================================"
        );
        if (!ensureDatabaseConnected()) {
            System.out.println("Exiting TradeSim.");
            return;
        }

        List<User> botUsers = bootstrapDataAndEngine();
        marketConsole = new MarketConsole(prompt, marketQuotes, bookManager, valuationService, notificationHub);
        orderConsole = new OrderConsole(prompt, marketQuotes, bookManager, matchingEngine, stopLossMonitor, orderDAO);
        strategyConsole = new StrategyConsole(prompt, marketQuotes, historicalDataDAO, simulationService);

        engineCoordinator = new EngineCoordinator(
            botUsers, marketQuotes, bookManager, matchingEngine,
            settlementService, stockDAO, stopLossMonitor, notificationHub
        );
        engineCoordinator.start();
        System.out.printf("  [Engine] Market Ticker, Stop-Loss Monitor, Event Dispatcher & 3 Bots ACTIVE (%d daemon threads)%n%n",
            engineCoordinator.getActiveThreadCount());

        try {
            runAuthLoop();
        } finally {
            engineCoordinator.shutdown();
        }
    }

    private boolean ensureDatabaseConnected() {
        try {
            DatabaseManager.initializeSchema();
            return true;
        } catch (DatabaseException ex) {
            System.out.println("  [!] MySQL connection error: " + ex.getMessage());
            System.out.println("  Please enter your local MySQL credentials to connect & initialize 'tradesim':");
        }

        while (true) {
            String url = prompt.readTextOrDefault("  MySQL JDBC URL [Enter for default]: ", DatabaseManager.getJdbcUrl());
            if (url == null) return false;

            String user = prompt.readTextOrDefault("  MySQL Username [Enter for '" + DatabaseManager.getUsername() + "']: ", DatabaseManager.getUsername());
            if (user == null) return false;

            String pass = prompt.readRawLine("  MySQL Password (or type 'EXIT' to quit): ");
            if (pass == null || "EXIT".equalsIgnoreCase(pass.trim())) return false;

            String saveChoice = prompt.readText("  Save to db.properties? [Y/n]: ");
            if (saveChoice == null) return false;
            boolean save = saveChoice.isEmpty() || saveChoice.equalsIgnoreCase("Y");

            try {
                DatabaseManager.connectAndInitialize(url, user, pass, save);
                System.out.println("  [MySQL] Connected and schema initialized successfully!");
                return true;
            } catch (DatabaseException retryEx) {
                System.out.println("  [!] Connection failed: " + retryEx.getMessage() + "\n");
            }
        }
    }

    private List<User> bootstrapDataAndEngine() {
        settlementService.enablePersistence(userDAO, portfolioDAO, orderDAO, transactionDAO);
        System.out.println("  [MySQL] Initializing NIFTY 50 stocks and NSE historical reference...");

        stockDAO.seedNifty50IfEmpty();
        List<Stock> allStocks = stockDAO.loadAllStocks();
        for (Stock s : allStocks) {
            marketQuotes.put(s.getTicker(), s);
            bookManager.registerStock(s.getTicker());
        }
        historicalDataDAO.seedNseReferenceHistoryIfEmpty(allStocks);

        Map<String, Portfolio> portfolios = portfolioDAO.loadAllPortfolios();
        for (User u : userDAO.loadAllUsers()) {
            Portfolio p = portfolios.get(u.getUserId());
            if (p == null) p = new Portfolio(u.getUserId());
            settlementService.registerUser(u, p);
        }
        authService.syncUserCounter(userDAO.getMaxNumericUserId());
        matchingEngine.syncOrderCounter(orderDAO.getMaxNumericOrderId());
        settlementService.syncReceiptCounter(transactionDAO.getMaxNumericReceiptId());
        simulationService.syncReportCounter(historicalDataDAO.getMaxNumericReportId());
        settlementService.loadExistingReceipts(transactionDAO.loadAllReceipts());

        stopLossMonitor = new StopLossMonitorTask(marketQuotes, matchingEngine, orderDAO, notificationHub, true);
        matchingEngine.configureRuntime(marketQuotes, orderDAO, userDAO, portfolioDAO, stockDAO, stopLossMonitor, notificationHub);

        User marketDesk = ensureSystemTrader("USR-MARKET", "Market Liquidity Desk", 100_000_000.00, false, allStocks);
        List<User> botUsers = new ArrayList<User>();
        for (int i = 0; i < BOT_NAMES.length; i++) {
            botUsers.add(ensureSystemTrader("USR-BOT-" + (i + 1), BOT_NAMES[i], 50_000_000.00, true, allStocks));
        }

        List<Order> openOrders = orderDAO.loadOpenOrders();
        for (Order o : openOrders) {
            if (o instanceof StopLossOrder) {
                stopLossMonitor.registerStopOrder((StopLossOrder) o);
            } else if (o.getExecutionType() == OrderExecutionType.LIMIT && bookManager.hasStock(o.getTicker())) {
                bookManager.addOrder(o);
            } else {
                matchingEngine.cancelUserOrder(o.getUserId(), o.getTicker(), o.getOrderId());
            }
        }
        seedInitialLiquidityIfEmpty(allStocks, marketDesk);

        System.out.printf("  [MySQL] Loaded %d NIFTY stocks, %d users, %d open orders, %d historical trades.%n",
            allStocks.size(), settlementService.getAllUsers().size(),
            openOrders.size(), settlementService.getTransactionLedger().size());
        return botUsers;
    }

    private User ensureSystemTrader(String userId, String username, double deposit, boolean isBot, List<Stock> stocks) {
        User u = authService.createSystemUserIfMissing(userId, username, deposit, isBot);
        Portfolio p = settlementService.getPortfolio(u.getUserId());
        boolean changed = false;
        for (Stock s : stocks) {
            if (p.getHolding(s.getTicker()) == null) {
                p.recordBuy(s.getTicker(), 2000, s.getBasePrice());
                portfolioDAO.upsertHolding(u.getUserId(), p.getHolding(s.getTicker()));
                changed = true;
            }
        }
        if (changed) userDAO.updateBalances(u);
        return u;
    }

    private void seedInitialLiquidityIfEmpty(List<Stock> stocks, User marketDesk) {
        for (Stock s : stocks) {
            OrderBook book = bookManager.getOrderBook(s.getTicker());
            if (book.getBuyOrderCount() > 0 || book.getSellOrderCount() > 0) continue;

            double ref = s.getCurrentPrice();
            try {
                double askPrice = Stock.roundToTick(ref * 1.002);
                double bidPrice = Math.max(1.0, Stock.roundToTick(ref * 0.998));
                Order seedAsk = new SellOrder(matchingEngine.nextOrderId(OrderType.SELL),
                    marketDesk.getUserId(), s.getTicker(), OrderExecutionType.LIMIT, 50, askPrice);
                Order seedBid = new BuyOrder(matchingEngine.nextOrderId(OrderType.BUY),
                    marketDesk.getUserId(), s.getTicker(), OrderExecutionType.LIMIT, 50, bidPrice);
                matchingEngine.submitOrder(seedAsk);
                matchingEngine.submitOrder(seedBid);
            } catch (TradeSimException ignored) {
            }
        }
    }

    private void runAuthLoop() {
        while (true) {
            ConsolePrompt.printLines(
                "--------------------------------------------------------------------------------",
                "  START / AUTH MENU:",
                "   1. Login to Trader Account",
                "   2. Register New Trader Account",
                "   0. Exit System",
                "--------------------------------------------------------------------------------"
            );
            String choice = prompt.readText("Select [0-2]: ");
            if (choice == null) return;

            if ("1".equals(choice)) {
                if (!handleAuth(true)) return;
            } else if ("2".equals(choice)) {
                if (!handleAuth(false)) return;
            } else if ("0".equals(choice)) {
                System.out.println("\nShutting down TradeSim safely. Happy Trading!");
                return;
            } else {
                System.out.println("[!] Invalid option '" + choice + "'. Choose 0, 1, or 2.");
            }
        }
    }

    private boolean handleAuth(boolean isLogin) {
        String uname = prompt.readText(isLogin ? "Username: " : "Choose Username (min 3 chars): ");
        if (uname == null) return false;
        String pwd = prompt.readRawLine(isLogin ? "Password: " : "Choose Password (min 4 chars): ");
        if (pwd == null) return false;

        try {
            User user;
            if (isLogin) {
                user = authService.login(uname, pwd);
                System.out.printf("%nWelcome back, %s! Cash Balance: Rs. %,.2f%n", user.getUsername(), user.getCashBalance());
            } else {
                double deposit = prompt.readDouble("Initial Virtual Paper Capital (Rs.) [Default: 500000]: ", 500000.0);
                if (deposit < 0.0) {
                    System.out.println("[!] Initial deposit cannot be negative.");
                    return true;
                }
                user = authService.register(uname, pwd, deposit);
                System.out.printf("%nAccount created! Trader: %s [%s] | Cash: Rs. %,.2f%n",
                    user.getUsername(), user.getUserId(), user.getCashBalance());
            }
            runMainMenu(user);
        } catch (AuthenticationException | DatabaseException e) {
            String prefix = isLogin ? "[!] Login failed: " : "[!] Registration failed: ";
            System.out.println(prefix + e.getMessage());
        } catch (TradeSimException e) {
            System.out.println("[!] Error: " + e.getMessage());
        }
        return true;
    }

    private void runMainMenu(User user) {
        while (true) {
            Portfolio portfolio = settlementService.getPortfolio(user.getUserId());
            printMainHeader(user);
            String choice = prompt.readText("Select [0-10]: ");
            if (choice == null) break;

            switch (choice) {
                case "1": marketConsole.showMarketWatchMenu(); break;
                case "2": marketConsole.showMarketDepth(); break;
                case "3": orderConsole.placeDeliveryOrder(user, portfolio); break;
                case "4": orderConsole.showOpenOrdersMenu(user); break;
                case "5": System.out.println("\n" + valuationService.generateValuationReport(user, portfolio, marketQuotes)); break;
                case "6": handleLedgerMenu(user); break;
                case "7": strategyConsole.showSimulatorMenu(user); break;
                case "8": marketConsole.showLiveFeed(); break;
                case "9": handleAccountMenu(user, portfolio); break;
                case "10": handleEngineControls(); break;
                case "0": System.out.println("Logged out of " + user.getUsername() + "."); return;
                default: System.out.println("[!] Invalid option '" + choice + "'. Select 0 to 10.");
            }
        }
    }

    private void printMainHeader(User user) {
        List<String> alerts = notificationHub.drainUserAlerts(user.getUserId());
        System.out.println("\n================================================================================");
        System.out.printf("  Trader: %s [%s] | Available: Rs. %,.2f | Reserved: Rs. %,.2f%n",
            user.getUsername(), user.getUserId(), user.getCashBalance(), user.getReservedCash());
        System.out.printf("  Engine: Ticker=%s | Bots=%s | Product=DELIVERY (CNC)%n",
            engineCoordinator.isTickerPaused() ? "PAUSED" : "LIVE",
            engineCoordinator.isBotsPaused() ? "PAUSED" : "ACTIVE");

        if (!alerts.isEmpty()) {
            System.out.println("  --- Background Alerts ---");
            for (String alert : alerts) System.out.println("  * " + alert);
        }

        ConsolePrompt.printLines(
            "--------------------------------------------------------------------------------",
            "  MAIN MENU:",
            "   1. NIFTY 50 Market Watch (All 50 / Movers / Search / Sectors)",
            "   2. View Level-2 Order Book Depth",
            "   3. Place Delivery (CNC) Order (LIMIT / MARKET / STOP-LOSS)",
            "   4. View & Cancel My Open Orders",
            "   5. View My Portfolio & Live P&L Valuation",
            "   6. Audit Transaction Ledger",
            "   7. Strategy Simulator (NSE Historical Dates / Live Ticking Period)",
            "   8. Watch Live Market & Bot Ticker Feed",
            "   9. Account & Deposit Virtual Funds",
            "  10. Engine Controls & Thread Lifecycle Monitor",
            "   0. Logout (Back to Auth Screen)",
            "================================================================================"
        );
    }

    private void handleLedgerMenu(User user) {
        ConsolePrompt.printLines(
            "\n--- AUDIT TRANSACTION LEDGER ---",
            "  1. My Settled Trades",
            "  2. Filter All Trades by Ticker",
            "  3. Recent Market Trades (Last 20)",
            "  0. Back"
        );
        String ch = prompt.readText("Choice [0-3]: ");
        if (ch == null || "0".equals(ch)) return;

        if ("1".equals(ch)) {
            printReceipts("MY SETTLED TRADES (" + user.getUsername() + ")", settlementService.getReceiptsForUser(user.getUserId()));
        } else if ("2".equals(ch)) {
            String raw = prompt.readText("Enter Ticker: ");
            if (raw != null) {
                String ticker = raw.toUpperCase();
                printReceipts("SETTLED TRADES FOR " + ticker, settlementService.getTransactionsByTicker(ticker));
            }
        } else if ("3".equals(ch)) {
            List<TransactionReceipt> all = settlementService.getTransactionLedger();
            List<TransactionReceipt> recent = all.subList(Math.max(0, all.size() - 20), all.size());
            printReceipts("RECENT MARKET TRADES", recent);
        } else {
            System.out.println("[!] Invalid option.");
        }
    }

    private void printReceipts(String title, List<TransactionReceipt> receipts) {
        System.out.println("\n=== " + title + " ===");
        if (receipts.isEmpty()) { System.out.println("  (No settled trades found)"); return; }

        System.out.printf("%-11s %-11s %-7s %-12s %-10s %-14s %-24s%n",
            "Receipt", "Ticker", "Qty", "Price", "Fee", "Total", "Time");
        System.out.println("-----------------------------------------------------------------------------------------------");
        for (TransactionReceipt r : receipts) {
            System.out.printf("%-11s %-11s %-7d Rs. %,-8.2f Rs. %,-6.2f Rs. %,-10.2f %-24s%n",
                r.getReceiptId(), r.getTicker(), r.getExecutedQuantity(),
                r.getExecutedPrice(), r.getBrokerageFee(), r.getTotalAmount(), r.getExecutionDate());
        }
        System.out.println("Total Displayed: " + receipts.size());
    }

    private void handleAccountMenu(User user, Portfolio portfolio) {
        double netWorth = valuationService.calculateTotalNetWorth(user, portfolio, marketQuotes);
        System.out.println("\n--- ACCOUNT & VIRTUAL FUNDS ---");
        System.out.printf("Trader: %s [%s] | Cash: Rs. %,.2f | Reserved: Rs. %,.2f | Net Worth: Rs. %,.2f%n",
            user.getUsername(), user.getUserId(), user.getCashBalance(), user.getReservedCash(), netWorth);
        ConsolePrompt.printLines("  1. Deposit Virtual Paper Cash", "  0. Back");

        String ch = prompt.readText("Choice [0-1]: ");
        if ("1".equals(ch)) {
            double amt = prompt.readDouble("Enter Deposit Amount (Rs.): ", -1.0);
            if (amt <= 0.0) { System.out.println("[!] Amount must be positive."); return; }
            settlementService.depositFunds(user, amt);
            System.out.printf("Deposited Rs. %,.2f! Updated Available Cash: Rs. %,.2f%n", amt, user.getCashBalance());
        }
    }

    private void handleEngineControls() {
        String botAction = engineCoordinator.isBotsPaused() ? "Resume" : "Pause";
        String tickerAction = engineCoordinator.isTickerPaused() ? "Resume" : "Pause";
        ConsolePrompt.printLines(
            "\n--- ENGINE CONTROLS & THREAD LIFECYCLE ---",
            "  1. " + botAction + " Background Trading Bots (wait/notifyAll)",
            "  2. " + tickerAction + " Live NIFTY 50 Price Ticker (wait/notifyAll)",
            "  3. Inspect Live Background Thread States & Priorities",
            "  0. Back"
        );
        String ch = prompt.readText("Choice [0-3]: ");

        if ("1".equals(ch)) {
            boolean paused = engineCoordinator.toggleBotsPaused();
            System.out.println("Background Trading Bots are now: " + (paused ? "PAUSED (WAITING)" : "ACTIVE (NOTIFIED)"));
        } else if ("2".equals(ch)) {
            boolean paused = engineCoordinator.toggleTickerPaused();
            System.out.println("Live NIFTY 50 Price Ticker is now: " + (paused ? "PAUSED (WAITING)" : "LIVE (NOTIFIED)"));
        } else if ("3".equals(ch)) {
            System.out.println("\n=== LIVE BACKGROUND THREAD LIFECYCLE ===");
            for (String row : engineCoordinator.getThreadSnapshots()) System.out.println("  " + row);
        }
    }
}
