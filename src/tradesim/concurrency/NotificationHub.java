package tradesim.concurrency;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Thread-safe notification buffer for market-wide events and per-user execution alerts.
 */
public class NotificationHub {
    private static final int MAX_BUFFER_SIZE = 200;

    private final Deque<String> marketEvents = new ArrayDeque<>();
    private final Map<String, Deque<String>> userAlerts = new HashMap<>();

    /** Records a market-wide notification event. */
    public synchronized void pushMarketEvent(String event) {
        if (event == null || event.trim().isEmpty()) {
            return;
        }
        appendBounded(marketEvents, event);
    }

    /** Records an alert targeted at a specific user. */
    public synchronized void pushUserAlert(String userId, String alert) {
        if (userId == null || userId.trim().isEmpty() || alert == null || alert.trim().isEmpty()) {
            return;
        }
        Deque<String> queue = userAlerts.get(userId);
        if (queue == null) {
            queue = new ArrayDeque<>();
            userAlerts.put(userId, queue);
        }
        appendBounded(queue, alert);
    }

    /** Returns and clears all queued alerts for the specified user. */
    public synchronized List<String> drainUserAlerts(String userId) {
        if (userId == null) {
            return Collections.emptyList();
        }
        Deque<String> queue = userAlerts.get(userId);
        if (queue == null || queue.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> drained = new ArrayList<>(queue);
        queue.clear();
        return drained;
    }

    /** Returns a snapshot of queued alerts for the specified user without clearing them. */
    public synchronized List<String> getUserAlerts(String userId) {
        if (userId == null) {
            return Collections.emptyList();
        }
        Deque<String> queue = userAlerts.get(userId);
        return (queue == null) ? Collections.emptyList() : new ArrayList<>(queue);
    }

    /** Returns and clears all queued market-wide events. */
    public synchronized List<String> drainMarketEvents() {
        if (marketEvents.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> drained = new ArrayList<>(marketEvents);
        marketEvents.clear();
        return drained;
    }

    /** Returns a snapshot of queued market-wide events without clearing them. */
    public synchronized List<String> getMarketEvents() {
        return new ArrayList<>(marketEvents);
    }

    /** Returns the number of queued unread alerts for the specified user. */
    public synchronized int getPendingAlertCount(String userId) {
        if (userId == null) {
            return 0;
        }
        Deque<String> queue = userAlerts.get(userId);
        return (queue == null) ? 0 : queue.size();
    }

    private void appendBounded(Deque<String> queue, String message) {
        if (queue.size() >= MAX_BUFFER_SIZE) {
            queue.pollFirst();
        }
        queue.addLast(message);
    }
}
