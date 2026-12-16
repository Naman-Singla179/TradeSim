# TradeSim v2.0: NIFTY 50 Algorithmic Paper Trading & Strategy Simulator
**Technology Stack:** Core Java 21, OOP, Collections Framework, Multithreading (`Thread`, `Runnable`, `synchronized`, `wait`/`notifyAll`), MySQL 8.0 JDBC (`mysql-connector-j`)

---

## 1. Problem Statement & Real-World Need

Retail investors and engineering students frequently enter equity markets without understanding live exchange mechanics: double-sided Limit Order Books (LOB), Price-Time priority (FIFO), Delivery (`CNC`) cash/share settlement, or how algorithmic strategies behave across historical market regimes.

**TradeSim v2.0** addresses this through an interactive, console-based Java trading platform backed by **MySQL persistence** and a **multithreaded simulation engine**:
1. Register and log in securely to persistent **Delivery (CNC)** trading accounts across all **50 NIFTY 50 equities**.
2. Inspect live Level-2 Order Book depth (Max-Heap Bids & Min-Heap Asks) while concurrent trading bots and a live ticker update prices in the background.
3. Place **Limit**, **Market**, and **Stop-Loss** orders, cancel open orders, and inspect real-time portfolio net worth, unrealized/realized P&L, and NIFTY 50 sector performance.
4. Simulate algorithmic strategies (**SMA Crossover**, **RSI Mean Reversion**, **Custom Dip/Target/Stop-Loss**) over **historical NSE candles stored in MySQL** or **live parallel market ticks**.

---

## 2. Project Objectives & Scope (Phase 1 vs. Completed v2.0)

| Feature Area | Phase 1 (MVP) | Completed TradeSim v2.0 |
|---|---|---|
| **Equities Coverage** | 5 hardcoded NSE tickers | **All 50 NIFTY 50 stocks** seeded in MySQL with sector mapping |
| **Order Execution** | Delivery (`CNC`) Limit Orders only | Delivery (`CNC`) **Limit, Market, Stop-Loss**, Cancel & Cancel-Newest Self-Trade Prevention |
| **Concurrency** | Single-threaded main loop | `EngineCoordinator` managing 6 daemon `Thread`s, `wait()`/`notifyAll()` Producer–Consumer buffer & `synchronized` intrinsic locks |
| **Persistence (JDBC)** | In-memory `HashMap` / `ArrayList` | **MySQL 8.0 JDBC** (`DatabaseManager` + 6 DAOs, full CRUD + atomic ACID transactions) |
| **Authentication** | Hardcoded Alice / Bob switch | Persistent Register / Login with `SHA-256` salted password hashing |
| **Strategy Simulation** | Manual price tick only | Historical NSE date-range backtester + live-tick simulator |

---

## 3. Architecture, Data Flow & Major Modules

### System Architecture & Data Flow
```mermaid
flowchart TD
    UI["Console UI (Main.java)"] --> Auth["AuthService (SHA-256 + Session)"]
    UI --> Match["OrderMatchingEngine (Price-Time FIFO + STP)"]
    UI --> Sim["StrategySimulationService (SMA / RSI / Custom)"]
    UI --> Val["PortfolioValuationService (P&L + TreeMap Sector Matrix)"]

    Concurrency["EngineCoordinator (6 Daemon Threads)"] --> Ticker["MarketTickerTask (Live Volatility Ticks)"]
    Concurrency --> Bots["TradingBotWorker x3 (Liquidity Bots)"]
    Concurrency --> SL["StopLossMonitorTask (Trigger Watcher)"]
    Concurrency --> Buffer["MarketEventBuffer (wait / notifyAll) -> NotificationHub"]

    Ticker --> Match
    Bots --> Match
    SL --> Match

    Match --> Settle["TradeSettlementService (Deadlock-Free Locks + ACID Commit)"]
    Auth --> DAO["JDBC DAO Layer (User, Stock, Portfolio, Order, Transaction, HistoricalData)"]
    Settle --> DAO
    Sim --> DAO
    DAO --> DB["MySQL 8.0 Database (tradesim: 7 Tables)"]
```

### Order Lifecycle & End-to-End Flow
1. **Authentication & Hydration:** [Main.java](src/tradesim/Main.java) connects to MySQL via [DatabaseManager.java](src/tradesim/config/DatabaseManager.java), seeds NIFTY 50 stocks and 90-day NSE reference candles if empty, reloads users/portfolios/open orders, and starts 6 daemon threads via [EngineCoordinator.java](src/tradesim/concurrency/EngineCoordinator.java).
2. **Pre-Trade Delivery Check & Reservation:** Submitting a BUY order locks 100% cash (`qty * price + 0.05%` brokerage) in `User.reservedCash`; submitting a SELL order locks shares in `PortfolioHolding.reservedQuantity`.
3. **Price-Time Matching:** [OrderMatchingEngine.java](src/tradesim/services/OrderMatchingEngine.java) acquires the stock's `OrderBook` monitor (`synchronized (book)`), matches crossing `BuyOrder` (Max-Heap) and `SellOrder` (Min-Heap) orders at the resting order's price, and prevents self-trades without wedging the book.
4. **Atomic Settlement:** [TradeSettlementService.java](src/tradesim/services/TradeSettlementService.java) locks buyer and seller `User` objects in deterministic `userId` order (preventing deadlocks), updates balances/holdings/orders, and commits all updates + `TransactionReceipt` in one MySQL transaction (`setAutoCommit(false)` / `commit()` / `rollback()`).

