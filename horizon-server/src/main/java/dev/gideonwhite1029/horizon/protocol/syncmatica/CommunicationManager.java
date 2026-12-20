package dev.gideonwhite1029.horizon.protocol.syncmatica;

import com.mojang.authlib.GameProfile;
import dev.gideonwhite1029.horizon.HorizonConfig;
import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.protocol.core.HorizonProtocol;
import dev.gideonwhite1029.horizon.protocol.core.ProtocolHandler;
import dev.gideonwhite1029.horizon.protocol.syncmatica.exchange.*;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Handles syncmatica protocol exchanges and maintains shared placement/download state.
 * Shared collections are concurrent because they are touched by protocol and scheduler threads.
 */
@HorizonProtocol.Register(namespace = "syncmatica")
public class CommunicationManager implements HorizonProtocol {

    private static final Collection<ExchangeTarget> broadcastTargets = new CopyOnWriteArrayList<>();
    private static final Map<UUID, Boolean> downloadState = new ConcurrentHashMap<>();
    private static final Map<UUID, Exchange> modifyState = new ConcurrentHashMap<>();
    private static final Rotation[] ROT_ORDINALS = Rotation.values();
    private static final Mirror[] MIR_ORDINALS = Mirror.values();
    private static final Map<UUID, List<ServerPlacement>> downloadingFile = new ConcurrentHashMap<>();
    private static final Map<ExchangeTarget, ServerPlayer> playerMap = new ConcurrentHashMap<>();
    private static final int MAX_SUBREGIONS = 1024;
    private static final int MAX_PENDING_DOWNLOADS_PER_PLAYER = 10;
    private static final Map<UUID, Integer> pendingDownloadsByPlayer = new ConcurrentHashMap<>();

    @Nullable
    public static GameProfile getGameProfile(final ExchangeTarget exchangeTarget) {
        final ServerPlayer player = playerMap.get(exchangeTarget);
        return player == null ? null : player.getGameProfile();
    }

    @ProtocolHandler.PlayerJoin
    public static void onPlayerJoin(final ServerPlayer player) {
        final ExchangeTarget newPlayer = player.connection.exchangeTarget;
        final VersionHandshakeServer hi = new VersionHandshakeServer(newPlayer);
        playerMap.put(newPlayer, player);
        final GameProfile profile = player.getGameProfile();
        SyncmaticaProtocol.getPlayerIdentifierProvider().updateName(profile.id(), profile.name());
        startExchangeUnchecked(hi);
    }

    @ProtocolHandler.PlayerLeave
    public static void onPlayerLeave(final ServerPlayer player) {
        final ExchangeTarget oldPlayer = player.connection.exchangeTarget;
        final Collection<Exchange> potentialMessageTarget = oldPlayer.getExchanges();
        for (final Exchange target : potentialMessageTarget) {
            target.close(false);
            handleExchange(target);
        }
        broadcastTargets.remove(oldPlayer);
        playerMap.remove(oldPlayer);
        synchronized (pendingDownloadsByPlayer) {
            pendingDownloadsByPlayer.remove(player.getUUID());
        }
    }

    @ProtocolHandler.PayloadReceiver(payload = SyncmaticaPayload.class)
    public static void onPacketGet(final ServerPlayer player, final SyncmaticaPayload payload) {
        onPacket(player.connection.exchangeTarget, payload.packetType(), payload.data());
    }

    public static void onPacket(final @NotNull ExchangeTarget source, final Identifier id, final FriendlyByteBuf packetBuf) {
        try {
            Exchange handler = null;
            final Collection<Exchange> potentialMessageTarget = source.getExchanges();
            if (potentialMessageTarget != null) {
                for (final Exchange target : potentialMessageTarget) {
                    if (target.checkPacket(id, packetBuf)) {
                        target.handle(id, packetBuf);
                        handler = target;
                        break;
                    }
                }
            }
            if (handler == null) {
                handle(source, id, packetBuf);
            } else if (handler.isFinished()) {
                notifyClose(handler);
            }
        } catch (final RuntimeException e) {
            HorizonLogger.LOGGER.warning("Failed to handle syncmatica packet " + id + " from " + source, e);
        }
    }

