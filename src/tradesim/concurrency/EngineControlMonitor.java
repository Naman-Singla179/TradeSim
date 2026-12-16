package tradesim.concurrency;

public class EngineControlMonitor {
    private volatile boolean running = true;
    private volatile boolean botsPaused = false;
    private volatile boolean tickerPaused = false;

    public synchronized void awaitIfBotsPaused() throws InterruptedException {
        while (botsPaused && running) {
            wait();
        }
    }

    public synchronized void awaitIfTickerPaused() throws InterruptedException {
        while (tickerPaused && running) {
            wait();
        }
    }

    public synchronized boolean toggleBotsPaused() {
        botsPaused = !botsPaused;
        if (!botsPaused) {
            notifyAll();
        }
        return botsPaused;
    }

    public synchronized boolean toggleTickerPaused() {
        tickerPaused = !tickerPaused;
        if (!tickerPaused) {
            notifyAll();
        }
        return tickerPaused;
    }

    public synchronized void shutdown() {
        running = false;
        botsPaused = false;
        tickerPaused = false;
        notifyAll();
    }

    public boolean isRunning() { return running; }
    public boolean isBotsPaused() { return botsPaused; }
    public boolean isTickerPaused() { return tickerPaused; }
}