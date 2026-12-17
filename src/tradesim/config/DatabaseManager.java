package tradesim.config;

import tradesim.exceptions.DatabaseException;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Calendar;
import java.util.Properties;

/**
 * Manages MySQL JDBC configuration, driver loading, database connections,
 * schema creation, and transaction handling.
 */
public class DatabaseManager {

    /**
     * Simple interface used by service classes to run multiple SQL operations
     * inside a single atomic transaction (commit all or rollback all).
     */
    public interface SqlTransaction {
        void execute(Connection conn) throws SQLException;
    }

    private static final String DEFAULT_URL =
        "jdbc:mysql://localhost:3306/tradesim?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Kolkata";
    private static final String CONFIG_FILE = "db.properties";

    private static String jdbcUrl = DEFAULT_URL;
    private static String username = "root";
    private static String password = "";
    private static boolean driverLoaded = false;

    // Load saved settings automatically when this class is first loaded.
    static {
        loadConfiguration();
    }

    /**
     * Reads database URL, username, and password from db.properties (if it exists)
     * and applies optional environment variable overrides.
     */
    public static synchronized void loadConfiguration() {
        File configFile = new File(CONFIG_FILE);

        if (configFile.exists()) {
            Properties props = new Properties();
            try (FileInputStream input = new FileInputStream(configFile)) {
                props.load(input);

                String fileUrl = props.getProperty("db.url");
                String fileUser = props.getProperty("db.user");
                String filePassword = props.getProperty("db.password");

                if (fileUrl != null && !fileUrl.trim().isEmpty()) {
                    jdbcUrl = normalizeJdbcUrl(fileUrl);
                }
                if (fileUser != null && !fileUser.trim().isEmpty()) {
                    username = fileUser.trim();
                }
                if (filePassword != null) {
                    password = filePassword;
                }
            } catch (IOException ignored) {
                // If file cannot be read, keep default values or environment overrides.
            }
        }

        // Allow optional environment variables to override file configuration.
        String envUrl = System.getenv("TRADESIM_DB_URL");
        String envUser = System.getenv("TRADESIM_DB_USER");
        String envPass = System.getenv("TRADESIM_DB_PASS");

        if (envUrl != null && !envUrl.trim().isEmpty()) {
            jdbcUrl = normalizeJdbcUrl(envUrl);
        }
        if (envUser != null && !envUser.trim().isEmpty()) {
            username = envUser.trim();
        }
        if (envPass != null) {
            password = envPass;
        }
    }

    /**
     * Converts shorthand inputs like "localhost" or "localhost:3306" into a full MySQL JDBC URL.
     */
    private static String normalizeJdbcUrl(String rawUrl) {
        String cleanUrl = rawUrl.trim();

        if (cleanUrl.startsWith("jdbc:")) {
            return cleanUrl;
        }
        if (cleanUrl.equalsIgnoreCase("localhost")) {
            return DEFAULT_URL;
        }
        if (isHostAndPort(cleanUrl)) {
            return "jdbc:mysql://" + cleanUrl
                + "/tradesim?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Kolkata";
        }
        return cleanUrl;
    }

