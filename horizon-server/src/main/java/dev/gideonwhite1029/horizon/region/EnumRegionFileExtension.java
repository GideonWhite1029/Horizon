package dev.gideonwhite1029.horizon.region;

import dev.gideonwhite1029.horizon.HorizonConfig;
import net.minecraft.world.level.chunk.storage.RegionFile;
import org.jetbrains.annotations.Nullable;

/**
 * Supported region file formats and their creation functions.
 */
public enum EnumRegionFileExtension {
    MCA("mca", "mca", (info) -> new RegionFile(info.info(), info.filePath(), info.folder(), info.sync())),
    LINEAR(
        "linear_v2",
        "linear",
        (info) -> new HorizonRegionFile(info.filePath(), LinearVersion.V2, HorizonConfig.linearCompressionLevel)
    ),
    BUFFERED(
        "buffered_v3",
        "b_linear",
        (info) -> new BufferedRegionFile(
            info.filePath(), HorizonConfig.linearCompressionLevel, getBufferedFlusher()
        )
    );

    private static final long FLUSHER_SCAN_INTERVAL_MS = 20L;

    private static BufferedRegionFileFlusher bufferedFlusher;
    private static boolean flushersShutdown = false;

    private final String name;
    private final String argument;
    private final IRegionCreateFunction creator;

    EnumRegionFileExtension(String name, String argument, IRegionCreateFunction creator) {
        this.name = name;
        this.argument = argument;
        this.creator = creator;
    }

    /**
     * Resolves a format by its internal name, ignoring case.
     *
     * @param string the name to resolve
     * @return the matching format, or {@code null} if unknown
     */
    @Nullable
    public static EnumRegionFileExtension fromString(String string) {
        for (EnumRegionFileExtension format : values()) {
            if (format.name.equalsIgnoreCase(string)) {
                return format;
            }
        }

        return null;
    }

    /**
     * Returns the factory that creates region files of this format.
     */
    public IRegionCreateFunction getCreator() {
        return this.creator;
    }

    /**
     * Returns the file extension argument associated with this format.
     */
    public String getArgument() {
        return this.argument;
    }

    private static synchronized BufferedRegionFileFlusher getBufferedFlusher() {
        if (flushersShutdown) {
            throw new IllegalStateException("Region file flushers have already been shut down");
        }
        if (bufferedFlusher == null) {
            bufferedFlusher = new BufferedRegionFileFlusher(
                Math.max(1, HorizonConfig.linearIoThreadCount),
                FLUSHER_SCAN_INTERVAL_MS,
                Math.max(1, HorizonConfig.bufferedFlushDelayMs)
            );
        }
        return bufferedFlusher;
    }

    /**
     * Shuts down all global region file flushers.
     */
    public static void shutdownFlushers() {
        final BufferedRegionFileFlusher flusher;
        synchronized (EnumRegionFileExtension.class) {
            flushersShutdown = true;
            flusher = bufferedFlusher;
            bufferedFlusher = null;
        }
        HorizonRegionFile.shutdown();
        if (flusher != null) {
            flusher.shutdown();
        }
    }
}
