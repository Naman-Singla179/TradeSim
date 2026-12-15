package tradesim.services;

import tradesim.exceptions.StockNotFoundException;
import tradesim.models.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class OrderBookManager {
    private final Map<String, OrderBook> books = Collections.synchronizedMap(new HashMap<String, OrderBook>());

    public OrderBook registerStock(String ticker) {
        if (ticker == null || ticker.trim().isEmpty()) {
            throw new IllegalArgumentException("Ticker cannot be null or empty.");
        }
        String symbol = ticker.trim().toUpperCase();
        synchronized (books) {
            OrderBook book = books.get(symbol);
            if (book == null) {
                book = new OrderBook(symbol);
                books.put(symbol, book);
            }
            return book;
        }
    }

    public OrderBook getOrderBook(String ticker) {
        if (ticker == null) throw new StockNotFoundException("Ticker cannot be null.");
        OrderBook book = books.get(ticker.trim().toUpperCase());
        if (book == null) throw new StockNotFoundException("No order book found for: " + ticker);
        return book;
    }

    public boolean hasStock(String ticker) {
        return ticker != null && books.containsKey(ticker.trim().toUpperCase());
    }

    public void addOrder(Order order) {
        if (order == null) throw new IllegalArgumentException("Order cannot be null.");
        getOrderBook(order.getTicker()).addOrder(order);
    }

    public List<Order> getActiveOrdersForUser(String userId) {
        List<Order> userOrders = new ArrayList<Order>();
        if (userId != null) {
            List<OrderBook> snapshot;
            synchronized (books) {
                snapshot = new ArrayList<OrderBook>(books.values());
            }
            for (OrderBook book : snapshot) {
                for (BuyOrder b : book.getAllBids()) {
                    if (b.getUserId().equals(userId) && !b.isClosed()) userOrders.add(b);
                }
                for (SellOrder s : book.getAllAsks()) {
                    if (s.getUserId().equals(userId) && !s.isClosed()) userOrders.add(s);
                }
            }
        }
        return userOrders;
    }

    @Override
    public String toString() {
        return "OrderBookManager[Registered Stocks: " + books.size() + "]";
    }
}
