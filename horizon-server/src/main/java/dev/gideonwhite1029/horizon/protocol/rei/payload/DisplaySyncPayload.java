package dev.gideonwhite1029.horizon.protocol.rei.payload;

import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.protocol.core.HorizonCustomPayload;
import dev.gideonwhite1029.horizon.protocol.rei.display.Display;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.ByIdMap;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;

// This payload will never be sent to the client. We use PacketTransformer to send split payload.
public record DisplaySyncPayload(
    SyncType syncType,
    Collection<Display> displays,
    long version
) implements HorizonCustomPayload {

    public DisplaySyncPayload {
        displays = displays == null ? List.of() : List.copyOf(displays);
    }

    public static final StreamCodec<? super RegistryFriendlyByteBuf, DisplaySyncPayload> STREAM_CODEC = StreamCodec.composite(
        SyncType.STREAM_CODEC,
        DisplaySyncPayload::syncType,
        Display.dispatchCodec().apply(codec -> new StreamCodec<RegistryFriendlyByteBuf, Display>() {
                @Override
                public void encode(@NotNull RegistryFriendlyByteBuf buf, @NotNull Display display) {
                    final RegistryFriendlyByteBuf tmpBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), buf);
                    boolean encoded = false;
                    try {
                        codec.encode(tmpBuf, display);
                        encoded = true;
                    } catch (final Exception e) {
                        HorizonLogger.LOGGER.warning("Failed to encode display: " + display, e);
                    }
                    try {
                        if (encoded) {
                            buf.writeBoolean(true);
                            RegistryFriendlyByteBuf.writeByteArray(buf, ByteBufUtil.getBytes(tmpBuf));
                        } else {
                            buf.writeBoolean(false);
                        }
                    } finally {
                        tmpBuf.release();
                    }
                }

                @NotNull
                @Override
                public Display decode(@NotNull RegistryFriendlyByteBuf buf) {
                    // The DisplayDecoder will not be called on the server side
                    throw new UnsupportedOperationException();
                }
            }
        ).apply(ByteBufCodecs.<RegistryFriendlyByteBuf, Display, Collection<Display>>collection(ArrayList::new)).map(
            collection -> collection.stream().filter(Objects::nonNull).toList(),
            UnaryOperator.identity()
        ),
        DisplaySyncPayload::displays,
        ByteBufCodecs.LONG,
        DisplaySyncPayload::version,
        DisplaySyncPayload::new
    );


    public enum SyncType {
        APPEND,
        SET;

        public static final IntFunction<SyncType> BY_ID = ByIdMap.continuous(Enum::ordinal, values(), ByIdMap.OutOfBoundsStrategy.ZERO);
        public static final StreamCodec<ByteBuf, SyncType> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, Enum::ordinal);
    }
}
