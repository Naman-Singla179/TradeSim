package tradesim.models;

import tradesim.exceptions.InsufficientFundsException;

public class User {
    private final String userId;
    private final String username;
    private final String passwordHash;
    private final String passwordSalt;
    private double cashBalance;
    private double reservedCash;
    private final boolean bot;
    private final long createdAt;

    public User(String userId, String username, double initialDeposit) {
        this(userId, username, "", "", initialDeposit, 0.0, false, System.currentTimeMillis());
    }

    public User(String userId, String username, String passwordHash, String passwordSalt,
                double cashBalance, double reservedCash, boolean bot, long createdAt) {
        if (userId == null || userId.trim().isEmpty() || username == null || username.trim().isEmpty()) {
            throw new IllegalArgumentException("User ID and username cannot be empty.");
        }
        if (cashBalance < 0.0 || reservedCash < 0.0) {
            throw new IllegalArgumentException("Cash balance and reserved cash cannot be negative.");
        }
        this.userId = userId;
        this.username = username.trim();
        this.passwordHash = (passwordHash == null) ? "" : passwordHash;
        this.passwordSalt = (passwordSalt == null) ? "" : passwordSalt;
        this.cashBalance = Stock.round2(cashBalance);
        this.reservedCash = Stock.round2(reservedCash);
        this.bot = bot;
        this.createdAt = createdAt;
    }

    public synchronized void debit(double amount) {
        if (amount <= 0.0) {
            throw new IllegalArgumentException("Debit amount must be positive.");
        }
        if (this.cashBalance < amount) {
            if (Math.abs(this.cashBalance - amount) < 1e-4) {
                this.cashBalance = 0.0;
                return;
            }
            throw new InsufficientFundsException(
                String.format("Insufficient funds. Required: Rs. %.2f, Available: Rs. %.2f", amount, this.cashBalance)
            );
        }
        this.cashBalance = Stock.round2(this.cashBalance - amount);
        if (Math.abs(this.cashBalance) < 1e-6) {
            this.cashBalance = 0.0;
        }
    }

    public synchronized void credit(double amount) {
        if (amount <= 0.0) {
            throw new IllegalArgumentException("Credit amount must be positive.");
        }
        this.cashBalance = Stock.round2(this.cashBalance + amount);
    }

    public synchronized void reserveCash(double amount) {
        if (amount <= 0.0) {
            throw new IllegalArgumentException("Reserve amount must be positive.");
        }
        if (this.cashBalance < amount) {
            if (Math.abs(this.cashBalance - amount) < 1e-4) {
                this.reservedCash = Stock.round2(this.reservedCash + this.cashBalance);
                this.cashBalance = 0.0;
                return;
            }
            throw new InsufficientFundsException(
                String.format("Insufficient available cash to reserve. Required: Rs. %.2f, Available: Rs. %.2f",
                    amount, this.cashBalance)
            );
        }
        this.cashBalance = Stock.round2(this.cashBalance - amount);
        this.reservedCash = Stock.round2(this.reservedCash + amount);
    }

    public synchronized void releaseReservedCash(double amount) {
        if (amount <= 0.0) return;
        double actualRelease = Math.min(this.reservedCash, amount);
        this.reservedCash = Stock.round2(this.reservedCash - actualRelease);
        this.cashBalance = Stock.round2(this.cashBalance + actualRelease);
    }

    public synchronized void settleReservedBuy(double reservedToRelease, double actualCost) {
        if (actualCost <= 0.0) {
            throw new IllegalArgumentException("Actual settlement cost must be positive.");
        }
        double effectiveReserved = Math.min(this.reservedCash, Math.max(0.0, reservedToRelease));
        if (actualCost <= effectiveReserved + 1e-4) {
            double refund = Math.max(0.0, effectiveReserved - actualCost);
            this.reservedCash = Stock.round2(Math.max(0.0, this.reservedCash - effectiveReserved));
            this.cashBalance = Stock.round2(this.cashBalance + refund);
        } else {
            double shortfall = actualCost - effectiveReserved;
            if (this.cashBalance + 1e-4 < shortfall) {
                throw new InsufficientFundsException(
                    String.format("Insufficient funds during settlement. Required extra: Rs. %.2f, Available: Rs. %.2f",
                        shortfall, this.cashBalance)
                );
            }
            this.reservedCash = Stock.round2(Math.max(0.0, this.reservedCash - effectiveReserved));
            this.cashBalance = Stock.round2(Math.max(0.0, this.cashBalance - shortfall));
        }
    }

    public synchronized void restoreBalances(double cashBalance, double reservedCash) {
        this.cashBalance = Stock.round2(Math.max(0.0, cashBalance));
        this.reservedCash = Stock.round2(Math.max(0.0, reservedCash));
    }

    public String getUserId() { return userId; }
    public String getUsername() { return username; }
    public String getPasswordHash() { return passwordHash; }
    public String getPasswordSalt() { return passwordSalt; }
    public synchronized double getCashBalance() { return cashBalance; }
    public synchronized double getReservedCash() { return reservedCash; }
    public synchronized double getTotalCash() { return Stock.round2(cashBalance + reservedCash); }
    public boolean isBot() { return bot; }
    public long getCreatedAt() { return createdAt; }

    @Override
    public synchronized String toString() {
        return String.format("User[%s | %s | Available: Rs. %,.2f | Reserved: Rs. %,.2f]",
            userId, username, cashBalance, reservedCash);
    }
}
