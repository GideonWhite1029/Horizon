package dev.gideonwhite1029.horizon.protocol.syncmatica.exchange;

import dev.gideonwhite1029.horizon.protocol.syncmatica.*;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;

public class VersionHandshakeServer extends FeatureExchange {

    public VersionHandshakeServer(final ExchangeTarget partner) {
        super(partner);
    }

    @Override
    public boolean checkPacket(final @NotNull Identifier id, final FriendlyByteBuf packetBuf) {
        return id.equals(PacketType.REGISTER_VERSION.identifier)
            || super.checkPacket(id, packetBuf);
    }

    @Override
    public void handle(final @NotNull Identifier id, final FriendlyByteBuf packetBuf) {
        if (id.equals(PacketType.REGISTER_VERSION.identifier)) {
            final String partnerVersion = packetBuf.readUtf(32767);
            if (partnerVersion.equals("0.0.1")) {
                close(false);
                return;
            }
            final FeatureSet fs = FeatureSet.fromVersionString(partnerVersion);
            if (fs == null) {
                requestFeatureSet();
            } else {
                getPartner().setFeatureSet(fs);
                onFeatureSetReceive();
            }
        } else {
            super.handle(id, packetBuf);
        }
    }

    @Override
    public void onFeatureSetReceive() {
        final FriendlyByteBuf newBuf = new FriendlyByteBuf(Unpooled.buffer());
        final Collection<ServerPlacement> placements = SyncmaticaProtocol.getSyncmaticManager().getAll();
        newBuf.writeInt(placements.size());
        for (final ServerPlacement placement : placements) {
            CommunicationManager.putMetaData(placement, newBuf, getPartner());
        }
        getPartner().sendPacket(PacketType.CONFIRM_USER.identifier, newBuf);
        succeed();
    }

    @Override
    public void init() {
        final FriendlyByteBuf newBuf = new FriendlyByteBuf(Unpooled.buffer());
        newBuf.writeUtf(SyncmaticaProtocol.PROTOCOL_VERSION);
        getPartner().sendPacket(PacketType.REGISTER_VERSION.identifier, newBuf);
    }
}
