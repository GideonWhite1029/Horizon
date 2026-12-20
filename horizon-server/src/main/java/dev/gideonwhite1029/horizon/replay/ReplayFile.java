package dev.gideonwhite1029.horizon.replay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.protocol.core.ProtocolUtils;
import dev.gideonwhite1029.horizon.util.UUIDSerializer;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.login.LoginProtocols;
import net.minecraft.network.protocol.status.StatusProtocols;
import net.minecraft.server.MinecraftServer;
import org.jetbrains.annotations.NotNull;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes replay packet data, metadata and markers into a temporary directory and packages them into an MCPR file.
 */
public class ReplayFile {

    private static final String RECORDING_FILE = "recording.tmcpr";
    private static final String RECORDING_FILE_CRC32 = "recording.tmcpr.crc32";
    private static final String MARKER_FILE = "markers.json";
    private static final String META_FILE = "metaData.json";
    private static final int COPY_BUFFER_SIZE = 8192;

    private static final Gson MARKER_GSON = new GsonBuilder().registerTypeAdapter(ReplayMarker.class, new ReplayMarker.Serializer()).create();
    private static final Gson META_GSON = new GsonBuilder().registerTypeAdapter(UUID.class, new UUIDSerializer()).create();

    private final File tmpDir;
    private final DataOutputStream packetStream;
    private final CRC32 crc32 = new CRC32();

    private final File markerFile;
    private final File metaFile;

    private final Map<ConnectionProtocol, ProtocolInfo<?>> protocols;
    private final ExecutorService saveService;

    private volatile Throwable writeFailure;
    private volatile boolean closed;

    public ReplayFile(@NotNull File name, ExecutorService saveService) throws IOException {
        Objects.requireNonNull(name, "name");
        this.saveService = Objects.requireNonNull(saveService, "saveService");
        final File absoluteName = name.getAbsoluteFile();
        this.tmpDir = new File(absoluteName.getParentFile(), absoluteName.getName() + ".tmp");
        if (tmpDir.exists()) {
            if (!ReplayFile.deleteDir(tmpDir)) {
                throw new IOException("Failed to delete existing temporary recording directory " + tmpDir);
            }
        }

        if (!tmpDir.mkdirs()) {
            throw new IOException("Failed to create temp directory for recording " + tmpDir);
        }

        File packetFile = new File(tmpDir, RECORDING_FILE);
        this.metaFile = new File(tmpDir, META_FILE);
        this.markerFile = new File(tmpDir, MARKER_FILE);

        this.packetStream = new DataOutputStream(new DigestOutputStream(new BufferedOutputStream(new FileOutputStream(packetFile)), crc32));

        this.protocols = Map.of(
                ConnectionProtocol.STATUS, StatusProtocols.CLIENTBOUND,
                ConnectionProtocol.LOGIN, LoginProtocols.CLIENTBOUND,
                ConnectionProtocol.CONFIGURATION, ConfigurationProtocols.CLIENTBOUND,
                ConnectionProtocol.PLAY, GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(MinecraftServer.getServer().registryAccess()))
        );
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private byte @NotNull [] getPacketBytes(Packet<?> packet, ConnectionProtocol state) {
        ProtocolInfo<?> protocol = this.protocols.get(state);
        if (protocol == null) {
            throw new IllegalArgumentException("Unknown protocol state " + state);
        }

        ByteBuf buf = Unpooled.buffer();
        try {
            ((ProtocolInfo) protocol).codec().encode(buf, packet);
            buf.readerIndex(0);
            return ByteBufUtil.getBytes(buf);
        } finally {
            buf.release();
        }
    }

    public void saveMarkers(List<ReplayMarker> markers) throws IOException {
        try (Writer writer = new OutputStreamWriter(new FileOutputStream(markerFile), StandardCharsets.UTF_8)) {
            writer.write(MARKER_GSON.toJson(markers));
        }
    }