    protected static void handle(final ExchangeTarget source, final @NotNull Identifier id, final FriendlyByteBuf packetBuf) {
        if (id.equals(PacketType.REQUEST_LITEMATIC.identifier)) {
            final UUID syncmaticaId = packetBuf.readUUID();
            final ServerPlacement placement = SyncmaticaProtocol.getSyncmaticManager().getPlacement(syncmaticaId);
            if (placement == null) {
                return;
            }
            final File toUpload = SyncmaticaProtocol.getFileStorage().getLocalLitematic(placement);
            if (toUpload == null) {
                return;
            }
            final UploadExchange upload;
            try {
                upload = new UploadExchange(placement, toUpload, source);
            } catch (final FileNotFoundException e) {
                HorizonLogger.LOGGER.warning("Failed to open litematic for upload " + placement.getId(), e);
                return;
            }
            startExchange(upload);
            return;
        }
        if (id.equals(PacketType.REGISTER_METADATA.identifier)) {
            final ServerPlacement placement = receiveMetaData(packetBuf, source);
            if (SyncmaticaProtocol.getSyncmaticManager().getPlacement(placement.getId()) != null) {
                cancelShare(source, placement);
                return;
            }

            final ServerPlayer sourcePlayer = playerMap.get(source);
            if (sourcePlayer == null) {
                cancelShare(source, placement);
                return;
            }
            final GameProfile profile = sourcePlayer.getGameProfile();
            final PlayerIdentifier playerIdentifier = SyncmaticaProtocol.getPlayerIdentifierProvider().createOrGet(profile);
            if (!placement.getOwner().equals(playerIdentifier)) {
                placement.setOwner(playerIdentifier);
                placement.setLastModifiedBy(playerIdentifier);
            }

            final LocalLitematicState localState = SyncmaticaProtocol.getFileStorage().getLocalState(placement);
            if (!localState.isLocalFileReady()) {
                if (localState == LocalLitematicState.DOWNLOADING_LITEMATIC) {
                    downloadingFile.computeIfAbsent(placement.getHash(), ignored -> new CopyOnWriteArrayList<>()).add(placement);
                    return;
                }
                final UUID playerUUID = sourcePlayer.getUUID();
                if (!reservePendingDownload(playerUUID)) {
                    cancelShare(source, placement);
                    return;
                }
                try {
                    download(placement, source);
                } catch (final Exception e) {
                    releasePendingDownload(playerUUID);
                    HorizonLogger.LOGGER.warning("Failed to start litematic download " + placement.getId(), e);
                }
                return;
            }

            addPlacement(source, placement);
            return;
        }
        if (id.equals(PacketType.REMOVE_SYNCMATIC.identifier)) {
            final UUID placementId = packetBuf.readUUID();
            final ServerPlacement placement = SyncmaticaProtocol.getSyncmaticManager().getPlacement(placementId);
            if (placement == null) {
                return;
            }
            final GameProfile profile = getGameProfile(source);
            if (profile == null || !profile.id().equals(placement.getOwner().getUuid())) {
                return;
            }

            final Exchange modifier = getModifier(placement);
            if (modifier != null) {
                modifier.close(true);
                notifyClose(modifier);
            }
            SyncmaticaProtocol.getSyncmaticManager().removePlacement(placement);
            for (final ExchangeTarget client : broadcastTargets) {
                final FriendlyByteBuf newPacketBuf = new FriendlyByteBuf(Unpooled.buffer());
                newPacketBuf.writeUUID(placement.getId());
                client.sendPacket(PacketType.REMOVE_SYNCMATIC.identifier, newPacketBuf);
            }
            return;
        }
        if (id.equals(PacketType.MODIFY_REQUEST.identifier)) {
            final UUID placementId = packetBuf.readUUID();
            final ModifyExchangeServer modifier = new ModifyExchangeServer(placementId, source);
            startExchange(modifier);
        }
    }

