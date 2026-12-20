package dev.gideonwhite1029.horizon.protocol.syncmatica.exchange;

import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.protocol.syncmatica.*;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

public class ModifyExchangeServer extends AbstractExchange {

    private final ServerPlacement placement;
    private final UUID placementId;

    public ModifyExchangeServer(final UUID placeId, final ExchangeTarget partner) {
        super(partner);
        placementId = placeId;
        placement = SyncmaticaProtocol.getSyncmaticManager().getPlacement(placementId);
    }

    @Override
    public boolean checkPacket(final @NotNull Identifier id, final FriendlyByteBuf packetBuf) {
        if (placement == null) {
            return false;
        }
        return id.equals(PacketType.MODIFY_FINISH.identifier) && checkUUID(packetBuf, placement.getId());
    }

    @Override
    public void handle(final @NotNull Identifier id, final @NotNull FriendlyByteBuf packetBuf) {
        packetBuf.readUUID();
        if (id.equals(PacketType.MODIFY_FINISH.identifier)) {
            try {
                CommunicationManager.receivePositionData(placement, packetBuf, getPartner());
                final PlayerIdentifier identifier = SyncmaticaProtocol.getPlayerIdentifierProvider().createOrGet(
                    getPartner()
                );
                placement.setLastModifiedBy(identifier);
                SyncmaticaProtocol.getSyncmaticManager().updateServerPlacement();
                succeed();
            } catch (final RuntimeException e) {
                HorizonLogger.LOGGER.warning("Rejected invalid syncmatica modify packet for " + placementId, e);
                close(true);
            }
        }
    }

    @Override
    public void init() {
        if (placement == null || CommunicationManager.getModifier(placement) != null) {
            close(true);
            return;
        }
        final PlayerIdentifier partnerIdentifier = SyncmaticaProtocol.getPlayerIdentifierProvider().createOrGet(this.getPartner());
        if (partnerIdentifier.getUuid().equals(placement.getOwner().getUuid())) {
            accept();
        } else {
            close(true);
        }
    }

    private void accept() {
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeUUID(placement.getId());
        getPartner().sendPacket(PacketType.MODIFY_REQUEST_ACCEPT.identifier, buf);
        CommunicationManager.setModifier(placement, this);
    }

    @Override
    protected void sendCancelPacket() {
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeUUID(placementId);
        getPartner().sendPacket(PacketType.MODIFY_REQUEST_DENY.identifier, buf);
    }

    public ServerPlacement getPlacement() {
        return placement;
    }

    @Override
    protected void onClose() {
        if (placement != null && CommunicationManager.getModifier(placement) == this) {
            CommunicationManager.setModifier(placement, null);
        }
    }
}