    public void saveMetaData(@NotNull RecordMetaData data) throws IOException {
        data.fileFormat = "MCPR";
        data.fileFormatVersion = RecordMetaData.CURRENT_FILE_FORMAT_VERSION;
        data.protocol = SharedConstants.getCurrentVersion().protocolVersion();
        data.generator = ProtocolUtils.buildProtocolVersion("replay");

        try (Writer writer = new OutputStreamWriter(new FileOutputStream(metaFile), StandardCharsets.UTF_8)) {
            writer.write(META_GSON.toJson(data));
        }
    }

    public void savePacket(long timestamp, Packet<?> packet, ConnectionProtocol protocol) throws Exception {
        if (closed) {
            throw new IOException("Recording is already closed");
        }
        byte[] data = getPacketBytes(packet, protocol);
        try {
            saveService.execute(() -> writePacket(timestamp, data));
        } catch (RejectedExecutionException e) {
            throw new IOException("Replay save executor is shut down", e);
        }
    }

    private void writePacket(long timestamp, byte[] data) {
        if (closed) {
            recordWriteFailure(new IOException("Recording was closed before a queued packet could be written"));
            return;
        }
        try {
            packetStream.writeInt((int) Math.min(timestamp, Integer.MAX_VALUE));
            packetStream.writeInt(data.length);
            packetStream.write(data);
        } catch (IOException e) {
            recordWriteFailure(e);
            HorizonLogger.LOGGER.severe("Error saving packet to recording " + tmpDir, e);
        }
    }

    private void recordWriteFailure(IOException failure) {
        if (this.writeFailure == null) {
            this.writeFailure = failure;
        }
    }

    public synchronized void closeAndSave(File file) throws IOException {
        closed = true;
        packetStream.close();

        if (writeFailure != null) {
            deleteTemporaryDirectoryQuietly();
            throw new IOException("Failed to write recording packets to " + tmpDir, writeFailure);
        }

        String[] files = tmpDir.list();
        if (files == null) {
            throw new IOException("Failed to list temporary recording directory " + tmpDir);
        }

        try (ZipOutputStream os = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
            for (String fileName : files) {
                os.putNextEntry(new ZipEntry(fileName));
                File f = new File(tmpDir, fileName);
                try (FileInputStream fis = new FileInputStream(f)) {
                    copy(fis, os);
                }
            }

            os.putNextEntry(new ZipEntry(RECORDING_FILE_CRC32));
            os.write(Long.toString(crc32.getValue()).getBytes(StandardCharsets.UTF_8));
        }

        deleteTemporaryContents(files);
    }

    public synchronized void closeNotSave() throws IOException {
        closed = true;
        packetStream.close();

        String[] files = tmpDir.list();
        if (files == null) {
            return;
        }
        deleteTemporaryContents(files);
    }

    private void deleteTemporaryContents(String[] files) throws IOException {
        for (String fileName : files) {
            File f = new File(tmpDir, fileName);
            Files.deleteIfExists(f.toPath());
        }
        Files.deleteIfExists(tmpDir.toPath());
    }

    private void deleteTemporaryDirectoryQuietly() {
        try {
            String[] files = tmpDir.list();
            if (files != null) {
                deleteTemporaryContents(files);
            } else {
                Files.deleteIfExists(tmpDir.toPath());
            }
        } catch (IOException e) {
            HorizonLogger.LOGGER.warning("Failed to clean up temporary recording directory " + tmpDir, e);
        }
    }

    private void copy(@NotNull InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        int len;
        while ((len = in.read(buffer)) > -1) {
            out.write(buffer, 0, len);
        }
    }

    private static boolean deleteDir(File dir) {
        if (dir == null || !dir.exists()) {
            return false;
        }

        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory() && !Files.isSymbolicLink(file.toPath())) {
                    if (!deleteDir(file)) {
                        return false;
                    }
                } else if (!file.delete()) {
                    return false;
                }
            }
        }

        return dir.delete();
    }
}
