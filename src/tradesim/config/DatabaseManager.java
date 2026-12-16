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

public class DatabaseManager {
    /** Callback unit of work executed inside a single atomic JDBC transaction. */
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

    static {
        loadConfiguration();
    }

    public static synchronized void loadConfiguration() {
        File configFile = new File(CONFIG_FILE);
        if (configFile.exists()) {
            Properties props = new Properties();
            try (FileInputStream fis = new FileInputStream(configFile)) {
                props.load(fis);
                String u = props.getProperty("db.url");
                String usr = props.getProperty("db.user");
                String pwd = props.getProperty("db.password");
                if (u != null && !u.trim().isEmpty()) jdbcUrl = normalizeJdbcUrl(u);
                if (usr != null && !usr.trim().isEmpty()) username = usr.trim();
                if (pwd != null) password = pwd;
            } catch (IOException ignored) {
                // Fallback to defaults / environment variables
            }
        }

        String envUrl = System.getenv("TRADESIM_DB_URL");
        String envUser = System.getenv("TRADESIM_DB_USER");
        String envPass = System.getenv("TRADESIM_DB_PASS");
        if (envUrl != null && !envUrl.trim().isEmpty()) jdbcUrl = normalizeJdbcUrl(envUrl);
        if (envUser != null && !envUser.trim().isEmpty()) username = envUser.trim();
        if (envPass != null) password = envPass;
    }

    /** Accepts full JDBC URLs or shorthand host:port values like "localhost:3306". */
    private static String normalizeJdbcUrl(String rawUrl) {
        String clean = rawUrl.trim();
        if (clean.startsWith("jdbc:")) {
            return clean;
        }
        if ("localhost".equalsIgnoreCase(clean)) {
            return DEFAULT_URL;
        }
        if (clean.matches("^[a-zA-Z0-9.-]+:\\d+$")) {
            return "jdbc:mysql://" + clean
                + "/tradesim?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Kolkata";
        }
        return clean;
    }

    /**
     * Validates and initializes schema with supplied credentials BEFORE persisting to db.properties,
     * rolling back in-memory settings if the connection attempt fails.
     */
    public static synchronized void connectAndInitialize(String url, String user, String pass, boolean saveToFile) {
        String prevUrl = jdbcUrl;
        String prevUser = username;
        String prevPass = password;

        if (url != null && !url.trim().isEmpty()) jdbcUrl = normalizeJdbcUrl(url);
        if (user != null && !user.trim().isEmpty()) username = user.trim();
        if (pass != null) password = pass;

        try {
            initializeSchema();
            if (saveToFile) {
                saveConfigurationToFile();
            }
        } catch (RuntimeException ex) {
            jdbcUrl = prevUrl;
            username = prevUser;
            password = prevPass;
            throw ex;
        }
    }

    private static void saveConfigurationToFile() {
        Properties props = new Properties();
        props.setProperty("db.url", jdbcUrl);
        props.setProperty("db.user", username);
        props.setProperty("db.password", password);
        try (FileOutputStream fos = new FileOutputStream(CONFIG_FILE)) {
            props.store(fos, "TradeSim v2.0 MySQL Configuration");
        } catch (IOException e) {
            throw new DatabaseException("Failed to write db.properties: " + e.getMessage(), e);
        }
    }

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

    public static Connection getConnection() throws SQLException {
        ensureDriverLoaded();
        return DriverManager.getConnection(jdbcUrl, username, password);
    }

    /** Executes JDBC work inside an atomic commit/rollback transaction. */
    public static void executeInTransaction(SqlTransaction work, String errorMessage) {
        try (Connection conn = getConnection()) {
            conn.setAutoCommit(false);
            try {
                work.execute(conn);
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new DatabaseException(errorMessage + ": " + e.getMessage(), e);
        }
    }

    public static Date addDays(Date base, int deltaDays) {
        Calendar cal = Calendar.getInstance();
        cal.setTime(base);
        if (deltaDays != 0) {
            cal.add(Calendar.DAY_OF_MONTH, deltaDays);
        }
        return toSqlDate(cal);
    }

    public static Date toSqlDate(Calendar cal) {
        return Date.valueOf(String.format("%04d-%02d-%02d",
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH)));
    }

    public static void initializeSchema() {
        ensureDriverLoaded();
        File schemaFile = new File("sql/schema.sql");
        if (!schemaFile.exists()) {
            throw new DatabaseException("Schema file not found: " + schemaFile.getPath(), null);
        }

        StringBuilder fullSql = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new FileReader(schemaFile))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (!trimmed.startsWith("--")) {
                    fullSql.append(line).append('\n');
                }
            }
        } catch (IOException e) {
            throw new DatabaseException("Failed to read sql/schema.sql: " + e.getMessage(), e);
        }

        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement()) {
            for (String rawStmt : fullSql.toString().split(";")) {
                String sql = rawStmt.trim();
                String upper = sql.toUpperCase();
                if (sql.isEmpty() || upper.startsWith("CREATE DATABASE") || upper.startsWith("USE ")) {
                    continue;
                }
                stmt.execute(sql);
            }
        } catch (SQLException e) {
            throw new DatabaseException("Failed to initialize MySQL schema: " + e.getMessage(), e);
        }
    }

    public static int getMaxNumericId(String selectSql, String prefix, int defaultMin, String errorLabel) {
        int max = defaultMin;
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(selectSql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String id = rs.getString(1);
                if (id != null && id.startsWith(prefix)) {
                    int dash = id.lastIndexOf('-');
                    if (dash >= 0 && dash + 1 < id.length()) {
                        try {
                            int num = Integer.parseInt(id.substring(dash + 1));
                            if (num > max) max = num;
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }
            return max;
        } catch (SQLException e) {
            throw new DatabaseException("Failed to read " + errorLabel + ": " + e.getMessage(), e);
        }
    }

    public static synchronized String getJdbcUrl() { return jdbcUrl; }
    public static synchronized String getUsername() { return username; }
}
