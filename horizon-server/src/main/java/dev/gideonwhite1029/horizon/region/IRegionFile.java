package dev.gideonwhite1029.horizon.region;

import ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO.RegionDataController.WriteData;
import ca.spottedleaf.moonrise.patches.chunk_system.storage.ChunkSystemRegionFile;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;

/**
 * Common abstraction over the supported region file storage formats.
 */
public interface IRegionFile extends ChunkSystemRegionFile, AutoCloseable {
    /**
     * Returns the path of this region file.
     */
    Path getPath();

    /**
     * Returns a stream over the serialized chunk data, or {@code null} if the chunk does not exist.
     */
    @Nullable
    DataInputStream getChunkDataInputStream(ChunkPos pos) throws IOException;

    /**
     * Returns whether the chunk exists in this region file.
     */
    boolean doesChunkExist(ChunkPos pos) throws IOException;

    /**
     * Opens a stream for writing chunk data. Closing the stream persists the chunk.
     */
    DataOutputStream getChunkDataOutputStream(ChunkPos pos) throws IOException;

    /**
     * Flushes buffered writes to durable storage.
     */
    void flush() throws IOException;

    /**
     * Removes the chunk at the given position.
     */
    void clear(ChunkPos pos) throws IOException;

    /**
     * Returns whether the chunk exists in this region file without exposing checked I/O failures.
     */
    boolean hasChunk(ChunkPos pos);

    /**
     * Closes this region file and releases its resources.
     */
    @Override
    void close() throws IOException;

    /**
     * Writes serialized chunk data at the given position.
     */
    void write(ChunkPos pos, ByteBuffer buf) throws IOException;

    /**
     * Starts an asynchronous write using Moonrise's region controller contract.
     */
    @Override
    default WriteData moonrise$startWrite(CompoundTag data, ChunkPos pos) throws IOException {
        final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        return new WriteData(data, WriteData.WriteResult.WRITE, new DataOutputStream(buffer),
            regionFile -> regionFile.write(pos, ByteBuffer.wrap(buffer.toByteArray())));
    }

    /**
     * Returns the number of header recalculation attempts expected by Moonrise.
     */
    @Override
    default int moonrise$getRecalculateCount() {
        return 0;
    }

    /**
     * Recalculates region header metadata.
     */
    @Override
    default boolean moonrise$recalculateHeader() throws IOException {
        return false;
    }

    /**
     * Recalculates the header if the expected recalculation count matches.
     */
    @Override
    default Boolean moonrise$tryRecalcHeader(int expectedRecalcCount) throws IOException {
        return expectedRecalcCount == this.moonrise$getRecalculateCount() ? this.moonrise$recalculateHeader() : null;
    }
}
