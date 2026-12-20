package dev.gideonwhite1029.horizon.util;

import dev.gideonwhite1029.horizon.HorizonConfig;
import dev.gideonwhite1029.horizon.HorizonLogger;
import net.minecraft.util.Util;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/**
 * Serializes player data saves, optionally on the IO pool, while preserving call order.
 */
public final class AsyncPlayerDataSaving {

    private static final Object LOCK = new Object();
    private static CompletableFuture<Void> pendingSaves = CompletableFuture.completedFuture(null);

    private AsyncPlayerDataSaving() {
    }

    public static void saveAsync(Runnable runnable) {
        Objects.requireNonNull(runnable, "runnable");
        if (!HorizonConfig.asyncPlayerDataSaving) {
            awaitPendingSaves();
            runnable.run();
            return;
        }

        synchronized (LOCK) {
            pendingSaves = pendingSaves
                    .handle((ignored, error) -> null)
                    .thenRunAsync(() -> runSafely(runnable), Util.ioPool().service());
        }
    }

    public static void awaitPendingSaves() {
        final CompletableFuture<Void> current;
        synchronized (LOCK) {
            current = pendingSaves;
        }
        current.handle((ignored, error) -> {
            if (error != null) {
                HorizonLogger.LOGGER.log(Level.SEVERE, "Failed to complete async player data save", error);
            }
            return null;
        }).join();
    }

    private static void runSafely(Runnable runnable) {
        try {
            runnable.run();
        } catch (RuntimeException e) {
            HorizonLogger.LOGGER.log(Level.SEVERE, "Failed to run async player data save", e);
        }
    }
}