    protected static void handleExchange(final Exchange exchange) {
        if (exchange instanceof DownloadExchange downloadExchange) {
            final ServerPlacement p = downloadExchange.getPlacement();

            final ServerPlayer downloaderPlayer = playerMap.get(exchange.getPartner());
            if (downloaderPlayer != null) {
                releasePendingDownload(downloaderPlayer.getUUID());
            }

            final List<ServerPlacement> waitingPlacements = downloadingFile.remove(p.getHash());
            if (exchange.isSuccessful()) {
                addPlacement(exchange.getPartner(), p);
                if (waitingPlacements != null) {
                    for (final ServerPlacement placement : waitingPlacements) {
                        addPlacement(exchange.getPartner(), placement);
                    }
                }
            } else {
                cancelShare(exchange.getPartner(), p);
                if (waitingPlacements != null) {
                    for (final ServerPlacement placement : waitingPlacements) {
                        cancelShare(exchange.getPartner(), placement);
                    }
                }
            }
            return;
        }
        if (exchange instanceof VersionHandshakeServer && exchange.isSuccessful()) {
            if (!broadcastTargets.contains(exchange.getPartner())) {
                broadcastTargets.add(exchange.getPartner());
            }
        }
        if (exchange instanceof ModifyExchangeServer modifyExchange && exchange.isSuccessful()) {
            final ServerPlacement placement = modifyExchange.getPlacement();
            for (final ExchangeTarget client : broadcastTargets) {
                if (client.getFeatureSet().hasFeature(Feature.MODIFY)) {
                    final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
                    buf.writeUUID(placement.getId());
                    putPositionData(placement, buf, client);
                    if (client.getFeatureSet().hasFeature(Feature.CORE_EX)) {
                        buf.writeUUID(placement.getLastModifiedBy().getUuid());
                        buf.writeUtf(placement.getLastModifiedBy().getName());
                    }
                    client.sendPacket(PacketType.MODIFY.identifier, buf);
                } else {
                    final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
                    buf.writeUUID(placement.getId());
                    client.sendPacket(PacketType.REMOVE_SYNCMATIC.identifier, buf);
                    sendMetaData(placement, client);
                }
            }
        }
    }

    private static void addPlacement(final ExchangeTarget t, final @NotNull ServerPlacement placement) {
        if (SyncmaticaProtocol.getSyncmaticManager().getPlacement(placement.getId()) != null) {
            cancelShare(t, placement);
            return;
        }
        SyncmaticaProtocol.getSyncmaticManager().addPlacement(placement);
        for (final ExchangeTarget target : broadcastTargets) {
            sendMetaData(placement, target);
        }
    }

    private static void cancelShare(final @NotNull ExchangeTarget source, final @NotNull ServerPlacement placement) {
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeUUID(placement.getId());
        source.sendPacket(PacketType.CANCEL_SHARE.identifier, buf);
    }

    public static void sendMetaData(final ServerPlacement metaData, final ExchangeTarget target) {
        final FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        putMetaData(metaData, buf, target);
        target.sendPacket(PacketType.REGISTER_METADATA.identifier, buf);
    }

    public static void putMetaData(final @NotNull ServerPlacement metaData, final @NotNull FriendlyByteBuf buf, final @NotNull ExchangeTarget exchangeTarget) {
        buf.writeUUID(metaData.getId());

        buf.writeUtf(SyncmaticaProtocol.sanitizeFileName(metaData.getName()));
        buf.writeUUID(metaData.getHash());

        if (exchangeTarget.getFeatureSet().hasFeature(Feature.CORE_EX)) {
            buf.writeUUID(metaData.getOwner().getUuid());
            buf.writeUtf(metaData.getOwner().getName());
            buf.writeUUID(metaData.getLastModifiedBy().getUuid());
            buf.writeUtf(metaData.getLastModifiedBy().getName());
        }

        putPositionData(metaData, buf, exchangeTarget);
    }

