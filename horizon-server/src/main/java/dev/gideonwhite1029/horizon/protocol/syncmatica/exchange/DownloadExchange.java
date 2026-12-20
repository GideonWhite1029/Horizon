package dev.gideonwhite1029.horizon.protocol.syncmatica.exchange;

import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.protocol.syncmatica.*;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

public class DownloadExchange extends AbstractExchange {

    private static final int MAX_CHUNK_SIZE = 1_048_576;

    private final ServerPlacement toDownload;
    private final OutputStream outputStream;
    private final MessageDigest md5;
    private final File downloadFile;
    private long bytesSent;

    public DownloadExchange(final ServerPlacement syncmatic, final File downloadFile, final ExchangeTarget partner) throws IOException, NoSuchAlgorithmException {
        super(partner);
        this.downloadFile = downloadFile;
        toDownload = syncmatic;
        md5 = MessageDigest.getInstance("MD5");
        final OutputStream os = new FileOutputStream(downloadFile);
        outputStream = new DigestOutputStream(os, md5);
    }

    @Override
    public boolean checkPacket(final @NotNull Identifier id, final FriendlyByteBuf packetBuf) {
        if (id.equals(PacketType.SEND_LITEMATIC.identifier)
            || id.equals(PacketType.FINISHED_LITEMATIC.identifier)
            || id.equals(PacketType.CANCEL_LITEMATIC.identifier)) {
            return checkUUID(packetBuf, toDownload.getId());
        }
        return false;
    }

    @Override
    public void handle(final @NotNull Identifier id, final @NotNull FriendlyByteBuf packetBuf) {
        packetBuf.readUUID();
        if (id.equals(PacketType.SEND_LITEMATIC.identifier)) {
            final int size = packetBuf.readInt();
            if (size < 0 || size > MAX_CHUNK_SIZE || size > packetBuf.readableBytes()) {
                HorizonLogger.LOGGER.warning("Rejected invalid litematic chunk size " + size
                    + " (readable=" + packetBuf.readableBytes() + ") from " + getPartner());
                close(true);
                return;
            }
            if (bytesSent > Long.MAX_VALUE - size) {
                close(true);
                return;
            }
            bytesSent += size;
            if (SyncmaticaProtocol.isOverQuota(bytesSent)) {
                close(true);
                SyncmaticaProtocol.getCommunicationManager().sendMessage(
                    getPartner(),
                    MessageType.ERROR,
                    "syncmatica.error.cancelled_transmit_exceed_quota"
                );
                return;
            }
            try {
                packetBuf.readBytes(outputStream, size);
            } catch (final IOException | RuntimeException e) {
                HorizonLogger.LOGGER.warning("Failed to read litematic chunk from " + getPartner(), e);
                close(true);
                return;
            }
            final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            buf.writeUUID(toDownload.getId());
            getPartner().sendPacket(PacketType.RECEIVED_LITEMATIC.identifier, buf);
            return;
        }
        if (id.equals(PacketType.FINISHED_LITEMATIC.identifier)) {
            try {
                outputStream.flush();
            } catch (final IOException e) {
                HorizonLogger.LOGGER.warning("Failed to flush downloaded litematic for " + toDownload.getId(), e);
                close(false);
                return;
            }
            final UUID downloadHash = UUID.nameUUIDFromBytes(md5.digest());
            if (downloadHash.equals(toDownload.getHash())) {
                succeed();
            } else {
                close(false);
            }
            return;
        }
        if (id.equals(PacketType.CANCEL_LITEMATIC.identifier)) {
            close(false);
        }
    }

    @Override
    public void init() {
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeUUID(toDownload.getId());
        getPartner().sendPacket(PacketType.REQUEST_LITEMATIC.identifier, buf);
    }

    @Override
    protected void onClose() {
        CommunicationManager.setDownloadState(toDownload, false);
        try {
            outputStream.close();
        } catch (final IOException e) {
            HorizonLogger.LOGGER.warning("Failed to close downloaded litematic stream for " + toDownload.getId(), e);
        }
        if (!isSuccessful() && downloadFile.exists() && !downloadFile.delete()) {
            HorizonLogger.LOGGER.warning("Failed to delete incomplete litematic file " + downloadFile);
        }
    }

    @Override
    protected void sendCancelPacket() {
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeUUID(toDownload.getId());
        getPartner().sendPacket(PacketType.CANCEL_LITEMATIC.identifier, buf);
    }

    public ServerPlacement getPlacement() {
        return toDownload;
    }
}