    // Checks if a string looks like "hostname:port" (for example, "localhost:3306").
    private static boolean isHostAndPort(String text) {
        int colonIndex = text.indexOf(':');
        if (colonIndex <= 0 || colonIndex == text.length() - 1) {
            return false;
        }
        String host = text.substring(0, colonIndex);
        String port = text.substring(colonIndex + 1);
        if (host.contains("/")) {
            return false;
        }
        for (int i = 0; i < port.length(); i++) {
            if (!Character.isDigit(port.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Tests new database credentials by initializing the schema, then optionally saves
     * them to db.properties. Restores previous credentials if the connection fails.
     */
    public static synchronized void connectAndInitialize(String url, String user, String pass, boolean saveToFile) {
        String previousUrl = jdbcUrl;
        String previousUser = username;
        String previousPass = password;

        if (url != null && !url.trim().isEmpty()) {
            jdbcUrl = normalizeJdbcUrl(url);
        }
        if (user != null && !user.trim().isEmpty()) {
            username = user.trim();
        }
        if (pass != null) {
            password = pass;
        }

        try {
            initializeSchema();
            if (saveToFile) {
                saveConfigurationToFile();
            }
        } catch (RuntimeException ex) {
            // Roll back in-memory settings so invalid credentials are not kept.
            jdbcUrl = previousUrl;
            username = previousUser;
            password = previousPass;
            throw ex;
        }
    }

    // Saves current JDBC credentials into db.properties.
    private static void saveConfigurationToFile() {
        Properties props = new Properties();
        props.setProperty("db.url", jdbcUrl);
        props.setProperty("db.user", username);
        props.setProperty("db.password", password);

        try (FileOutputStream output = new FileOutputStream(CONFIG_FILE)) {
            props.store(output, "TradeSim v2.0 MySQL Configuration");
        } catch (IOException e) {
            throw new DatabaseException("Failed to write db.properties: " + e.getMessage(), e);
        }
    }

    /**
     * Loads the MySQL JDBC driver class once into memory.
     */
    public static synchronized void ensureDriverLoaded() {
        if (!driverLoaded) {
            try {
                Class.forName("com.mysql.cj.jdbc.Driver");
                driverLoaded = true;
            } catch (ClassNotFoundException e) {
                throw new DatabaseException(
                    "MySQL JDBC Driver not found. Ensure lib/mysql-connector-j-*.jar is on the classpath.", e
                );
            }
        }
    }

    /**
     * Opens and returns a new MySQL Connection using the configured credentials.
     */
    public static Connection getConnection() throws SQLException {
        ensureDriverLoaded();
        return DriverManager.getConnection(jdbcUrl, username, password);
    }

    /**
     * Runs a group of JDBC operations inside one transaction.
     * Commits if everything succeeds, or rolls back all changes if an error occurs.
     */
    public static void executeInTransaction(SqlTransaction work, String errorMessage) {
        try (Connection conn = getConnection()) {
            conn.setAutoCommit(false); // Start manual transaction

            try {
                work.execute(conn);
                conn.commit(); // Save all changes permanently
            } catch (SQLException e) {
                conn.rollback(); // Undo all changes on failure
                throw e;
            }
        } catch (SQLException e) {
            throw new DatabaseException(errorMessage + ": " + e.getMessage(), e);
        }
    }

    /**
     * Returns a java.sql.Date shifted forward or backward by the given number of days.
     */
    public static Date addDays(Date baseDate, int deltaDays) {
        Calendar cal = Calendar.getInstance();
        cal.setTime(baseDate);
        if (deltaDays != 0) {
            cal.add(Calendar.DAY_OF_MONTH, deltaDays);
        }
        return toSqlDate(cal);
    }

    /**
     * Converts a Java Calendar object into a java.sql.Date (YYYY-MM-DD).
     */
    public static Date toSqlDate(Calendar cal) {
        int year = cal.get(Calendar.YEAR);
        int month = cal.get(Calendar.MONTH) + 1; // Calendar months start at 0
        int day = cal.get(Calendar.DAY_OF_MONTH);
        String formatted = String.format("%04d-%02d-%02d", year, month, day);
        return Date.valueOf(formatted);
    }

    /**
     * Reads sql/schema.sql and executes each SQL statement to create missing tables.
     */
    public static void initializeSchema() {
        ensureDriverLoaded();

        File schemaFile = new File("sql/schema.sql");
        if (!schemaFile.exists()) {
            throw new DatabaseException("Schema file not found: " + schemaFile.getPath(), null);
        }

        // Step 1: Read the SQL file while skipping "--" comment lines.
        StringBuilder fullSql = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new FileReader(schemaFile))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.trim().startsWith("--")) {
                    fullSql.append(line).append('\n');
                }
            }
        } catch (IOException e) {
            throw new DatabaseException("Failed to read sql/schema.sql: " + e.getMessage(), e);
        }

        // Step 2: Split by ";" and execute each table creation statement.
        String[] statements = fullSql.toString().split(";");
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement()) {

            for (String rawStatement : statements) {
                String sql = rawStatement.trim();
                String upperSql = sql.toUpperCase();

                if (sql.isEmpty()) {
                    continue;
                }
                // Skip CREATE DATABASE and USE because jdbcUrl already selects/creates "tradesim".
                if (upperSql.startsWith("CREATE DATABASE") || upperSql.startsWith("USE ")) {
                    continue;
                }
                stmt.execute(sql);
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to initialize MySQL schema: " + e.getMessage(), e);
        }
    }

    /**
     * Reads all string IDs (like "USR-101", "ORD-B-105") and returns the highest numeric suffix.
     */
    public static int getMaxNumericId(String selectSql, String prefix, int defaultMin, String errorLabel) {
        int maxNumber = defaultMin;

        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(selectSql);
             ResultSet rs = ps.executeQuery()) {

            while (rs.next()) {
                String id = rs.getString(1);
                if (id != null && id.startsWith(prefix)) {
                    int lastDashIndex = id.lastIndexOf('-');
                    if (lastDashIndex >= 0 && lastDashIndex + 1 < id.length()) {
                        String numberPart = id.substring(lastDashIndex + 1);
                        try {
                            int number = Integer.parseInt(numberPart);
                            if (number > maxNumber) {
                                maxNumber = number;
                            }
                        } catch (NumberFormatException ignored) {
                            // Ignore non-numeric IDs
                        }
                    }
                }
            }
            return maxNumber;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to read " + errorLabel + ": " + e.getMessage(), e);
        }
    }

    public static synchronized String getJdbcUrl() {
        return jdbcUrl;
    }

    public static synchronized String getUsername() {
        return username;
    }
}