    public static void putPositionData(final @NotNull ServerPlacement metaData, final @NotNull FriendlyByteBuf buf, final @NotNull ExchangeTarget exchangeTarget) {
        buf.writeBlockPos(metaData.getPosition());
        buf.writeUtf(metaData.getDimension());
        buf.writeInt(metaData.getRotation().ordinal());
        buf.writeInt(metaData.getMirror().ordinal());

        if (exchangeTarget.getFeatureSet().hasFeature(Feature.CORE_EX)) {
            final Map<String, SubRegionPlacementModification> modifications = metaData.getSubRegionData().getModificationData();
            if (modifications == null) {
                buf.writeInt(0);
                return;
            }

            final Collection<SubRegionPlacementModification> regionData = modifications.values();
            buf.writeInt(regionData.size());

            for (final SubRegionPlacementModification subPlacement : regionData) {
                buf.writeUtf(subPlacement.name);
                buf.writeBlockPos(subPlacement.position);
                buf.writeInt(subPlacement.rotation.ordinal());
                buf.writeInt(subPlacement.mirror.ordinal());
            }
        }
    }

    public static ServerPlacement receiveMetaData(final @NotNull FriendlyByteBuf buf, final @NotNull ExchangeTarget exchangeTarget) {
        final UUID id = buf.readUUID();

        final String fileName = SyncmaticaProtocol.sanitizeFileName(buf.readUtf(32767));
        final UUID hash = buf.readUUID();

        PlayerIdentifier owner = PlayerIdentifier.MISSING_PLAYER;
        PlayerIdentifier lastModifiedBy = PlayerIdentifier.MISSING_PLAYER;

        if (exchangeTarget.getFeatureSet().hasFeature(Feature.CORE_EX)) {
            final PlayerIdentifierProvider provider = SyncmaticaProtocol.getPlayerIdentifierProvider();
            owner = provider.createOrGet(buf.readUUID(), buf.readUtf(32767));
            lastModifiedBy = provider.createOrGet(buf.readUUID(), buf.readUtf(32767));
        }

        final ServerPlacement placement = new ServerPlacement(id, fileName, hash, owner);
        placement.setLastModifiedBy(lastModifiedBy);

        receivePositionData(placement, buf, exchangeTarget);

        return placement;
    }

    public static void receivePositionData(final @NotNull ServerPlacement placement, final @NotNull FriendlyByteBuf buf, final @NotNull ExchangeTarget exchangeTarget) {
        final BlockPos pos = buf.readBlockPos();
        final String dimensionId = buf.readUtf(32767);

        final int rotIdx = buf.readInt();
        if (rotIdx < 0 || rotIdx >= ROT_ORDINALS.length) {
            throw new IllegalArgumentException("Invalid rotation ordinal: " + rotIdx);
        }
        final int mirIdx = buf.readInt();
        if (mirIdx < 0 || mirIdx >= MIR_ORDINALS.length) {
            throw new IllegalArgumentException("Invalid mirror ordinal: " + mirIdx);
        }
        placement.move(dimensionId, pos, ROT_ORDINALS[rotIdx], MIR_ORDINALS[mirIdx]);

        if (exchangeTarget.getFeatureSet().hasFeature(Feature.CORE_EX)) {
            final SubRegionData subRegionData = placement.getSubRegionData();
            subRegionData.reset();
            final int rawLimit = buf.readInt();
            if (rawLimit < 0) {
                throw new IllegalArgumentException("Negative subregion count: " + rawLimit);
            }
            if (rawLimit > MAX_SUBREGIONS) {
                throw new IllegalArgumentException("Subregion count exceeds maximum of " + MAX_SUBREGIONS + ": " + rawLimit);
            }
            for (int i = 0; i < rawLimit; i++) {
                final String subName = buf.readUtf(32767);
                final BlockPos subPos = buf.readBlockPos();
                final int subRotIdx = buf.readInt();
                if (subRotIdx < 0 || subRotIdx >= ROT_ORDINALS.length) {
                    throw new IllegalArgumentException("Invalid subregion rotation ordinal: " + subRotIdx);
                }
                final int subMirIdx = buf.readInt();
                if (subMirIdx < 0 || subMirIdx >= MIR_ORDINALS.length) {
                    throw new IllegalArgumentException("Invalid subregion mirror ordinal: " + subMirIdx);
                }
                subRegionData.modify(subName, subPos, ROT_ORDINALS[subRotIdx], MIR_ORDINALS[subMirIdx]);
            }
        }
    }