### Repository Structure & Major Modules (53 Java Files in `src/` + Test Suite + SQL/Config)
```text
├── db.properties.example                      # Template configuration (copy to db.properties)
├── lib/
│   └── mysql-connector-j-26.10.0.jar          # MySQL 8.0 JDBC Driver (git-ignored)
├── sql/
│   ├── schema.sql                             # 7 MySQL tables DDL (executed on startup)
│   └── nifty50_seed.sql                       # All 50 NIFTY 50 constituent tickers
├── test/tradesim/
│   └── TradeSimTestSuite.java                 # Automated unit & integration test suite (10 test cases)
└── src/tradesim/
    ├── Main.java                              # Bootstrap, DB setup, auth gate, main menu & engine controls
    ├── ui/                                    # ConsolePrompt, MarketConsole, OrderConsole, StrategyConsole
    ├── config/DatabaseManager.java            # DriverManager, Connection factory, shared JDBC tx helper & schema bootstrap
    ├── dao/                                   # UserDAO, StockDAO, PortfolioDAO, OrderDAO, TransactionDAO, HistoricalDataDAO
    ├── concurrency/                           # EngineCoordinator, EngineControlMonitor, MarketEventBuffer,
    │                                          # NotificationHub, MarketTickerTask, TradingBotWorker, StopLossMonitorTask
    ├── strategy/                              # TradeSignal, TradingStrategy, SmaCrossoverStrategy,
    │                                          # RsiStrategy, CustomRuleStrategy
    ├── exceptions/                            # TradeSimException + 7 domain exceptions
    ├── models/                                # OrderType, OrderStatus, OrderExecutionType, Stock, User,
    │                                          # PortfolioHolding, Portfolio, Order, BuyOrder, SellOrder,
    │                                          # StopLossOrder, OrderBook, TransactionReceipt,
    │                                          # HistoricalCandle, SimulationReport
    └── services/                              # AuthService, OrderBookManager, TradeSettlementService,
                                               # OrderMatchingEngine, PortfolioValuationService,
                                               # StrategySimulationService
```

---


## 4. Setup & Execution Guidance

### Prerequisites
* **JDK 21** (or JDK 17+)
* **MySQL Server 8.0** running on `localhost:3306`
* **MySQL Connector/J JAR** placed inside `lib/` (e.g., `lib/mysql-connector-j-26.10.0.jar`)

### Step 1: Configure Database Credentials
Copy [db.properties.example](db.properties.example) to `db.properties` and set your MySQL password *(or simply enter it when `Main` prompts on first startup)*:
```properties
db.url=jdbc:mysql://localhost:3306/tradesim?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Kolkata
db.user=root
db.password=YOUR_MYSQL_PASSWORD
```

### Step 2: Compile All Classes
```powershell
New-Item -ItemType Directory -Force -Path bin | Out-Null
$src = (Get-ChildItem -Path src -Filter *.java -Recurse).FullName
& 'C:\Program Files\Java\jdk-21.0.11\bin\javac.exe' -encoding UTF-8 -Xlint:unchecked -cp "lib/*" -d bin $src
```

### Step 3: Launch Interactive TradeSim Console
```powershell
& 'C:\Program Files\Java\jdk-21.0.11\bin\java.exe' -cp "bin;lib/*" tradesim.Main
```

### Step 4: Compile & Run Automated Test Suite (No DB Required)
```powershell
New-Item -ItemType Directory -Force -Path bin_test | Out-Null
& 'C:\Program Files\Java\jdk-21.0.11\bin\javac.exe' -encoding UTF-8 -cp bin -d bin_test test\tradesim\TradeSimTestSuite.java
& 'C:\Program Files\Java\jdk-21.0.11\bin\java.exe' -cp "bin;bin_test" tradesim.TradeSimTestSuite
```

---

## 5. Verified Execution & Validation Evidence

### Compilation & Static Checks
* **Clean Build:** All **53 `.java` files** in `src/` compile cleanly with JDK `21.0.11` (`-Xlint:unchecked`), with zero errors and zero warnings.

### Live MySQL 8.0 & Console End-to-End Verification
* **MySQL Schema & Seeding:** Verified creation of all 7 tables (`users`, `stocks`, `portfolio_holdings`, `orders`, `transaction_ledger`, `nse_historical_data`, `simulation_reports`), 50 NIFTY 50 stocks, and 90-day NSE historical reference candles (`2026-08-06` to `2026-12-09`).
* **End-to-End Console Flows:** Verified trader registration/login (`SHA-256`), Delivery (`CNC`) Limit/Market/Stop-Loss order placement, partial fills, order cancellation unlocking reserved cash/shares, `DELETE` CRUD (`deleteClosedOrdersForUser` and `deleteSimulationReport`), NIFTY 50 Sector Overview Matrix (`TreeMap` + 2D `String[][]`), Historical & Live-Tick strategy simulations, and background daemon thread lifecycle (`WAITING`/`TIMED_WAITING` pause/resume via `wait()`/`notifyAll()`).

---

## 6. Known Limitations & Future Scope

1. **Reference NSE Data vs. Live Exchange Feed:** Historical reference data defaults to a seeded 90-day deterministic OHLCV dataset (anchored on NSE baseline prices) rather than scraping live NSE feeds; real historical NSE rows inserted directly into `nse_historical_data` work seamlessly.
2. **Delivery (CNC) Only:** Intraday leveraged orders (`MIS`), short-selling without owned shares, and futures/options are intentionally out of scope.
3. **Single-JVM Deployment & Console UI:** Runs as a local single-instance console terminal (`Scanner` + `System.out`) rather than a distributed multi-node server or graphical desktop/web dashboard.
4. **In-Memory Book + Periodic Quote Sync:** Live `OrderBook` queues stay in memory for fast matching while open order states and settled trades persist immediately to MySQL; open `OrderBook`s hydrate back from `orders` on restart.
