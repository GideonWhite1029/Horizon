package dev.gideonwhite1029.horizon.region;

import ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO;
import com.github.luben.zstd.ZstdInputStream;
import com.github.luben.zstd.ZstdOutputStream;
import com.mojang.logging.LogUtils;
import dev.gideonwhite1029.horizon.HorizonConfig;
import net.jpountz.lz4.LZ4Compressor;
import net.jpountz.lz4.LZ4Factory;
import net.jpountz.lz4.LZ4FastDecompressor;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import net.openhft.hashing.LongHashFunction;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Linear region file implementation supporting the legacy linear V1/V2 formats.
 *
 * <p>All chunk cache and file-state mutations are guarded by {@link #writeLock}; reads that may
 * lazily load bucket data also acquire {@link #writeLock} because bucket loading mutates the
 * shared cache arrays. The volatile flags and {@link #lastRegionAccessTime} provide visibility
 * for lock-free monitoring by the unload scheduler.</p>
 */
public class HorizonRegionFile implements IRegionFile {
    public static final int MAX_CHUNK_SIZE = RegionFile.MAX_CHUNK_SIZE;

    private static final long SUPERBLOCK = 0xc3ff13183cca9d9aL;
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final byte V1_VERSION = 2;
    private static final byte VERSION = 3;

    private static final int CHUNKS_PER_REGION = 1024;
    private static final int REGION_SIZE = 32;
    private static final int REGION_MASK = REGION_SIZE - 1;
    private static final int REGION_SHIFT = 5;
    private static final int EXISTENCE_BITMAP_BYTES = CHUNKS_PER_REGION / Byte.SIZE;
    private static final int BITS_PER_BYTE = Byte.SIZE;
    private static final int DEFAULT_GRID_SIZE = 8;
    private static final int DEFAULT_BUCKET_SIZE = REGION_SIZE / DEFAULT_GRID_SIZE;

    private static final Queue<Runnable> FLUSH_TASKS = new ConcurrentLinkedQueue<>();

    private static final ConcurrentMap<Path, HorizonRegionFile> REGION_INSTANCES = new ConcurrentHashMap<>();

    private static final ScheduledExecutorService GLOBAL_FLUSH_SCHEDULER =
        Executors.newSingleThreadScheduledExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "Linear-Global-Flush-Scheduler");
        thread.setPriority(Thread.NORM_PRIORITY - 3);
        thread.setDaemon(true);
        return thread;
    });

    private static final ExecutorService GLOBAL_FLUSH_POOL = HorizonConfig.linearUseVirtualThread
        ? Executors.newVirtualThreadPerTaskExecutor()
        : Executors.newScheduledThreadPool(Math.max(1, HorizonConfig.getLinearFlushThreads()), runnable -> {
            final Thread thread = new Thread(runnable, "Linear-Global-Flush-Worker");
            thread.setPriority(Thread.NORM_PRIORITY - 3);
            thread.setDaemon(true);
            return thread;
        });

    private static final ScheduledExecutorService REGION_UNLOAD_SCHEDULER =
        Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "Linear-Region-Unloader");
        t.setDaemon(true);
        return t;
    });

    static {
        final int delay = Math.max(1, HorizonConfig.linearIoFlushDelayMs);
        GLOBAL_FLUSH_SCHEDULER.scheduleAtFixedRate(() -> {
            int limit = Math.max(1, HorizonConfig.linearMaxFlushPerRun);
            Runnable task;
            while (limit-- > 0 && (task = FLUSH_TASKS.poll()) != null) {
                try {
                    GLOBAL_FLUSH_POOL.execute(task);
                } catch (RejectedExecutionException e) {
                    LOGGER.debug("Skipping region flush task during shutdown", e);
                }
            }
        }, delay, delay, TimeUnit.MILLISECONDS);

        final int checkInterval = Math.max(1, HorizonConfig.linearRegionUnloadCheckIntervalMs);
        final long idleThresholdMs = HorizonConfig.linearRegionUnloadIdleMs;
        if (idleThresholdMs > 0) {
            REGION_UNLOAD_SCHEDULER.scheduleAtFixedRate(() -> {
                final long now = System.currentTimeMillis();
                REGION_INSTANCES.values().forEach(region -> {
                    if (now - region.lastRegionAccessTime > idleThresholdMs) {
                        try {
                            GLOBAL_FLUSH_POOL.execute(region::unloadIdleBuffers);
                        } catch (RejectedExecutionException e) {
                            LOGGER.debug("Skipping idle region unload during shutdown", e);
                        }
                    }
                });
            }, checkInterval, checkInterval, TimeUnit.MILLISECONDS);
        }
    }

    private static final LZ4Compressor COMPRESSOR = LZ4Factory.fastestInstance().fastCompressor();
    private static final LZ4FastDecompressor DECOMPRESSOR = LZ4Factory.fastestInstance().fastDecompressor();

    private final Path regionFile;
    private final int compressionLevel;
    private final LinearVersion linearVersion;

    private volatile long lastRegionAccessTime = System.currentTimeMillis();
    private volatile boolean regionFileOpen = false;
    private volatile boolean closed = false;

    private byte[][] bucketBuffers;
    private final byte[][] buffer = new byte[CHUNKS_PER_REGION][];
    private final int[] bufferUncompressedSize = new int[CHUNKS_PER_REGION];
    private final long[] chunkTimestamps = new long[CHUNKS_PER_REGION];

    private int gridSize = DEFAULT_GRID_SIZE;
    private int bucketSize = DEFAULT_BUCKET_SIZE;

    private final AtomicBoolean dirty = new AtomicBoolean(false);
    private final AtomicBoolean queued = new AtomicBoolean(false);
    private final AtomicBoolean flushing = new AtomicBoolean(false);

    private final Runnable flushTask = this::tryFlush;

    private final ReadWriteLock rwLock = new ReentrantReadWriteLock();
    private final Lock writeLock = rwLock.writeLock();

    /**
     * Creates a region file handle for the given path and linear format version.
     */
    public HorizonRegionFile(Path path, LinearVersion linearVersion, int compressionLevel) {
        this.regionFile = Objects.requireNonNull(path, "path");
        this.linearVersion = Objects.requireNonNull(linearVersion, "linearVersion");
        this.compressionLevel = compressionLevel;

        HorizonRegionFile existing = REGION_INSTANCES.putIfAbsent(this.regionFile, this);
        if (existing != null && existing != this) {
            LOGGER.warn("Replacing existing region file instance for {}", this.regionFile);
            REGION_INSTANCES.put(this.regionFile, this);
        }
    }

    /**
     * Shuts down the global flush schedulers and worker pool.
     */
    public static void shutdown() {
        GLOBAL_FLUSH_SCHEDULER.shutdownNow();
        REGION_UNLOAD_SCHEDULER.shutdownNow();
        GLOBAL_FLUSH_POOL.shutdown();
        try {
            if (!GLOBAL_FLUSH_POOL.awaitTermination(30, TimeUnit.SECONDS)) {
                GLOBAL_FLUSH_POOL.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            GLOBAL_FLUSH_POOL.shutdownNow();
        }
        FLUSH_TASKS.clear();
        REGION_INSTANCES.clear();
    }

    private void touchAccessTime() {
        this.lastRegionAccessTime = System.currentTimeMillis();
    }

    private void openRegionFile() throws IOException {
        this.touchAccessTime();
        if (this.closed) {
            throw new IOException("Region file is closed: " + this.regionFile);
        }
        if (this.regionFileOpen) {
            return;
        }
        this.writeLock.lock();
        try {
            if (this.regionFileOpen) {
                return;
            }

            final File file = this.regionFile.toFile();
            if (!file.exists()) {
                this.regionFileOpen = true;
                return;
            }
            if (!file.canRead()) {
                throw new IOException("Region file is not readable: " + this.regionFile);
            }

            final byte[] fileContent = Files.readAllBytes(this.regionFile);
            final ByteBuffer buffer = ByteBuffer.wrap(fileContent);
            if (buffer.remaining() < Long.BYTES + Byte.BYTES) {
                throw new IOException("Truncated region file header: " + this.regionFile);
            }

            final long superBlock = buffer.getLong();
            if (superBlock != SUPERBLOCK) {
                LOGGER.error("Invalid superblock {} in region file {}", superBlock, this.regionFile);
                throw new IOException("Invalid superblock " + superBlock + " in region file " + this.regionFile);
            }

            final byte version = buffer.get();
            if (version == 1 || version == 2) {
                this.parseLinearV1(buffer);
            } else if (version == 3) {
                this.parseLinearV2(buffer);
            } else {
                LOGGER.error("Invalid version {} in region file {}", version, this.regionFile);
                throw new IOException("Invalid version " + version + " in region file " + this.regionFile);
            }

            this.regionFileOpen = true;
        } catch (IOException | RuntimeException e) {
            this.resetCachesAfterFailedOpen();
            if (e instanceof IOException io) {
                throw io;
            }
            throw new IOException("Failed to open region file " + this.regionFile, e);
        } finally {
            this.writeLock.unlock();
        }
    }

    private void resetCachesAfterFailedOpen() {
        Arrays.fill(this.buffer, null);
        Arrays.fill(this.bufferUncompressedSize, 0);
        Arrays.fill(this.chunkTimestamps, 0L);
        this.bucketBuffers = null;
        this.gridSize = DEFAULT_GRID_SIZE;
        this.bucketSize = DEFAULT_BUCKET_SIZE;
        this.regionFileOpen = false;
    }

    private static void requireBufferRemaining(ByteBuffer buffer, int bytes, String context) throws IOException {
        if (bytes < 0 || buffer.remaining() < bytes) {
            throw new IOException("Truncated " + context + ": need " + bytes + " bytes but only "
                + buffer.remaining() + " remain");
        }
    }

    private static void skipBuffer(ByteBuffer buffer, int bytes, String context) throws IOException {
        requireBufferRemaining(buffer, bytes, context);
        buffer.position(buffer.position() + bytes);
    }

    private static boolean isValidGridSize(int gridSize) {
        return gridSize == 1 || gridSize == 2 || gridSize == 4 || gridSize == 8
            || gridSize == 16 || gridSize == REGION_SIZE;
    }

    private static byte[] compressExact(byte[] data) {
        int maxCompressedLength = COMPRESSOR.maxCompressedLength(data.length);
        byte[] compressed = new byte[maxCompressedLength];
        int compressedLength = COMPRESSOR.compress(data, 0, data.length, compressed, 0, maxCompressedLength);
        return Arrays.copyOf(compressed, compressedLength);
    }

    private static byte[] decompressChunk(byte[] compressed, int uncompressedSize) throws IOException {
        if (uncompressedSize < 0 || uncompressedSize > MAX_CHUNK_SIZE) {
            throw new IOException("Invalid uncompressed chunk size: " + uncompressedSize);
        }
        if (compressed == null) {
            throw new IOException("Missing compressed chunk data");
        }
        try {
            byte[] content = new byte[uncompressedSize];
            DECOMPRESSOR.decompress(compressed, 0, content, 0, uncompressedSize);
            return content;
        } catch (RuntimeException e) {
            throw new IOException("Failed to decompress chunk data", e);
        }
    }

    private static void atomicReplace(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException | UnsupportedOperationException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void parseLinearV1(ByteBuffer buffer) throws IOException {
        final int HEADER_SIZE = 32;
        final int FOOTER_SIZE = 8;

        // Skip newestTimestamp (Long) + Compression level (Byte) + Chunk count (Short): Unused.
        skipBuffer(buffer, 11, "V1 region header");

        requireBufferRemaining(buffer, Integer.BYTES, "V1 data count");
        int dataCount = buffer.getInt();
        if (dataCount < 0) {
            throw new IOException("Invalid V1 data count " + dataCount + " in " + this.regionFile);
        }
        long fileLength = this.regionFile.toFile().length();
        long expectedLength = (long) HEADER_SIZE + dataCount + FOOTER_SIZE;
        if (fileLength != expectedLength) {
            LOGGER.error("Invalid file length for V1 region file {}: expected {} but was {}",
                this.regionFile, expectedLength, fileLength);
            throw new IOException("Invalid file length for V1 region file " + this.regionFile);
        }

        // Skip data hash (Long): Unused.
        skipBuffer(buffer, Long.BYTES, "V1 data hash");
        requireBufferRemaining(buffer, dataCount, "V1 compressed data");
        byte[] rawCompressed = new byte[dataCount];
        buffer.get(rawCompressed);

        final ByteBuffer decompressedBuffer;
        try (ByteArrayInputStream byteArrayInputStream = new ByteArrayInputStream(rawCompressed);
             ZstdInputStream zstdInputStream = new ZstdInputStream(byteArrayInputStream)) {
            decompressedBuffer = ByteBuffer.wrap(zstdInputStream.readAllBytes());
        }

        final int chunkTableBytes = CHUNKS_PER_REGION * (Integer.BYTES + Integer.BYTES);
        if (decompressedBuffer.remaining() < chunkTableBytes) {
            throw new IOException("Truncated V1 chunk table in " + this.regionFile);
        }

        int[] starts = new int[CHUNKS_PER_REGION];
        for (int i = 0; i < CHUNKS_PER_REGION; i++) {
            starts[i] = decompressedBuffer.getInt();
            decompressedBuffer.getInt(); // Skip timestamps (Int): Unused.
        }

        for (int i = 0; i < CHUNKS_PER_REGION; i++) {
            if (starts[i] < 0) {
                throw new IOException("Invalid V1 chunk start " + starts[i] + " in " + this.regionFile);
            }
            if (starts[i] > 0) {
                int size = starts[i];
                if (size > MAX_CHUNK_SIZE) {
                    throw new IOException("V1 chunk too large (" + size + " bytes) in " + this.regionFile);
                }
                requireBufferRemaining(decompressedBuffer, size, "V1 chunk data");
                byte[] chunkData = new byte[size];
                decompressedBuffer.get(chunkData);

                this.buffer[i] = compressExact(chunkData);
                this.bufferUncompressedSize[i] = size;
                this.chunkTimestamps[i] = getTimestamp(); // Use current timestamp as we don't have the original
            }
        }
    }

    private void parseLinearV2(ByteBuffer buffer) throws IOException {
        requireBufferRemaining(buffer, Long.BYTES, "V2 newest timestamp");
        buffer.getLong(); // Skip newestTimestamp (Long)
        requireBufferRemaining(buffer, Byte.BYTES, "V2 grid size");
        gridSize = buffer.get();
        if (!isValidGridSize(gridSize)) {
            LOGGER.warn("Invalid gridSize {} in old region file {}, using default 8", gridSize, this.regionFile);
            gridSize = DEFAULT_GRID_SIZE;
        }
        bucketSize = REGION_SIZE / gridSize;

        requireBufferRemaining(buffer, Integer.BYTES * 2, "V2 region coordinates");
        buffer.getInt(); // Skip region_x (Int)
        buffer.getInt(); // Skip region_z (Int)

        skipBuffer(buffer, EXISTENCE_BITMAP_BYTES, "V2 existence bitmap");

        while (true) {
            requireBufferRemaining(buffer, Byte.BYTES, "V2 feature name length");
            byte featureNameLength = buffer.get();
            if (featureNameLength == 0) {
                break;
            }
            if (featureNameLength < 0) {
                throw new IOException("Invalid feature name length " + featureNameLength + " in " + this.regionFile);
            }
            requireBufferRemaining(buffer, featureNameLength + Integer.BYTES, "V2 feature entry");
            byte[] featureNameBytes = new byte[featureNameLength];
            buffer.get(featureNameBytes);
            String featureName = new String(featureNameBytes, StandardCharsets.UTF_8);
            int featureValue = buffer.getInt();
            LOGGER.debug("Ignoring V2 feature {}={} in {}", featureName, featureValue, this.regionFile);
        }

        int totalBuckets = gridSize * gridSize;
        int[] bucketSizes = new int[totalBuckets];
        long[] bucketHashes = new long[totalBuckets];
        for (int i = 0; i < totalBuckets; i++) {
            requireBufferRemaining(buffer, Integer.BYTES + Byte.BYTES + Long.BYTES, "V2 bucket metadata");
            bucketSizes[i] = buffer.getInt();
            if (bucketSizes[i] < 0) {
                throw new IOException("Invalid bucket size " + bucketSizes[i] + " in " + this.regionFile);
            }
            buffer.get(); // Skip bucketCompressionLevels (unused)
            bucketHashes[i] = buffer.getLong();
        }

        bucketBuffers = new byte[totalBuckets][];
        for (int i = 0; i < totalBuckets; i++) {
            if (bucketSizes[i] > 0) {
                requireBufferRemaining(buffer, bucketSizes[i], "V2 bucket " + i + " data");
                bucketBuffers[i] = new byte[bucketSizes[i]];
                buffer.get(bucketBuffers[i]);
                long rawHash = LongHashFunction.xx().hashBytes(bucketBuffers[i]);
                if (rawHash != bucketHashes[i]) {
                    LOGGER.error("Region file hash check failed for bucket {} in {}", i, this.regionFile);
                    throw new IOException("Region file hash check failed for bucket " + i + " in " + this.regionFile);
                }
            }
        }

        requireBufferRemaining(buffer, Long.BYTES, "V2 footer superblock");
        long footerSuperBlock = buffer.getLong();
        if (footerSuperBlock != SUPERBLOCK) {
            LOGGER.error("Footer superblock invalid for {}", this.regionFile);
            throw new IOException("Footer superblock invalid for " + this.regionFile);
        }
    }

    private void markToSave() {
        if (closed) {
            return;
        }
        dirty.set(true);
        if (queued.compareAndSet(false, true)) {
            FLUSH_TASKS.offer(flushTask);
        }
    }

    private void tryFlush() {
        if (closed || !flushing.compareAndSet(false, true)) {
            queued.set(false);
            return;
        }

        queued.set(false);
        boolean shouldFlush = dirty.compareAndSet(true, false);

        if (!shouldFlush) {
            flushing.set(false);
            return;
        }
        try {
            flush();
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Region file {} flush failed", this.regionFile.toAbsolutePath(), e);
            dirty.set(true);
            if (queued.compareAndSet(false, true)) {
                FLUSH_TASKS.offer(flushTask);
            }
        } finally {
            flushing.set(false);
        }
    }

    @Override
    public boolean doesChunkExist(ChunkPos pos) {
        return hasChunk(pos);
    }

    /**
     * Checks whether a chunk is present, loading the region file on demand.
     */
    @Override
    public boolean hasChunk(ChunkPos pos) {
        this.touchAccessTime();
        if (!this.regionFileOpen) {
            try {
                this.openRegionFile();
            } catch (IOException e) {
                LOGGER.error("Failed to open region file {}", this.regionFile, e);
                return false;
            }
        }
        this.writeLock.lock();
        try {
            this.touchAccessTime();
            this.openBucket(pos.x(), pos.z());
            return this.bufferUncompressedSize[getChunkIndex(pos.x(), pos.z())] > 0;
        } catch (IOException e) {
            LOGGER.error("Failed to read chunk existence from region file {}", this.regionFile, e);
            return false;
        } finally {
            this.writeLock.unlock();
        }
    }

    /**
     * Writes the current in-memory chunk cache to the region file.
     */
    @Override
    public void flush() throws IOException {
        this.writeLock.lock();
        try {
            if (this.closed) {
                return;
            }
            this.openRegionFile();
            if (this.linearVersion == LinearVersion.V1) {
                this.flushLinearV1();
            } else if (this.linearVersion == LinearVersion.V2) {
                this.flushLinearV2();
            }
        } finally {
            this.writeLock.unlock();
        }
    }

    private void flushLinearV1() throws IOException {
        final int timestamp = getTimestamp();
        short chunkCount = 0;
        final Path tempPath = Path.of(this.regionFile.toString() + ".tmp");

        try {
            try (FileOutputStream fileStream = new FileOutputStream(tempPath.toFile());
                 ByteArrayOutputStream zstdByteArray = new ByteArrayOutputStream();
                 DataOutputStream dataStream = new DataOutputStream(fileStream)) {

                dataStream.writeLong(SUPERBLOCK);
                dataStream.writeByte(V1_VERSION);
                dataStream.writeLong(timestamp);
                dataStream.writeByte((byte) this.compressionLevel);

                byte[][] byteBuffers = new byte[CHUNKS_PER_REGION][];
                for (int i = 0; i < CHUNKS_PER_REGION; i++) {
                    if (this.bufferUncompressedSize[i] != 0) {
                        chunkCount += 1;
                        byteBuffers[i] = decompressChunk(this.buffer[i], this.bufferUncompressedSize[i]);
                    }
                }
                try (ZstdOutputStream zstdStream = new ZstdOutputStream(zstdByteArray, this.compressionLevel);
                     DataOutputStream zstdDataStream = new DataOutputStream(zstdStream)) {
                    for (int i = 0; i < CHUNKS_PER_REGION; i++) {
                        zstdDataStream.writeInt(this.bufferUncompressedSize[i]); // Write uncompressed size
                        zstdDataStream.writeInt((int) this.chunkTimestamps[i]); // Write timestamp
                    }
                    for (int i = 0; i < CHUNKS_PER_REGION; i++) {
                        byte[] content = byteBuffers[i];
                        if (content != null) {
                            zstdDataStream.write(content, 0, content.length);
                        }
                    }
                }

                dataStream.writeShort(chunkCount);

                byte[] compressed = zstdByteArray.toByteArray();

                dataStream.writeInt(compressed.length);
                dataStream.writeLong(0);

                dataStream.write(compressed, 0, compressed.length);
                dataStream.writeLong(SUPERBLOCK);

                dataStream.flush();
                fileStream.getFD().sync();
                fileStream.getChannel().force(true); // Ensure atomicity on Btrfs
            }
            atomicReplace(tempPath, this.regionFile);
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(tempPath);
            } catch (IOException deleteEx) {
                e.addSuppressed(deleteEx);
            }
            throw e instanceof IOException io ? io : new IOException("Failed to flush V1 region file!", e);
        }
    }

    private void flushLinearV2() throws IOException {
        final int timestamp = getTimestamp();
        final Path tempPath = Path.of(this.regionFile.toString() + ".tmp");

        try {
            try (FileOutputStream fileStream = new FileOutputStream(tempPath.toFile());
                 DataOutputStream dataStream = new DataOutputStream(fileStream)) {

                dataStream.writeLong(SUPERBLOCK);
                dataStream.writeByte(VERSION);
                dataStream.writeLong(timestamp);
                dataStream.writeByte((byte) this.gridSize);

                String fileName = this.regionFile.getFileName().toString();
                String[] parts = fileName.split("\\.");
                int regionX = 0;
                int regionZ = 0;
                try {
                    if (parts.length >= 4) {
                        regionX = Integer.parseInt(parts[1]);
                        regionZ = Integer.parseInt(parts[2]);
                    } else {
                        LOGGER.warn("Unexpected file name format: {}", fileName);
                    }
                } catch (NumberFormatException e) {
                    LOGGER.error("Failed to parse region coordinates from file name: {}", fileName, e);
                }

                dataStream.writeInt(regionX);
                dataStream.writeInt(regionZ);

                boolean[] chunkExistenceBitmap = new boolean[CHUNKS_PER_REGION];
                for (int i = 0; i < CHUNKS_PER_REGION; i++) {
                    chunkExistenceBitmap[i] = (this.bufferUncompressedSize[i] > 0);
                }
                writeSerializedExistenceBitmap(dataStream, chunkExistenceBitmap);

                writeNBTFeatures(dataStream);

                final int totalBuckets = this.gridSize * this.gridSize;
                final int chunksPerBucketSide = REGION_SIZE / this.gridSize;
                byte[][] buckets = new byte[totalBuckets][];
                for (int bx = 0; bx < this.gridSize; bx++) {
                    for (int bz = 0; bz < this.gridSize; bz++) {
                        int bucketIndex = bx * this.gridSize + bz;
                        if (this.bucketBuffers != null && this.bucketBuffers[bucketIndex] != null) {
                            buckets[bucketIndex] = this.bucketBuffers[bucketIndex];
                            continue;
                        }

                        final ByteArrayOutputStream bucketStream = new ByteArrayOutputStream();
                        boolean hasData = false;
                        try (ZstdOutputStream zstdStream = new ZstdOutputStream(bucketStream, this.compressionLevel);
                             DataOutputStream bucketDataStream = new DataOutputStream(zstdStream)) {
                            for (int cx = 0; cx < chunksPerBucketSide; cx++) {
                                for (int cz = 0; cz < chunksPerBucketSide; cz++) {
                                    int chunkIndex = (bx * chunksPerBucketSide + cx)
                                        + (bz * chunksPerBucketSide + cz) * REGION_SIZE;
                                    if (this.bufferUncompressedSize[chunkIndex] > 0) {
                                        hasData = true;
                                        byte[] chunkData = decompressChunk(
                                            this.buffer[chunkIndex], this.bufferUncompressedSize[chunkIndex]
                                        );
                                        bucketDataStream.writeInt(chunkData.length + Long.BYTES);
                                        bucketDataStream.writeLong(this.chunkTimestamps[chunkIndex]);
                                        bucketDataStream.write(chunkData);
                                    } else {
                                        bucketDataStream.writeInt(0);
                                        bucketDataStream.writeLong(this.chunkTimestamps[chunkIndex]);
                                    }
                                }
                            }
                        }

                        if (hasData) {
                            buckets[bucketIndex] = bucketStream.toByteArray();
                        }
                    }
                }

                for (int i = 0; i < totalBuckets; i++) {
                    dataStream.writeInt(buckets[i] != null ? buckets[i].length : 0);
                    dataStream.writeByte((byte) this.compressionLevel);
                    long rawHash = 0;
                    if (buckets[i] != null) {
                        rawHash = LongHashFunction.xx().hashBytes(buckets[i]);
                    }
                    dataStream.writeLong(rawHash);
                }

                for (int i = 0; i < totalBuckets; i++) {
                    if (buckets[i] != null) {
                        dataStream.write(buckets[i]);
                    }
                }

                dataStream.writeLong(SUPERBLOCK);

                dataStream.flush();
                fileStream.getFD().sync();
                fileStream.getChannel().force(true); // Ensure atomicity on Btrfs
            }
            atomicReplace(tempPath, this.regionFile);
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(tempPath);
            } catch (IOException deleteEx) {
                e.addSuppressed(deleteEx);
            }
            throw e instanceof IOException io ? io : new IOException("Failed to flush V2 region file!", e);
        }
    }

    private void writeNBTFeatures(DataOutputStream dataStream) throws IOException {
        dataStream.writeByte(0); // End of NBT features
    }

    private int chunkToBucketIdx(int chunkX, int chunkZ) {
        int bx = chunkX / bucketSize, bz = chunkZ / bucketSize;
        return bx * gridSize + bz;
    }

    /**
     * Lazily loads one bucket into the shared chunk cache.
     *
     * <p>Caller must hold {@link #writeLock}.</p>
     */
    private void openBucket(int chunkX, int chunkZ) throws IOException {
        this.touchAccessTime();
        final int normalizedX = Math.floorMod(chunkX, REGION_SIZE);
        final int normalizedZ = Math.floorMod(chunkZ, REGION_SIZE);
        final int idx = chunkToBucketIdx(normalizedX, normalizedZ);

        if (this.bucketBuffers == null) {
            return;
        }
        byte[] bucketData = this.bucketBuffers[idx];
        if (bucketData == null) {
            return;
        }

        try {
            final ByteBuffer bucketBuffer;
            try (ByteArrayInputStream bucketByteStream = new ByteArrayInputStream(bucketData);
                 ZstdInputStream zstdStream = new ZstdInputStream(bucketByteStream)) {
                bucketBuffer = ByteBuffer.wrap(zstdStream.readAllBytes());
            }

            int bx = normalizedX / bucketSize;
            int bz = normalizedZ / bucketSize;
            int chunksPerBucketSide = REGION_SIZE / gridSize;

            for (int cx = 0; cx < chunksPerBucketSide; cx++) {
                for (int cz = 0; cz < chunksPerBucketSide; cz++) {
                    int chunkIndex = (bx * chunksPerBucketSide + cx)
                        + (bz * chunksPerBucketSide + cz) * REGION_SIZE;

                    if (bucketBuffer.remaining() < Integer.BYTES + Long.BYTES) {
                        throw new IOException("Truncated bucket " + idx + " in " + this.regionFile);
                    }
                    int chunkSize = bucketBuffer.getInt();
                    long timestamp = bucketBuffer.getLong();
                    this.chunkTimestamps[chunkIndex] = timestamp;

                    if (chunkSize < 0) {
                        throw new IOException("Invalid chunk size " + chunkSize + " in bucket " + idx
                            + " in " + this.regionFile);
                    }

                    if (chunkSize > 0) {
                        if (chunkSize < Long.BYTES) {
                            throw new IOException("Invalid chunk size " + chunkSize + " in bucket " + idx
                                + " in " + this.regionFile);
                        }
                        int dataLen = chunkSize - Long.BYTES;
                        if (dataLen > MAX_CHUNK_SIZE) {
                            throw new IOException("Chunk too large (" + dataLen + " bytes) in bucket " + idx
                                + " in " + this.regionFile);
                        }
                        if (bucketBuffer.remaining() < dataLen) {
                            throw new IOException("Truncated chunk data in bucket " + idx
                                + " in " + this.regionFile);
                        }
                        byte[] chunkData = new byte[dataLen];
                        bucketBuffer.get(chunkData);

                        this.buffer[chunkIndex] = compressExact(chunkData);
                        this.bufferUncompressedSize[chunkIndex] = chunkData.length;
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Failed to load bucket {} in region file {}", idx, this.regionFile, e);
            throw e instanceof IOException io ? io : new IOException("Failed to load bucket " + idx + " in "
                + this.regionFile, e);
        }

        this.bucketBuffers[idx] = null;
    }

    /**
     * Writes serialized chunk data into the cache and schedules an asynchronous flush.
     */
    @Override
    public void write(ChunkPos pos, ByteBuffer buffer) throws IOException {
        this.writeLock.lock();
        try {
            this.touchAccessTime();
            this.openRegionFile();
            this.openBucket(pos.x(), pos.z());
            byte[] b = byteBufferToArray(buffer);
            int uncompressedSize = b.length;

            if (uncompressedSize > MAX_CHUNK_SIZE) {
                LOGGER.error("Chunk too large ({} bytes) for region file {}", uncompressedSize, this.regionFile);
                throw new RegionFileStorage.RegionFileSizeException(
                    "Chunk too large: " + uncompressedSize + " bytes (limit " + MAX_CHUNK_SIZE + ")"
                );
            }

            int index = getChunkIndex(pos.x(), pos.z());
            this.buffer[index] = compressExact(b);
            this.chunkTimestamps[index] = getTimestamp();
            this.bufferUncompressedSize[index] = uncompressedSize;
            markToSave();
        } finally {
            this.writeLock.unlock();
        }
    }

    /**
     * Opens a buffered stream that writes the chunk when closed.
     */
    @Override
    public DataOutputStream getChunkDataOutputStream(ChunkPos pos) throws IOException {
        this.writeLock.lock();
        try {
            this.touchAccessTime();
            this.openRegionFile();
            this.openBucket(pos.x(), pos.z());
            return new DataOutputStream(new BufferedOutputStream(new HorizonRegionFile.ChunkBuffer(pos)));
        } finally {
            this.writeLock.unlock();
        }
    }

    private class ChunkBuffer extends ByteArrayOutputStream {

        private final ChunkPos pos;

        public ChunkBuffer(ChunkPos chunkcoordintpair) {
            super();
            this.pos = chunkcoordintpair;
        }

        @Override
        public void write(int value) {
            if (this.count >= MAX_CHUNK_SIZE) {
                throw new RegionFileStorage.RegionFileSizeException("Region file too large: "
                    + ((long) this.count + 1));
            }
            super.write(value);
        }

        @Override
        public void write(byte[] data, int offset, int length) {
            if (length > MAX_CHUNK_SIZE - this.count) {
                throw new RegionFileStorage.RegionFileSizeException("Region file too large: "
                    + ((long) this.count + length));
            }
            super.write(data, offset, length);
        }

        @Override
        public void close() throws IOException {
            ByteBuffer bytebuffer = ByteBuffer.wrap(this.buf, 0, this.count);
            HorizonRegionFile.this.write(this.pos, bytebuffer);
        }
    }

    private static byte[] byteBufferToArray(ByteBuffer buf) {
        ByteBuffer slice = buf.slice();
        byte[] result = new byte[slice.remaining()];
        slice.get(result);
        return result;
    }

    /**
     * Returns serialized chunk data, or {@code null} if the chunk is not present.
     */
    @Override
    @Nullable
    public DataInputStream getChunkDataInputStream(ChunkPos pos) throws IOException {
        this.touchAccessTime();
        if (!this.regionFileOpen) {
            this.openRegionFile();
        }
        this.writeLock.lock();
        try {
            this.touchAccessTime();
            this.openBucket(pos.x(), pos.z());

            int index = getChunkIndex(pos.x(), pos.z());
            if (this.bufferUncompressedSize[index] != 0) {
                byte[] content = decompressChunk(this.buffer[index], this.bufferUncompressedSize[index]);
                return new DataInputStream(new ByteArrayInputStream(content));
            }
            return null;
        } finally {
            this.writeLock.unlock();
        }
    }

    /**
     * Clears the chunk at the given position.
     */
    @Override
    public void clear(ChunkPos pos) throws IOException {
        this.writeLock.lock();
        try {
            this.touchAccessTime();
            this.openRegionFile();
            this.openBucket(pos.x(), pos.z());
            int i = getChunkIndex(pos.x(), pos.z());
            this.buffer[i] = null;
            this.bufferUncompressedSize[i] = 0;
            this.chunkTimestamps[i] = 0;
            markToSave();
        } finally {
            this.writeLock.unlock();
        }
    }

    /**
     * Flushes pending changes, clears caches, and unregisters this region file.
     */
    @Override
    public void close() throws IOException {
        this.writeLock.lock();
        try {
            if (closed) {
                return;
            }
            // Flush to disk before closing
            flush();
            closed = true;
            // Clear cache
            Arrays.fill(buffer, null);
            Arrays.fill(bufferUncompressedSize, 0);
            Arrays.fill(chunkTimestamps, 0);
            this.bucketBuffers = null;
            this.regionFileOpen = false;
            // Remove instance
            REGION_INSTANCES.remove(this.regionFile, this);
        } finally {
            this.writeLock.unlock();
        }
    }

    /**
     * Flushes dirty data and drops cached buffers when the region has been idle.
     */
    public void unloadIdleBuffers() {
        this.writeLock.lock();
        try {
            if (closed || !regionFileOpen) {
                return;
            }
            if (dirty.get()) {
                flush();
                dirty.set(false);
            }

            Arrays.fill(buffer, null);
            Arrays.fill(bufferUncompressedSize, 0);
            Arrays.fill(chunkTimestamps, 0);
            this.bucketBuffers = null;

            this.regionFileOpen = false;

            this.touchAccessTime();
        } catch (IOException e) {
            LOGGER.error("Failed to unload idle region cache: {}", this.regionFile, e);
        } finally {
            this.writeLock.unlock();
        }
    }

    private static int getChunkIndex(int x, int z) {
        return (x & REGION_MASK) + ((z & REGION_MASK) << REGION_SHIFT);
    }

    private static int getTimestamp() {
        return (int) (System.currentTimeMillis() / 1000L);
    }

    /**
     * Returns the path of this region file.
     */
    @Override
    public Path getPath() {
        return this.regionFile;
    }

    private void writeSerializedExistenceBitmap(DataOutputStream out, boolean[] bitmap) throws IOException {
        for (int i = 0; i < EXISTENCE_BITMAP_BYTES; i++) {
            byte b = 0;
            for (int j = 0; j < BITS_PER_BYTE; j++) {
                if (bitmap[i * BITS_PER_BYTE + j]) {
                    b |= (1 << (BITS_PER_BYTE - 1 - j));
                }
            }
            out.writeByte(b);
        }
    }
}
