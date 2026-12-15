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

public class HistoricalDataDAO {

    public void seedNseReferenceHistoryIfEmpty(List<Stock> stocks) {
        if (stocks == null || stocks.isEmpty()) return;
        String checkSql = "SELECT COUNT(*) FROM nse_historical_data";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(checkSql);
             ResultSet rs = ps.executeQuery()) {
            if (rs.next() && rs.getInt(1) > 0) {
                return;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to check historical data count: " + e.getMessage(), e);
        }

        List<Date> tradingDates = generatePastTradingDays(90);
        String insertSql = "INSERT IGNORE INTO nse_historical_data " +
            "(ticker, trade_date, open_price, high_price, low_price, close_price, volume) VALUES (?, ?, ?, ?, ?, ?, ?)";

        try (Connection conn = DatabaseManager.getConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                for (int sIdx = 0; sIdx < stocks.size(); sIdx++) {
                    Stock s = stocks.get(sIdx);
                    List<HistoricalCandle> candles = buildReferenceSeries(s, tradingDates, sIdx);
                    for (HistoricalCandle c : candles) {
                        ps.setString(1, c.getTicker());
                        ps.setDate(2, c.getTradeDate());
                        ps.setDouble(3, c.getOpenPrice());
                        ps.setDouble(4, c.getHighPrice());
                        ps.setDouble(5, c.getLowPrice());
                        ps.setDouble(6, c.getClosePrice());
                        ps.setLong(7, c.getVolume());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to seed NSE reference history: " + e.getMessage(), e);
        }
    }

    private List<Date> generatePastTradingDays(int count) {
        List<Date> dates = new ArrayList<>();
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        cal.add(Calendar.DAY_OF_MONTH, -1);

        while (dates.size() < count) {
            int dow = cal.get(Calendar.DAY_OF_WEEK);
            if (dow != Calendar.SATURDAY && dow != Calendar.SUNDAY) {
                dates.add(toSqlDate(cal));
            }
            cal.add(Calendar.DAY_OF_MONTH, -1);
        }
        Collections.reverse(dates);
        return dates;
    }

    private Date toSqlDate(Calendar cal) {
        return Date.valueOf(String.format("%04d-%02d-%02d",
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH)));
    }

    private List<HistoricalCandle> buildReferenceSeries(Stock stock, List<Date> dates, int seedIdx) {
        int n = dates.size();
        double[] raw = new double[n];
        double price = stock.getBasePrice() * 0.94;
        double phase = (seedIdx * 0.73);
        double vol = stock.getVolatility();

        for (int i = 0; i < n; i++) {
            double cycle = Math.sin((i * 0.32) + phase) * (vol * 0.85)
                         + Math.cos((i * 0.14) + phase * 0.5) * (vol * 0.55)
                         + 0.0008;
            price = Math.max(5.0, price * (1.0 + cycle));
            raw[i] = price;
        }
        double scale = stock.getBasePrice() / raw[n - 1];
        List<HistoricalCandle> candles = new ArrayList<>(n);
        double prevClose = Stock.round2(raw[0] * scale);

        for (int i = 0; i < n; i++) {
            double close = (i == n - 1) ? Stock.round2(stock.getBasePrice()) : Stock.round2(raw[i] * scale);
            double open = (i == 0) ? Stock.round2(close * 0.996) : prevClose;
            double spread = Math.max(0.5, Math.abs(close - open) + close * (vol * 0.45));
            double high = Stock.round2(Math.max(open, close) + spread * 0.55);
            double low = Stock.round2(Math.max(1.0, Math.min(open, close) - spread * 0.45));
            long volume = 400000L + ((long) ((seedIdx + 1) * 35000L)) + ((i % 7) * 42000L);
            candles.add(new HistoricalCandle(stock.getTicker(), dates.get(i), open, high, low, close, volume));
            prevClose = close;
        }
        return candles;
    }

    public List<HistoricalCandle> getCandles(String ticker, Date fromDate, Date toDate) {
        String sql = "SELECT ticker, trade_date, open_price, high_price, low_price, close_price, volume " +
                     "FROM nse_historical_data WHERE ticker = ? AND trade_date BETWEEN ? AND ? ORDER BY trade_date ASC";
        List<HistoricalCandle> list = new ArrayList<>();
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ticker.toUpperCase());
            ps.setDate(2, fromDate);
            ps.setDate(3, toDate);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapCandle(rs));
                }
            }
            return list;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to fetch historical candles: " + e.getMessage(), e);
        }
    }

    public List<HistoricalCandle> getRecentCandles(String ticker, int limit) {
        String sql = "SELECT ticker, trade_date, open_price, high_price, low_price, close_price, volume " +
                     "FROM nse_historical_data WHERE ticker = ? ORDER BY trade_date DESC LIMIT ?";
        List<HistoricalCandle> list = new ArrayList<>();
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ticker.toUpperCase());
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapCandle(rs));
                }
            }
            Collections.reverse(list);
            return list;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to fetch recent NSE candles: " + e.getMessage(), e);
        }
    }

    public Date[] getAvailableDateRange(String ticker) {
        String sql = "SELECT MIN(trade_date), MAX(trade_date) FROM nse_historical_data WHERE ticker = ?";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ticker.toUpperCase());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getDate(1) != null && rs.getDate(2) != null) {
                    return new Date[]{ rs.getDate(1), rs.getDate(2) };
                }
                return null;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to inspect NSE date range: " + e.getMessage(), e);
        }
    }

    public void saveSimulationReport(SimulationReport report) {
        String sql = "INSERT INTO simulation_reports (report_id, user_id, mode, tickers, strategy_name, period_label, " +
                     "starting_capital, final_net_worth, return_percent, total_trades, winning_trades, max_drawdown_percent, created_at) " +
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

    public List<SimulationReport> loadSimulationReports(String userId, int limit) {
        String sql = "SELECT report_id, user_id, mode, tickers, strategy_name, period_label, " +
                     "starting_capital, final_net_worth, return_percent, total_trades, winning_trades, max_drawdown_percent, created_at " +
                     "FROM simulation_reports WHERE user_id = ? ORDER BY created_at DESC LIMIT ?";
        List<SimulationReport> list = new ArrayList<>();
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, userId);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new SimulationReport(
                        rs.getString("report_id"),
                        rs.getString("user_id"),
                        rs.getString("mode"),
                        rs.getString("tickers"),
                        rs.getString("strategy_name"),
                        rs.getString("period_label"),
                        rs.getDouble("starting_capital"),
                        rs.getDouble("final_net_worth"),
                        rs.getDouble("return_percent"),
                        rs.getInt("total_trades"),
                        rs.getInt("winning_trades"),
                        rs.getDouble("max_drawdown_percent"),
                        Double.NaN,
                        rs.getLong("created_at"),
                        null
                    ));
                }
            }
            return list;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to load simulation reports: " + e.getMessage(), e);
        }
    }

    public boolean deleteSimulationReport(String reportId, String userId) {
        if (reportId == null || userId == null) return false;
        String sql = "DELETE FROM simulation_reports WHERE report_id = ? AND user_id = ?";
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, reportId.trim());
            ps.setString(2, userId);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to delete simulation report: " + e.getMessage(), e);
        }
    }

    public int getMaxNumericReportId() {
        return DatabaseManager.getMaxNumericId("SELECT report_id FROM simulation_reports", "SIM-", 100, "max simulation report ID");
    }

    private HistoricalCandle mapCandle(ResultSet rs) throws SQLException {
        return new HistoricalCandle(
            rs.getString("ticker"),
            rs.getDate("trade_date"),
            rs.getDouble("open_price"),
            rs.getDouble("high_price"),
            rs.getDouble("low_price"),
            rs.getDouble("close_price"),
            rs.getLong("volume")
        );
    }
}