    public static void download(final ServerPlacement syncmatic, final ExchangeTarget source) throws NoSuchAlgorithmException, IOException {
        final LocalLitematicState localState = SyncmaticaProtocol.getFileStorage().getLocalState(syncmatic);
        if (!localState.isReadyForDownload()) {
            throw new IllegalArgumentException(syncmatic.toString() + " is not ready for download local state is: " + localState);
        }
        final File toDownload = SyncmaticaProtocol.getFileStorage().createLocalLitematic(syncmatic);
        final Exchange downloadExchange;
        try {
            downloadExchange = new DownloadExchange(syncmatic, toDownload, source);
        } catch (final NoSuchAlgorithmException | IOException e) {
            if (toDownload.exists() && !toDownload.delete()) {
                HorizonLogger.LOGGER.warning("Failed to delete incomplete litematic file " + toDownload);
            }
            throw e;
        }
        setDownloadState(syncmatic, true);
        try {
            startExchange(downloadExchange);
        } catch (final RuntimeException e) {
            downloadExchange.close(false);
            throw e;
        }
    }

    public static void setDownloadState(final @NotNull ServerPlacement syncmatic, final boolean b) {
        if (b) {
            downloadState.put(syncmatic.getHash(), Boolean.TRUE);
        } else {
            downloadState.remove(syncmatic.getHash());
        }
    }

    public static boolean getDownloadState(final @NotNull ServerPlacement syncmatic) {
        return downloadState.getOrDefault(syncmatic.getHash(), false);
    }

    public static void setModifier(final @NotNull ServerPlacement syncmatic, final Exchange exchange) {
        if (exchange == null) {
            modifyState.remove(syncmatic.getHash());
        } else {
            modifyState.put(syncmatic.getHash(), exchange);
        }
    }

    public static Exchange getModifier(final @NotNull ServerPlacement syncmatic) {
        return modifyState.get(syncmatic.getHash());
    }

    public static void startExchange(final @NotNull Exchange newExchange) {
        if (!broadcastTargets.contains(newExchange.getPartner())) {
            throw new IllegalArgumentException(newExchange.getPartner().toString() + " is not a valid ExchangeTarget");
        }
        startExchangeUnchecked(newExchange);
    }

    protected static void startExchangeUnchecked(final @NotNull Exchange newExchange) {
        newExchange.getPartner().getExchanges().add(newExchange);
        newExchange.init();
        if (newExchange.isFinished()) {
            notifyClose(newExchange);
        }
    }

    public static void notifyClose(final @NotNull Exchange e) {
        e.getPartner().getExchanges().remove(e);
        handleExchange(e);
    }

    public void sendMessage(final @NotNull ExchangeTarget client, final MessageType type, final String identifier) {
        if (client.getFeatureSet().hasFeature(Feature.MESSAGE)) {
            final FriendlyByteBuf newPacketBuf = new FriendlyByteBuf(Unpooled.buffer());
            newPacketBuf.writeUtf(type.toString());
            newPacketBuf.writeUtf(identifier);
            client.sendPacket(PacketType.MESSAGE.identifier, newPacketBuf);
        } else {
            final ServerPlayer player = playerMap.get(client);
            if (player != null) {
                player.sendSystemMessage(Component.literal("Syncmatica " + type + " " + identifier));
            }
        }
    }

    private static boolean reservePendingDownload(final UUID playerUUID) {
        synchronized (pendingDownloadsByPlayer) {
            final int pending = pendingDownloadsByPlayer.getOrDefault(playerUUID, 0);
            if (pending >= MAX_PENDING_DOWNLOADS_PER_PLAYER) {
                return false;
            }
            pendingDownloadsByPlayer.put(playerUUID, pending + 1);
            return true;
        }
    }

    private static void releasePendingDownload(final UUID playerUUID) {
        if (playerUUID == null) {
            return;
        }
        synchronized (pendingDownloadsByPlayer) {
            final int pending = pendingDownloadsByPlayer.getOrDefault(playerUUID, 0) - 1;
            if (pending <= 0) {
                pendingDownloadsByPlayer.remove(playerUUID);
            } else {
                pendingDownloadsByPlayer.put(playerUUID, pending);
            }
        }
    }

    @Override
    public boolean isActive() {
        return HorizonConfig.syncmaticaProtocol;
    }
}
