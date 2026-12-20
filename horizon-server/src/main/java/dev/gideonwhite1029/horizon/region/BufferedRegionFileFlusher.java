package dev.gideonwhite1029.horizon.region;

import com.google.common.util.concurrent.ThreadFactoryBuilder;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.objects.ObjectArraySet;
import org.apache.commons.lang3.Validate;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Periodically flushes dirty {@link BufferedRegionFile} instances on background I/O workers.
 */
public class BufferedRegionFileFlusher implements Runnable {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long SHUTDOWN_TIMEOUT_SECONDS = 60L;
    private static final long FORCED_SHUTDOWN_TIMEOUT_SECONDS = 10L;

    private final Set<BufferedRegionFile> inManagement = new ObjectArraySet<>();
    private final ScheduledFuture<?> flusherChecker;
    private final ExecutorService ioWorkerPool;
    private final long flushOfWriteTimeoutMs;

    public BufferedRegionFileFlusher(int nIoThreads, long scanInterval, long flushOfWriteTimeoutMs) {
        Validate.isTrue(nIoThreads > 0, "Number of I/O threads must > 0!");
        Validate.isTrue(scanInterval > 0, "Scan interval must > 0");
        Validate.isTrue(flushOfWriteTimeoutMs > 0, "Flush of write timeout must > 0");

        this.ioWorkerPool = Executors.newFixedThreadPool(nIoThreads, new ThreadFactoryBuilder()
            .setNameFormat("BufferedRegionFile I/O Worker %d")
            .setDaemon(true)
            .build()
        );
        this.flusherChecker = Executors.newSingleThreadScheduledExecutor(new ThreadFactoryBuilder()
                .setNameFormat("BufferedRegionFile Flusher Checker")
                .setDaemon(true)
                .build())
            .scheduleWithFixedDelay(this, scanInterval, scanInterval, TimeUnit.MILLISECONDS);
        this.flushOfWriteTimeoutMs = flushOfWriteTimeoutMs;
    }

    /**
     * Stops the periodic checker, flushes all pending files, and shuts down the I/O workers.
     */
    public void shutdown() {
        this.flusherChecker.cancel(false);

        if (!this.forceFlushAll()) {
            LOGGER.error("Some region files failed to flush during forced shutdown flush");
        }

        this.ioWorkerPool.shutdown();
        try {
            if (!this.ioWorkerPool.awaitTermination(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                this.ioWorkerPool.shutdownNow();
                if (!this.ioWorkerPool.awaitTermination(FORCED_SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    LOGGER.warn("Buffered region I/O workers did not terminate after forced shutdown");
                }
            }
        } catch (InterruptedException e) {
            this.ioWorkerPool.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Forces all managed dirty files to sync immediately.
     *
     * @return {@code true} if every sync completed successfully
     */
    public boolean forceFlushAll() {
        final BufferedRegionFile[] copied;

        synchronized (this) {
            copied = this.inManagement.toArray(new BufferedRegionFile[0]);
        }

        boolean success = true;
        final List<Future<?>> futures = new ArrayList<>();

        for (BufferedRegionFile file : copied) {
            // block until no read/write/close is in progress
            file.readLock(false);

            boolean closed;

            try {
                // check if the file is closed
                closed = file.isClosedRaw();
            } finally {
                file.releaseReadLock();
            }

            if (closed) {
                // closed already, should be removed soon
                continue;
            }

            // skip non sync-required files
            if (!file.shouldSync()) {
                continue;
            }

            try {
                futures.add(this.ioWorkerPool.submit(() -> {
                    file.syncIfNeeded();
                    return null;
                }));
            } catch (RejectedExecutionException e) {
                LOGGER.error("Failed to submit forced flush for region file", e);
                success = false;
            }
        }

        final long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(SHUTDOWN_TIMEOUT_SECONDS);
        for (Future<?> future : futures) {
            final long remainingNanos = deadlineNanos - System.nanoTime();
            if (remainingNanos <= 0L) {
                future.cancel(true);
                LOGGER.error("Timed out waiting for forced region file flush");
                success = false;
                break;
            }
            try {
                future.get(remainingNanos, TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                future.cancel(true);
                LOGGER.error("Timed out waiting for forced region file flush", e);
                success = false;
                break;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                success = false;
                break;
            } catch (ExecutionException e) {
                LOGGER.error("Failed to sync master file", e.getCause());
                success = false;
            }
        }

        return success;
    }

    @Override
    public void run() {
        final long currentNanos = System.nanoTime();
        final BufferedRegionFile[] copied;

        synchronized (this) {
            copied = this.inManagement.toArray(new BufferedRegionFile[0]);
        }

        for (BufferedRegionFile file : copied) {
            // try acquiring the read lock
            if (!file.readLock(true)) {
                // if the read lock is unacquirable, another operation is probably in progress
                continue;
            }

            boolean closed;

            try {
                // check if the file is closed
                closed = file.isClosedRaw();
            } finally {
                file.releaseReadLock();
            }

            if (closed) {
                // closed already, should be removed soon
                continue;
            }

            // skip non sync-required files
            if (!file.shouldSync()) {
                continue;
            }

            final long lastWriteNanos = file.getLastWritten();
            final long timeElapsed = (currentNanos - lastWriteNanos) / 1_000_000; // Convert to milliseconds

            // if deadline(timeout) reached
            if (timeElapsed >= this.flushOfWriteTimeoutMs) {
                // already marked to flush
                if (!file.markAsBeingSynced()) {
                    continue;
                }

                try {
                    this.ioWorkerPool.execute(() -> {
                        try {
                            file.syncIfNeeded();
                        } catch (IOException | RuntimeException e) {
                            LOGGER.error("Failed to sync master file: ", e);
                        }
                    });
                } catch (RejectedExecutionException e) {
                    file.clearBeingSynced();
                    LOGGER.warn("Rejected region file sync during shutdown", e);
                }
            }
        }
    }

    /**
     * Removes a file from management.
     */
    public void removeFile(BufferedRegionFile fileToRemove) {
        synchronized (this) {
            this.inManagement.remove(fileToRemove);
        }
    }

    /**
     * Adds a file to management.
     */
    public void addFile(BufferedRegionFile fileToAdd) {
        synchronized (this) {
            this.inManagement.add(fileToAdd);
        }
    }
}
