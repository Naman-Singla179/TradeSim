package tradesim.concurrency;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

public class NotificationHub {
    private static final int MAX_MARKET_FEED_EVENTS = 40;

    private final Map<String, LinkedList<String>> userQueues = new HashMap<String, LinkedList<String>>();
    private final LinkedList<String> marketFeed = new LinkedList<String>();

    public synchronized void pushUserAlert(String userId, String message) {
        if (userId == null || message == null || userId.startsWith("USR-BOT") || userId.equals("USR-MARKET")) {
            return;
        }
        LinkedList<String> queue = userQueues.get(userId);
        if (queue == null) {
            queue = new LinkedList<String>();
            userQueues.put(userId, queue);
        }
        queue.offer("[" + formatTimeNow() + "] " + message);
    }

    public synchronized List<String> drainUserAlerts(String userId) {
        List<String> alerts = new ArrayList<String>();
        if (userId == null) return alerts;
        LinkedList<String> queue = userQueues.get(userId);
        if (queue != null) {
            while (!queue.isEmpty()) {
                alerts.add(queue.poll());
            }
        }
        return alerts;
    }

    public synchronized void pushMarketEvent(String event) {
        if (event == null) return;
        marketFeed.addLast("[" + formatTimeNow() + "] " + event);
        while (marketFeed.size() > MAX_MARKET_FEED_EVENTS) {
            marketFeed.pollFirst();
        }
    }

    public synchronized List<String> getRecentMarketEvents(int limit) {
        int size = marketFeed.size();
        int from = Math.max(0, size - limit);
        return new ArrayList<String>(marketFeed.subList(from, size));
    }

    private String formatTimeNow() {
        return new SimpleDateFormat("HH:mm:ss").format(new Date());
    }
}
