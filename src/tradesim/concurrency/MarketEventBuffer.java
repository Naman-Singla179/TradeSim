package tradesim.concurrency;

import java.util.LinkedList;
import java.util.Queue;

public class MarketEventBuffer {
    private final Queue<String> queue = new LinkedList<>();
    private final int capacity;
    private volatile boolean running = true;

    public MarketEventBuffer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Buffer capacity must be positive.");
        }
        this.capacity = capacity;
    }

    public synchronized void produce(String event) throws InterruptedException {
        if (event == null) return;
        while (queue.size() >= capacity && running) {
            wait();
        }
        if (!running) return;
        queue.offer(event);
        notifyAll();
    }

    public synchronized String consume() throws InterruptedException {
        while (queue.isEmpty() && running) {
            wait();
        }
        if (queue.isEmpty() && !running) {
            return null;
        }
        String event = queue.poll();
        notifyAll();
        return event;
    }

    public synchronized void shutdown() {
        running = false;
        notifyAll();
    }
}