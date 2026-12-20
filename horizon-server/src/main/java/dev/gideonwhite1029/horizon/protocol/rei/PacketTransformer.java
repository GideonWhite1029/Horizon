package dev.gideonwhite1029.horizon.protocol.rei;

import dev.gideonwhite1029.horizon.HorizonLogger;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * Splits oversized REI payloads into bounded parts and reassembles inbound parts per player.
 * Buffers retained while reassembling are tracked per player and cleaned up on logout or timeout.
 */
public class PacketTransformer {

    private static final byte START = 0x0;
    private static final byte PART = 0x1;
    private static final byte END = 0x2;
    private static final byte ONLY = 0x3;
    private static final int MAX_PARTS = 256;
    private static final int MAX_PACKET_SIZE = 1_048_576;
    private static final int PACKET_OVERHEAD = 1 + 20;
    private static final int PART_HEADER_SIZE = 4;
    private static final long PART_DATA_TIMEOUT_MS = 30_000L;

    private final Map<UUID, PartData> cache = new ConcurrentHashMap<>();

    public static DiscardedPayload wrapRei(final Identifier location, final FriendlyByteBuf buf) {
        final FriendlyByteBuf newBuf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            newBuf.writeByteArray(ByteBufUtil.getBytes(buf));
            return new DiscardedPayload(location, ByteBufUtil.getBytes(newBuf));
        } finally {
            newBuf.release();
        }
    }

    public void inbound(final Identifier id, final RegistryFriendlyByteBuf buf, final ServerPlayer player, final BiConsumer<Identifier, RegistryFriendlyByteBuf> consumer) {
        cleanupExpired();
        final UUID key = player.getUUID();
        buf.readVarInt();
        final byte header = buf.readByte();
        switch (header) {
            case START -> {
                final int partsNum = buf.readInt();
                if (partsNum < 1 || partsNum > MAX_PARTS) {
                    HorizonLogger.LOGGER.warning("Received START packet with invalid partsNum=" + partsNum + " for " + id + ", ignoring");
                    buf.release();
                    return;
                }
                final PartData data = new PartData(id, partsNum);
                final PartData old = cache.put(key, data);
                if (old != null) {
                    HorizonLogger.LOGGER.warning("Received duplicate START packet for SplitPacketTransformer with packet id " + id + ", releasing old buffers");
                    releaseParts(old);
                }
                synchronized (data) {
                    if (cache.get(key) != data) {
                        buf.release();
                        return;
                    }
                    data.parts.add(buf);
                    data.touch();
                }
            }
            case PART -> {
                final PartData data = cache.get(key);
                if (data == null) {
                    HorizonLogger.LOGGER.warning("Received invalid PART packet for SplitPacketTransformer with packet id " + id);
                    buf.release();
                } else if (!data.id.equals(id)) {
                    HorizonLogger.LOGGER.warning("Received invalid PART packet for SplitPacketTransformer with packet id " + id + ", id in cache is " + data.id);
                    cache.remove(key, data);
                    releaseParts(data);
                    buf.release();
                } else {
                    synchronized (data) {
                        if (cache.get(key) != data) {
                            buf.release();
                            return;
                        }
                        if (data.parts.size() >= data.partsNum) {
                            HorizonLogger.LOGGER.warning("Received excess PART packet for SplitPacketTransformer with packet id " + id + " (already have " + data.parts.size() + "/" + data.partsNum + ")");
                            buf.release();
                        } else {
                            data.parts.add(buf);
                            data.touch();
                        }
                    }
                }
            }
            case END -> {
                final PartData data = cache.get(key);
                if (data == null) {
                    HorizonLogger.LOGGER.warning("Received invalid END packet for SplitPacketTransformer with packet id " + id);
                    buf.release();
                    return;
                }
                if (!data.id.equals(id)) {
                    HorizonLogger.LOGGER.warning("Received invalid END packet for SplitPacketTransformer with packet id " + id + ", id in cache is " + data.id);
                    cache.remove(key, data);
                    releaseParts(data);
                    buf.release();
                    return;
                }
                List<RegistryFriendlyByteBuf> completedParts = null;
                synchronized (data) {
                    if (cache.get(key) != data) {
                        buf.release();
                        return;
                    }
                    data.parts.add(buf);
                    data.touch();
                    if (data.parts.size() == data.partsNum) {
                        completedParts = new ArrayList<>(data.parts);
                        data.parts.clear();
                    }
                }
                cache.remove(key, data);
                if (completedParts == null) {
                    HorizonLogger.LOGGER.warning("Received invalid END packet for SplitPacketTransformer with packet id " + id
                        + " with size " + data.parts.size() + ", parts expected is " + data.partsNum);
                    releaseParts(data);
                    return;
                }
                final RegistryFriendlyByteBuf wholeBuf = new RegistryFriendlyByteBuf(
                    Unpooled.wrappedBuffer(completedParts.toArray(new ByteBuf[0])),
                    buf
                );
                try {
                    consumer.accept(data.id, wholeBuf);
                } finally {
                    wholeBuf.release();
                }
            }
            case ONLY -> {
                try {
                    consumer.accept(id, buf);
                } finally {
                    buf.release();
                }
            }
            default -> {
                buf.release();
                throw new IllegalStateException("Illegal split packet header: " + header);
            }
        }
    }

    public void outbound(final Identifier id, final RegistryFriendlyByteBuf buf, final BiConsumer<Identifier, RegistryFriendlyByteBuf> consumer) {
        final int maxSize = MAX_PACKET_SIZE - PACKET_OVERHEAD - id.toString().getBytes(StandardCharsets.UTF_8).length;
        if (maxSize <= PART_HEADER_SIZE) {
            buf.release();
            throw new IllegalArgumentException("Packet id is too long to split: " + id);
        }
        if (buf.readableBytes() <= maxSize) {
            final ByteBuf stateBuf = Unpooled.buffer(1);
            stateBuf.writeByte(ONLY);
            final RegistryFriendlyByteBuf packetBuffer = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(stateBuf, buf), buf);
            try {
                consumer.accept(id, packetBuffer);
            } finally {
                packetBuffer.release();
            }
        } else {
            final int partSize = maxSize - PART_HEADER_SIZE;
            final int parts = (int) Math.ceil(buf.readableBytes() / (double) partSize);
            try {
                for (int i = 0; i < parts; i++) {
                    final RegistryFriendlyByteBuf packetBuffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), buf);
                    try {
                        if (i == 0) {
                            packetBuffer.writeByte(START);
                            packetBuffer.writeInt(parts);
                        } else if (i == parts - 1) {
                            packetBuffer.writeByte(END);
                        } else {
                            packetBuffer.writeByte(PART);
                        }
                        final int next = Math.min(buf.readableBytes(), partSize);
                        final ByteBuf slice = buf.readSlice(next);
                        packetBuffer.writeBytes(slice);
                        consumer.accept(id, packetBuffer);
                    } finally {
                        packetBuffer.release();
                    }
                }
            } finally {
                buf.release();
            }
        }
    }

    public void cleanup(final UUID playerId) {
        final PartData data = cache.remove(playerId);
        if (data != null) {
            releaseParts(data);
        }
    }

    public void clear() {
        for (final UUID key : new ArrayList<>(cache.keySet())) {
            cleanup(key);
        }
    }

    private void cleanupExpired() {
        final long now = System.currentTimeMillis();
        for (final Map.Entry<UUID, PartData> entry : cache.entrySet()) {
            final PartData data = entry.getValue();
            if (now - data.lastActivity > PART_DATA_TIMEOUT_MS) {
                if (cache.remove(entry.getKey(), data)) {
                    HorizonLogger.LOGGER.warning("Discarding timed out split packet buffers for " + entry.getKey());
                    releaseParts(data);
                }
            }
        }
    }

    private static void releaseParts(final PartData data) {
        synchronized (data) {
            for (final RegistryFriendlyByteBuf part : data.parts) {
                part.release();
            }
            data.parts.clear();
        }
    }

    private static class PartData {
        private final Identifier id;
        private final int partsNum;
        private final List<RegistryFriendlyByteBuf> parts;
        private volatile long lastActivity = System.currentTimeMillis();

        private PartData(final Identifier id, final int partsNum) {
            this.id = id;
            this.partsNum = partsNum;
            this.parts = new ArrayList<>();
        }

        private void touch() {
            lastActivity = System.currentTimeMillis();
        }
    }
}
