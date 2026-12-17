package tradesim.dao;

import tradesim.config.DatabaseManager;
import tradesim.exceptions.DatabaseException;
import tradesim.models.Stock;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Handles MySQL database operations (seeding, loading, updating quotes) for the "stocks" table.
 */
public class StockDAO {

    private static final String QUOTE_UPDATE_SQL =
        "UPDATE stocks SET current_price = ?, day_high = ?, day_low = ?, volume = ? WHERE ticker = ?";

    /**
     * Checks whether the "stocks" table is empty, and if so, inserts all 50 NIFTY 50 stocks
     * inside a single JDBC batch transaction.
     */
    public void seedNifty50IfEmpty() {
        String countSql = "SELECT COUNT(*) FROM stocks";

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement countPs = conn.prepareStatement(countSql);
             ResultSet rs = countPs.executeQuery()) {

            if (rs.next() && rs.getInt(1) > 0) {
                return; // Stocks already exist in MySQL
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to check stocks count: " + e.getMessage(), e);
        }

        List<Stock> nifty50 = createDefaultNifty50Catalog();
        String insertSql = "INSERT IGNORE INTO stocks " +
            "(ticker, company_name, exchange, sector, base_price, current_price, day_high, day_low, volume, volatility) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        try (Connection conn = DatabaseManager.getConnection()) {
            conn.setAutoCommit(false); // Begin transaction

            try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                for (Stock stock : nifty50) {
                    ps.setString(1, stock.getTicker());
                    ps.setString(2, stock.getCompanyName());
                    ps.setString(3, stock.getExchange());
                    ps.setString(4, stock.getSector());
                    ps.setDouble(5, stock.getBasePrice());
                    ps.setDouble(6, stock.getCurrentPrice());
                    ps.setDouble(7, stock.getDayHigh());
                    ps.setDouble(8, stock.getDayLow());
                    ps.setLong(9, stock.getVolume());
                    ps.setDouble(10, stock.getVolatility());
                    ps.addBatch();
                }
                ps.executeBatch();
                conn.commit(); // Commit all 50 rows together
            } catch (SQLException e) {
                conn.rollback(); // Rollback if batch fails
                throw e;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to seed NIFTY 50 stocks: " + e.getMessage(), e);
        }
    }

    /**
     * Loads all stocks from the "stocks" table ordered alphabetically by ticker.
     */
    public List<Stock> loadAllStocks() {
        String sql = "SELECT ticker, company_name, exchange, sector, base_price, " +
                     "current_price, day_high, day_low, volume, volatility " +
                     "FROM stocks ORDER BY ticker ASC";
        List<Stock> stocks = new ArrayList<>();

        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {

            while (rs.next()) {
                String ticker = rs.getString("ticker");
                String companyName = rs.getString("company_name");
                String exchange = rs.getString("exchange");
                String sector = rs.getString("sector");
                double basePrice = rs.getDouble("base_price");
                double currentPrice = rs.getDouble("current_price");
                double dayHigh = rs.getDouble("day_high");
                double dayLow = rs.getDouble("day_low");
                long volume = rs.getLong("volume");
                double volatility = rs.getDouble("volatility");

                Stock stock = new Stock(
                    ticker, companyName, exchange, sector,
                    basePrice, currentPrice, dayHigh, dayLow, volume, volatility
                );
                stocks.add(stock);
            }
            return stocks;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to load NIFTY 50 stocks: " + e.getMessage(), e);
        }
    }

    /**
     * Updates live price, day high/low, and volume for a single stock in MySQL.
     */
    public void updateStockQuote(Stock stock) {
        try (Connection conn = DatabaseManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(QUOTE_UPDATE_SQL)) {

            bindQuoteUpdate(ps, stock);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DatabaseException("Failed to update stock quote: " + e.getMessage(), e);
        }
    }

    /**
     * Updates quotes for multiple stocks at once using JDBC batching inside a transaction.
     */
    public void updateAllQuotes(Collection<Stock> stocks) {
        if (stocks == null || stocks.isEmpty()) {
            return;
        }

        try (Connection conn = DatabaseManager.getConnection()) {
            conn.setAutoCommit(false); // Begin transaction

            try (PreparedStatement ps = conn.prepareStatement(QUOTE_UPDATE_SQL)) {
                for (Stock stock : stocks) {
                    bindQuoteUpdate(ps, stock);
                    ps.addBatch();
                }
                ps.executeBatch();
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to batch-update stock quotes: " + e.getMessage(), e);
        }
    }

    // Fills the 5 placeholders in QUOTE_UPDATE_SQL for one Stock.
    private void bindQuoteUpdate(PreparedStatement ps, Stock stock) throws SQLException {
        ps.setDouble(1, stock.getCurrentPrice());
        ps.setDouble(2, stock.getDayHigh());
        ps.setDouble(3, stock.getDayLow());
        ps.setLong(4, stock.getVolume());
        ps.setString(5, stock.getTicker());
    }

    /**
     * Builds the default catalog of 50 NIFTY 50 stocks with initial prices and sectors.
     */
    public static List<Stock> createDefaultNifty50Catalog() {
        List<Stock> list = new ArrayList<>();
        addNifty(list, "RELIANCE",   "Reliance Industries Ltd",           "Energy",         2900.00, 0.014);
        addNifty(list, "TCS",        "Tata Consultancy Services Ltd",     "IT",             3800.00, 0.012);
        addNifty(list, "HDFCBANK",   "HDFC Bank Ltd",                     "Banking",        1650.00, 0.013);
        addNifty(list, "ICICIBANK",  "ICICI Bank Ltd",                    "Banking",        1280.00, 0.015);
        addNifty(list, "BHARTIARTL", "Bharti Airtel Ltd",                 "Telecom",        1590.00, 0.015);
        addNifty(list, "INFY",       "Infosys Ltd",                       "IT",             1500.00, 0.014);
        addNifty(list, "SBIN",       "State Bank of India",               "Banking",         825.00, 0.018);
        addNifty(list, "LT",         "Larsen & Toubro Ltd",               "Infrastructure", 3580.00, 0.015);
        addNifty(list, "ITC",        "ITC Ltd",                           "FMCG",            475.00, 0.011);
        addNifty(list, "HINDUNILVR", "Hindustan Unilever Ltd",            "FMCG",           2420.00, 0.011);
        addNifty(list, "AXISBANK",   "Axis Bank Ltd",                     "Banking",        1160.00, 0.017);
        addNifty(list, "KOTAKBANK",  "Kotak Mahindra Bank Ltd",           "Banking",        1790.00, 0.014);
        addNifty(list, "BAJFINANCE", "Bajaj Finance Ltd",                 "Finance",        6950.00, 0.019);
        addNifty(list, "MARUTI",     "Maruti Suzuki India Ltd",           "Automobile",    11850.00, 0.015);
        addNifty(list, "SUNPHARMA",  "Sun Pharmaceutical Industries Ltd", "Pharma",         1820.00, 0.014);
        addNifty(list, "TITAN",      "Titan Company Ltd",                 "Consumer",       3340.00, 0.016);
        addNifty(list, "ASIANPAINT", "Asian Paints Ltd",                  "Consumer",       2510.00, 0.015);
        addNifty(list, "HCLTECH",    "HCL Technologies Ltd",              "IT",             1840.00, 0.015);
        addNifty(list, "NTPC",       "NTPC Ltd",                          "Power",           375.00, 0.016);
        addNifty(list, "ONGC",       "Oil & Natural Gas Corporation Ltd", "Energy",          260.00, 0.018);
        addNifty(list, "TATAMOTORS", "Tata Motors Ltd",                   "Automobile",      980.00, 0.021);
        addNifty(list, "ULTRACEMCO", "UltraTech Cement Ltd",              "Materials",     11200.00, 0.014);
        addNifty(list, "M&M",        "Mahindra & Mahindra Ltd",           "Automobile",     2980.00, 0.018);
        addNifty(list, "POWERGRID",  "Power Grid Corporation of India",   "Power",           315.00, 0.015);
        addNifty(list, "WIPRO",      "Wipro Ltd",                         "IT",              560.00, 0.016);
        addNifty(list, "COALINDIA",  "Coal India Ltd",                    "Energy",          435.00, 0.017);
        addNifty(list, "ADANIENT",   "Adani Enterprises Ltd",             "Conglomerate",   2540.00, 0.026);
        addNifty(list, "ADANIPORTS", "Adani Ports and SEZ Ltd",           "Infrastructure", 1240.00, 0.022);
        addNifty(list, "JSWSTEEL",   "JSW Steel Ltd",                     "Metals",          960.00, 0.019);
        addNifty(list, "TATASTEEL",  "Tata Steel Ltd",                    "Metals",          148.00, 0.020);
        addNifty(list, "BAJAJFINSV", "Bajaj Finserv Ltd",                 "Finance",        1680.00, 0.018);
        addNifty(list, "TECHM",      "Tech Mahindra Ltd",                 "IT",             1690.00, 0.016);
        addNifty(list, "NESTLEIND",  "Nestle India Ltd",                  "FMCG",           2260.00, 0.012);
        addNifty(list, "GRASIM",     "Grasim Industries Ltd",             "Materials",      2620.00, 0.015);
        addNifty(list, "INDUSINDBK", "IndusInd Bank Ltd",                 "Banking",        1020.00, 0.022);
        addNifty(list, "HINDALCO",   "Hindalco Industries Ltd",           "Metals",          655.00, 0.020);
        addNifty(list, "CIPLA",      "Cipla Ltd",                         "Pharma",         1495.00, 0.015);
        addNifty(list, "DRREDDY",    "Dr. Reddy's Laboratories Ltd",      "Pharma",         1245.00, 0.014);
        addNifty(list, "BRITANNIA",  "Britannia Industries Ltd",          "FMCG",           4920.00, 0.013);
        addNifty(list, "EICHERMOT",  "Eicher Motors Ltd",                 "Automobile",     4860.00, 0.017);
        addNifty(list, "APOLLOHOSP", "Apollo Hospitals Enterprise Ltd",   "Healthcare",     6920.00, 0.016);
        addNifty(list, "HEROMOTOCO", "Hero MotoCorp Ltd",                 "Automobile",     4640.00, 0.017);
        addNifty(list, "BPCL",       "Bharat Petroleum Corporation Ltd",  "Energy",          305.00, 0.019);
        addNifty(list, "SBILIFE",    "SBI Life Insurance Company Ltd",    "Insurance",      1520.00, 0.015);
        addNifty(list, "HDFCLIFE",   "HDFC Life Insurance Company Ltd",   "Insurance",       645.00, 0.016);
        addNifty(list, "SHRIRAMFIN", "Shriram Finance Ltd",               "Finance",        2960.00, 0.021);
        addNifty(list, "TATACONSUM", "Tata Consumer Products Ltd",        "FMCG",            985.00, 0.015);
        addNifty(list, "BEL",        "Bharat Electronics Ltd",            "Defence",         295.00, 0.021);
        addNifty(list, "TRENT",      "Trent Ltd",                         "Retail",         6850.00, 0.023);
        addNifty(list, "BAJAJ-AUTO", "Bajaj Auto Ltd",                    "Automobile",     9450.00, 0.016);
        return list;
    }

    private static void addNifty(List<Stock> list, String ticker, String company, String sector, double price, double vol) {
        list.add(new Stock(ticker, company, "NSE", sector, price, price, price, price, 0L, vol));
    }
}
