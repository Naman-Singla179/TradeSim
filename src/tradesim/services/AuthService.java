package tradesim.services;

import tradesim.dao.PortfolioDAO;
import tradesim.dao.UserDAO;
import tradesim.exceptions.AuthenticationException;
import tradesim.models.Portfolio;
import tradesim.models.User;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

public class AuthService {
    private final UserDAO userDAO;
    private final PortfolioDAO portfolioDAO;
    private final TradeSettlementService settlementService;
    private int userCounter = 100;
    private final SecureRandom secureRandom = new SecureRandom();

    public AuthService(UserDAO userDAO, PortfolioDAO portfolioDAO, TradeSettlementService settlementService) {
        this.userDAO = userDAO;
        this.portfolioDAO = portfolioDAO;
        this.settlementService = settlementService;
    }

    public synchronized void syncUserCounter(int minValue) {
        if (minValue > userCounter) {
            userCounter = minValue;
        }
    }

    private synchronized int nextUserNumber() {
        return ++userCounter;
    }

    public User register(String username, String rawPassword, double initialDeposit) {
        if (username == null || username.trim().length() < 3) {
            throw new AuthenticationException("Username must be at least 3 characters.");
        }
        if (rawPassword == null || rawPassword.length() < 4) {
            throw new AuthenticationException("Password must be at least 4 characters.");
        }
        if (initialDeposit < 0.0) {
            throw new AuthenticationException("Initial virtual deposit cannot be negative.");
        }

        String cleanName = username.trim();
        if (userDAO.findByUsername(cleanName) != null) {
            throw new AuthenticationException("Username '" + cleanName + "' already exists. Choose another.");
        }

        String salt = generateSalt();
        String hash = hashPassword(salt, rawPassword);
        String userId = "USR-" + nextUserNumber();

        User user = new User(userId, cleanName, hash, salt, initialDeposit, 0.0, false, System.currentTimeMillis());
        Portfolio portfolio = new Portfolio(userId);

        userDAO.insertUser(user);
        settlementService.registerUser(user, portfolio);
        return user;
    }

    public User login(String username, String rawPassword) {
        if (username == null || username.trim().isEmpty() || rawPassword == null) {
            throw new AuthenticationException("Username and password are required.");
        }
        User dbUser = userDAO.findByUsername(username.trim());
        if (dbUser == null || dbUser.isBot()) {
            throw new AuthenticationException("Invalid username or password.");
        }
        String candidateHash = hashPassword(dbUser.getPasswordSalt(), rawPassword);
        byte[] a = candidateHash.getBytes(StandardCharsets.UTF_8);
        byte[] b = dbUser.getPasswordHash().getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(a, b)) {
            throw new AuthenticationException("Invalid username or password.");
        }

        User existing = settlementService.findUserOrNull(dbUser.getUserId());
        if (existing != null) {
            return existing;
        }
        Portfolio portfolio = portfolioDAO.loadPortfolio(dbUser.getUserId());
        settlementService.registerUser(dbUser, portfolio);
        return dbUser;
    }

    public User createSystemUserIfMissing(String userId, String username, double initialDeposit, boolean isBot) {
        User inMemory = settlementService.findUserOrNull(userId);
        if (inMemory != null) {
            return inMemory;
        }
        User existing = userDAO.findById(userId);
        if (existing != null) {
            Portfolio existingPort = portfolioDAO.loadPortfolio(existing.getUserId());
            settlementService.registerUser(existing, existingPort);
            return existing;
        }
        String salt = generateSalt();
        String hash = hashPassword(salt, "system-bot-secret");
        User sys = new User(userId, username, hash, salt, initialDeposit, 0.0, isBot, System.currentTimeMillis());
        Portfolio port = new Portfolio(userId);
        userDAO.insertUser(sys);
        settlementService.registerUser(sys, port);
        return sys;
    }

    private String generateSalt() {
        byte[] bytes = new byte[16];
        secureRandom.nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private String hashPassword(String salt, String rawPassword) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((salt + ":" + rawPassword).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}