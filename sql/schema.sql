CREATE DATABASE IF NOT EXISTS tradesim;
USE tradesim;

CREATE TABLE IF NOT EXISTS users (
    user_id VARCHAR(36) PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    password_hash VARCHAR(128) NOT NULL,
    password_salt VARCHAR(64) NOT NULL,
    cash_balance DOUBLE NOT NULL,
    reserved_cash DOUBLE NOT NULL DEFAULT 0.0,
    is_bot TINYINT(1) NOT NULL DEFAULT 0,
    created_at BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS stocks (
    ticker VARCHAR(20) PRIMARY KEY,
    company_name VARCHAR(120) NOT NULL,
    exchange VARCHAR(20) NOT NULL DEFAULT 'NSE',
    sector VARCHAR(50) NOT NULL DEFAULT 'NIFTY 50',
    base_price DOUBLE NOT NULL,
    current_price DOUBLE NOT NULL,
    day_high DOUBLE NOT NULL,
    day_low DOUBLE NOT NULL,
    volume BIGINT NOT NULL DEFAULT 0,
    volatility DOUBLE NOT NULL DEFAULT 0.015
);

CREATE TABLE IF NOT EXISTS portfolio_holdings (
    user_id VARCHAR(36) NOT NULL,
    ticker VARCHAR(20) NOT NULL,
    quantity INT NOT NULL,
    reserved_quantity INT NOT NULL DEFAULT 0,
    avg_buy_price DOUBLE NOT NULL,
    realized_pnl DOUBLE NOT NULL DEFAULT 0.0,
    PRIMARY KEY (user_id, ticker),
    FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE,
    FOREIGN KEY (ticker) REFERENCES stocks(ticker) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS orders (
    order_id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(36) NOT NULL,
    ticker VARCHAR(20) NOT NULL,
    order_type VARCHAR(10) NOT NULL,
    execution_type VARCHAR(15) NOT NULL,
    quantity INT NOT NULL,
    remaining_quantity INT NOT NULL,
    limit_price DOUBLE NOT NULL,
    trigger_price DOUBLE NOT NULL DEFAULT 0.0,
    reserved_cash DOUBLE NOT NULL DEFAULT 0.0,
    trigger_as_market TINYINT(1) NOT NULL DEFAULT 0,
    status VARCHAR(20) NOT NULL,
    created_at BIGINT NOT NULL,
    FOREIGN KEY (user_id) REFERENCES users(user_id),
    FOREIGN KEY (ticker) REFERENCES stocks(ticker)
);

CREATE TABLE IF NOT EXISTS transaction_ledger (
    receipt_id VARCHAR(36) PRIMARY KEY,
    buy_order_id VARCHAR(36) NOT NULL,
    sell_order_id VARCHAR(36) NOT NULL,
    buyer_user_id VARCHAR(36) NOT NULL,
    seller_user_id VARCHAR(36) NOT NULL,
    ticker VARCHAR(20) NOT NULL,
    executed_qty INT NOT NULL,
    executed_price DOUBLE NOT NULL,
    brokerage_fee DOUBLE NOT NULL,
    total_amount DOUBLE NOT NULL,
    execution_time BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS nse_historical_data (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticker VARCHAR(20) NOT NULL,
    trade_date DATE NOT NULL,
    open_price DOUBLE NOT NULL,
    high_price DOUBLE NOT NULL,
    low_price DOUBLE NOT NULL,
    close_price DOUBLE NOT NULL,
    volume BIGINT NOT NULL,
    UNIQUE KEY uk_ticker_date (ticker, trade_date),
    FOREIGN KEY (ticker) REFERENCES stocks(ticker) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS simulation_reports (
    report_id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(36) NOT NULL,
    mode VARCHAR(20) NOT NULL,
    tickers VARCHAR(255) NOT NULL,
    strategy_name VARCHAR(120) NOT NULL,
    period_label VARCHAR(100) NOT NULL,
    starting_capital DOUBLE NOT NULL,
    final_net_worth DOUBLE NOT NULL,
    return_percent DOUBLE NOT NULL,
    total_trades INT NOT NULL,
    winning_trades INT NOT NULL,
    max_drawdown_percent DOUBLE NOT NULL,
    created_at BIGINT NOT NULL
);
