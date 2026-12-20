package dev.gideonwhite1029.horizon.util;

import com.google.common.collect.Queues;
import dev.gideonwhite1029.horizon.HorizonLogger;

import java.util.Queue;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;

/**
 * Single background worker executing submitted jobs in order.
 */
public class AsyncExecutor implements Runnable {

    private final Queue<Runnable> jobs = Queues.newArrayDeque();
    private final Lock mutex = new ReentrantLock();
    private final Condition cond = mutex.newCondition();
    private final Thread thread;
    private volatile boolean killswitch = false;

    public AsyncExecutor(String threadName) {
        this.thread = new Thread(this, threadName);
    }

    public void start() {
        thread.start();
    }

    public void kill() {
        mutex.lock();
        try {
            killswitch = true;
            cond.signalAll();
        } finally {
            mutex.unlock();
        }
    }

    public void submit(Runnable runnable) {
        mutex.lock();
        try {
            jobs.offer(runnable);
            cond.signalAll();
        } finally {
            mutex.unlock();
        }
    }

    @Override
    public void run() {
        while (!killswitch) {
            try {
                Runnable runnable = takeRunnable();
                if (runnable != null) {
                    runnable.run();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                HorizonLogger.LOGGER.log(Level.SEVERE, e, () -> "Failed to execute async job for thread " + thread.getName());
            }
        }
    }

    private Runnable takeRunnable() throws InterruptedException {
        mutex.lock();
        try {
            while (jobs.isEmpty() && !killswitch) {
                cond.await();
            }

            if (jobs.isEmpty()) {
                return null; // We've set killswitch
            }

            return jobs.remove();
        } finally {
            mutex.unlock();
        }
    }

}
