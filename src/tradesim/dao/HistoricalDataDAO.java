package tradesim.dao;

import tradesim.config.DatabaseManager;
import tradesim.exceptions.DatabaseException;
import tradesim.models.HistoricalCandle;
import tradesim.models.SimulationReport;
import tradesim.models.Stock;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

/**
 * Handles MySQL database operations for "nse_historical_data" and "simulation_reports".
 */
public class HistoricalDataDAO {

    /**
     * Checks if "nse_historical_data" is empty. If empty, generates and inserts
     * 90 past weekday OHLCV candles for each stock inside a single transaction.
     */
    public void seedNseReferenceHistoryIfEmpty(List<Stock> stocks) {
        if (stocks == null || stocks.isEmpty()) {
            return;
        }

        String checkSql = "SELECT COUNT(*) FROM nse_historical_data";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(checkSql);
             ResultSet rs = ps.executeQuery()) {

            if (rs.next() && rs.getInt(1) > 0) {
                return; // Historical data is already present
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to check historical data count: " + e.getMessage(), e);
        }

        List<Date> tradingDates = generatePastTradingDays(90);
        String insertSql = "INSERT IGNORE INTO nse_historical_data " +
            "(ticker, trade_date, open_price, high_price, low_price, close_price, volume) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?)";

        try (Connection conn = DatabaseManager.getConnection()) {
            conn.setAutoCommit(false); // Begin transaction

            try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                for (int stockIndex = 0; stockIndex < stocks.size(); stockIndex++) {
                    Stock stock = stocks.get(stockIndex);
                    List<HistoricalCandle> candles = buildReferenceSeries(stock, tradingDates, stockIndex);

                    for (HistoricalCandle candle : candles) {
                        ps.setString(1, candle.getTicker());
                        ps.setDate(2, candle.getTradeDate());
                        ps.setDouble(3, candle.getOpenPrice());
                        ps.setDouble(4, candle.getHighPrice());
                        ps.setDouble(5, candle.getLowPrice());
                        ps.setDouble(6, candle.getClosePrice());
                        ps.setLong(7, candle.getVolume());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                conn.commit(); // Commit all seeded candles
            } catch (SQLException e) {
                conn.rollback(); // Undo partial inserts on failure
                throw e;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to seed NSE reference history: " + e.getMessage(), e);
        }
    }

    // Generates the last `count` weekday dates (excluding Saturday and Sunday), oldest first.
    private List<Date> generatePastTradingDays(int count) {
        List<Date> dates = new ArrayList<>();
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        cal.add(Calendar.DAY_OF_MONTH, -1); // Start from yesterday

        while (dates.size() < count) {
            int dayOfWeek = cal.get(Calendar.DAY_OF_WEEK);
            if (dayOfWeek != Calendar.SATURDAY && dayOfWeek != Calendar.SUNDAY) {
                dates.add(DatabaseManager.toSqlDate(cal));
            }
            cal.add(Calendar.DAY_OF_MONTH, -1);
        }

        Collections.reverse(dates);
        return dates;
    }

    // Builds deterministic reference OHLCV candles for one stock ending at its base price.
    private List<HistoricalCandle> buildReferenceSeries(Stock stock, List<Date> dates, int seedIndex) {
        int totalDays = dates.size();
        double[] rawPrices = new double[totalDays];
        double price = stock.getBasePrice() * 0.94;
        double phase = seedIndex * 0.73;
        double volatility = stock.getVolatility();

        for (int i = 0; i < totalDays; i++) {
            double cycle = Math.sin((i * 0.32) + phase) * (volatility * 0.85)
                         + Math.cos((i * 0.14) + phase * 0.5) * (volatility * 0.55)
                         + 0.0008;
            price = Math.max(5.0, price * (1.0 + cycle));
            rawPrices[i] = price;
        }

        // Scale the final day to match the stock's current base price.
        double scaleFactor = stock.getBasePrice() / rawPrices[totalDays - 1];
        List<HistoricalCandle> candles = new ArrayList<>(totalDays);
        double previousClose = Stock.round2(rawPrices[0] * scaleFactor);

        for (int i = 0; i < totalDays; i++) {
            double closePrice;
            if (i == totalDays - 1) {
                closePrice = Stock.round2(stock.getBasePrice());
            } else {
                closePrice = Stock.round2(rawPrices[i] * scaleFactor);
            }

            double openPrice;
            if (i == 0) {
                openPrice = Stock.round2(closePrice * 0.996);
            } else {
                openPrice = previousClose;
            }

            double daySpread = Math.max(0.5, Math.abs(closePrice - openPrice) + closePrice * (volatility * 0.45));
            double highPrice = Stock.round2(Math.max(openPrice, closePrice) + daySpread * 0.55);
            double lowPrice = Stock.round2(Math.max(1.0, Math.min(openPrice, closePrice) - daySpread * 0.45));
            long volume = 400000L + ((long) (seedIndex + 1) * 35000L) + ((i % 7) * 42000L);

            candles.add(new HistoricalCandle(
                stock.getTicker(), dates.get(i), openPrice, highPrice, lowPrice, closePrice, volume
            ));
            previousClose = closePrice;
        }
        return candles;
    }

    /**
     * Fetches historical OHLCV candles for a ticker between fromDate and toDate (oldest first).
     */
    public List<HistoricalCandle> getCandles(String ticker, Date fromDate, Date toDate) {
        String sql = "SELECT ticker, trade_date, open_price, high_price, low_price, close_price, volume " +
                     "FROM nse_historical_data " +
                     "WHERE ticker = ? AND trade_date BETWEEN ? AND ? " +
                     "ORDER BY trade_date ASC";
        List<HistoricalCandle> candles = new ArrayList<>();

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, ticker.toUpperCase());
            ps.setDate(2, fromDate);
            ps.setDate(3, toDate);

            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    candles.add(mapCandle(rs));
                }
            }
            return candles;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to fetch historical candles: " + e.getMessage(), e);
        }
    }

    /**
     * Fetches the most recent `limit` candles for a ticker, returned in chronological order.
     */
    public List<HistoricalCandle> getRecentCandles(String ticker, int limit) {
        // Query newest first with LIMIT, then reverse the list back to oldest -> newest.
        String sql = "SELECT ticker, trade_date, open_price, high_price, low_price, close_price, volume " +
                     "FROM nse_historical_data WHERE ticker = ? ORDER BY trade_date DESC LIMIT ?";
        List<HistoricalCandle> candles = new ArrayList<>();

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, ticker.toUpperCase());
            ps.setInt(2, limit);

            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    candles.add(mapCandle(rs));
                }
            }

            Collections.reverse(candles);
            return candles;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to fetch recent NSE candles: " + e.getMessage(), e);
        }
    }

    /**
     * Returns [earliestDate, latestDate] available in MySQL for a ticker, or null if none exist.
     */
    public Date[] getAvailableDateRange(String ticker) {
        String sql = "SELECT MIN(trade_date), MAX(trade_date) FROM nse_historical_data WHERE ticker = ?";

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, ticker.toUpperCase());

            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    Date minDate = rs.getDate(1);
                    Date maxDate = rs.getDate(2);
                    if (minDate != null && maxDate != null) {
                        return new Date[]{ minDate, maxDate };
                    }
                }
                return null;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to inspect NSE date range: " + e.getMessage(), e);
        }
    }

    /**
     * Inserts a strategy simulation report into the "simulation_reports" table.
     */
    public void saveSimulationReport(SimulationReport report) {
        String sql = "INSERT INTO simulation_reports (report_id, user_id, mode, tickers, strategy_name, " +
                     "period_label, starting_capital, final_net_worth, return_percent, " +
                     "total_trades, winning_trades, max_drawdown_percent, created_at) " +
                     "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, report.getReportId());
            ps.setString(2, report.getUserId());
            ps.setString(3, report.getMode());
            ps.setString(4, report.getTickers());
            ps.setString(5, report.getStrategyName());
            ps.setString(6, report.getPeriodLabel());
            ps.setDouble(7, report.getStartingCapital());
            ps.setDouble(8, report.getFinalNetWorth());
            ps.setDouble(9, report.getReturnPercent());
            ps.setInt(10, report.getTotalTrades());
            ps.setInt(11, report.getWinningTrades());
            ps.setDouble(12, report.getMaxDrawdownPercent());
            ps.setLong(13, report.getCreatedAt());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DatabaseException("Failed to save simulation report: " + e.getMessage(), e);
        }
    }

    /**
     * Loads up to `limit` saved strategy simulation reports for a user, newest first.
     */
    public List<SimulationReport> loadSimulationReports(String userId, int limit) {
        String sql = "SELECT report_id, user_id, mode, tickers, strategy_name, period_label, " +
                     "starting_capital, final_net_worth, return_percent, total_trades, " +
                     "winning_trades, max_drawdown_percent, created_at " +
                     "FROM simulation_reports WHERE user_id = ? ORDER BY created_at DESC LIMIT ?";
        List<SimulationReport> reports = new ArrayList<>();

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, userId);
            ps.setInt(2, limit);

            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String reportId = rs.getString("report_id");
                    String uid = rs.getString("user_id");
                    String mode = rs.getString("mode");
                    String tickers = rs.getString("tickers");
                    String strategyName = rs.getString("strategy_name");
                    String periodLabel = rs.getString("period_label");
                    double startingCapital = rs.getDouble("starting_capital");
                    double finalNetWorth = rs.getDouble("final_net_worth");
                    double returnPercent = rs.getDouble("return_percent");
                    int totalTrades = rs.getInt("total_trades");
                    int winningTrades = rs.getInt("winning_trades");
                    double maxDrawdownPercent = rs.getDouble("max_drawdown_percent");
                    long createdAt = rs.getLong("created_at");

                    SimulationReport report = new SimulationReport(
                        reportId, uid, mode, tickers, strategyName, periodLabel,
                        startingCapital, finalNetWorth, returnPercent,
                        totalTrades, winningTrades, maxDrawdownPercent,
                        Double.NaN, createdAt, null
                    );
                    reports.add(report);
                }
            }
            return reports;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to load simulation reports: " + e.getMessage(), e);
        }
    }

    /**
     * Deletes a saved simulation report owned by the specified user.
     * Returns true if a row was deleted.
     */
    public boolean deleteSimulationReport(String reportId, String userId) {
        if (reportId == null || userId == null) {
            return false;
        }

        String sql = "DELETE FROM simulation_reports WHERE report_id = ? AND user_id = ?";

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {

            ps.setString(1, reportId.trim());
            ps.setString(2, userId);
            int rowsDeleted = ps.executeUpdate();
            return rowsDeleted > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to delete simulation report: " + e.getMessage(), e);
        }
    }

    /**
     * Returns the highest numeric suffix among existing simulation reports (e.g., 103 for "SIM-103").
     */
    public int getMaxNumericReportId() {
        return DatabaseManager.getMaxNumericId("SELECT report_id FROM simulation_reports", "SIM-", 100, "max simulation report ID");
    }

    // Converts one ResultSet row into a HistoricalCandle object.
    private HistoricalCandle mapCandle(ResultSet rs) throws SQLException {
        String ticker = rs.getString("ticker");
        Date tradeDate = rs.getDate("trade_date");
        double openPrice = rs.getDouble("open_price");
        double highPrice = rs.getDouble("high_price");
        double lowPrice = rs.getDouble("low_price");
        double closePrice = rs.getDouble("close_price");
        long volume = rs.getLong("volume");

        return new HistoricalCandle(ticker, tradeDate, openPrice, highPrice, lowPrice, closePrice, volume);
    }
}
