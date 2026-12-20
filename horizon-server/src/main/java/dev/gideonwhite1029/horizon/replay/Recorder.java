package dev.gideonwhite1029.horizon.replay;

import com.mojang.serialization.DynamicOps;
import dev.gideonwhite1029.horizon.HorizonLogger;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.local.LocalChannel;
import net.minecraft.SharedConstants;
import net.minecraft.core.LayeredRegistryAccess;
import net.minecraft.core.RegistrySynchronization;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ClientboundServerLinksPacket;
import net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket;
import net.minecraft.network.protocol.common.custom.BrandPayload;
import net.minecraft.network.protocol.configuration.ClientboundFinishConfigurationPacket;
import net.minecraft.network.protocol.configuration.ClientboundRegistryDataPacket;
import net.minecraft.network.protocol.configuration.ClientboundSelectKnownPacks;
import net.minecraft.network.protocol.configuration.ClientboundUpdateEnabledFeaturesPacket;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundTrackedWaypointPacket;
import net.minecraft.network.protocol.login.ClientboundLoginFinishedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.RegistryLayer;
import net.minecraft.server.packs.repository.KnownPack;
import net.minecraft.tags.TagNetworkSerialization;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.flag.FeatureFlags;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Captures outgoing clientbound packets into a replay recording.
 */
public class Recorder extends Connection {

    private static final HorizonLogger LOGGER = HorizonLogger.LOGGER;
    private static final byte LOGIN_FINISHED_CREDENTIALS = 0;

    private final ExecutorService saveService;
    private final ReplayFile replayFile;
    private final ServerPhotographer photographer;
    private final RecorderOption recorderOption;
    private final RecordMetaData metaData;
    private final AtomicBoolean isSaving = new AtomicBoolean(false);

    private volatile boolean stopped = false;
    private volatile boolean paused = false;

    private volatile long startTime;
    private volatile long lastPacket;
    private volatile long timeShift = 0;

    private volatile boolean isSaved;
    private volatile ConnectionProtocol state = ConnectionProtocol.LOGIN;

    public Recorder(ServerPhotographer photographer, RecorderOption recorderOption, File replayFile) throws IOException {
        super(PacketFlow.CLIENTBOUND);

        this.photographer = photographer;
        this.recorderOption = recorderOption;
        this.metaData = new RecordMetaData();
        this.saveService = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "Horizon-Replay-Saver");
            thread.setDaemon(true);
            return thread;
        });
        try {
            this.replayFile = new ReplayFile(replayFile, saveService);
        } catch (IOException | RuntimeException e) {
            saveService.shutdown();
            throw e;
        }
        this.channel = new LocalChannel();
    }

    public void start() {
        startTime = System.currentTimeMillis();

        metaData.singleplayer = false;
        metaData.serverName = recorderOption.serverName;
        metaData.date = startTime;
        metaData.mcversion = SharedConstants.getCurrentVersion().name();
        metaData.selfId = photographer.getId();

        this.savePacket(new ClientboundLoginFinishedPacket(photographer.getGameProfile(), MinecraftServer.getServer().getConnection().getSessionId(), LOGIN_FINISHED_CREDENTIALS), ConnectionProtocol.LOGIN);
        this.startConfiguration();
    }

    public void startPlaying() {
        savePacket(ClientboundPlayerPositionPacket.of(photographer.getId(), PositionMoveRotation.of(photographer), Collections.emptySet()));

        if (recorderOption.forceWeather != null) {
            setWeather(recorderOption.forceWeather);
        }
    }

    public void startConfiguration() {
        this.state = ConnectionProtocol.CONFIGURATION;
        MinecraftServer server = MinecraftServer.getServer();

        this.savePacket(new ClientboundCustomPayloadPacket(new BrandPayload(server.getServerModName())), ConnectionProtocol.CONFIGURATION);
        this.savePacket(new ClientboundServerLinksPacket(server.serverLinks().untrust()), ConnectionProtocol.CONFIGURATION);
        this.savePacket(new ClientboundUpdateEnabledFeaturesPacket(FeatureFlags.REGISTRY.toNames(server.getWorldData().enabledFeatures())), ConnectionProtocol.CONFIGURATION);

        List<KnownPack> knownPacksList = server.getResourceManager().listPacks()
                .flatMap(resourcePack -> resourcePack.location().knownPackInfo().stream())
                .toList();
        this.savePacket(new ClientboundSelectKnownPacks(knownPacksList), ConnectionProtocol.CONFIGURATION);

        server.getServerResourcePack().ifPresent(info -> this.savePacket(new ClientboundResourcePackPushPacket(
                info.id(), info.url(), info.hash(), info.isRequired(), Optional.ofNullable(info.prompt())
        )));

        LayeredRegistryAccess<RegistryLayer> layeredRegistryAccess = server.registries();
        DynamicOps<Tag> dynamicOps = layeredRegistryAccess.compositeAccess().createSerializationContext(NbtOps.INSTANCE);
        RegistrySynchronization.packRegistries(dynamicOps, layeredRegistryAccess.getAccessFrom(RegistryLayer.WORLD), Set.copyOf(knownPacksList),
                (key, entries) -> this.savePacket(new ClientboundRegistryDataPacket(key, entries), ConnectionProtocol.CONFIGURATION)
        );
        this.savePacket(new ClientboundUpdateTagsPacket(TagNetworkSerialization.serializeTagsToNetwork(layeredRegistryAccess)), ConnectionProtocol.CONFIGURATION);

        this.savePacket(ClientboundFinishConfigurationPacket.INSTANCE, ConnectionProtocol.CONFIGURATION);
        state = ConnectionProtocol.PLAY;
    }

    @Override
    public void flushChannel() {
        // Replay packets are written directly to the replay file.
    }

    public void stop() {
        stopped = true;
    }

    public synchronized void pauseRecording() {
        paused = true;
    }

    public synchronized void resumeRecording() {
        if (paused) {
            final long now = getRecordedTime();
            timeShift += now - lastPacket;
            paused = false;
        }
    }

    public void setWeather(RecorderOption.RecordWeather weather) {
        if (weather != null) {
            weather.getPackets().forEach(this::savePacket);
        }
    }

    public long getRecordedTime() {
        final long base = System.currentTimeMillis() - startTime;
        return base - timeShift;
    }

    private synchronized long getCurrentTimeAndUpdate() {
        if (paused) {
            return lastPacket;
        }
        return lastPacket = getRecordedTime();
    }

    @Override
    public boolean isConnected() {
        return true;
    }

    @Override
    public void send(@NotNull Packet<?> packet, @Nullable ChannelFutureListener callbacks, boolean flush) {
        if (stopped) {
            return;
        }
        switch (packet) {
            case BundlePacket<?> bundle -> {
                bundle.subPackets().forEach(subPacket -> send(subPacket, null));
                return;
            }
            case ClientboundAddEntityPacket addEntity -> {
                if (addEntity.getType() == EntityTypes.PLAYER && metaData.players.add(addEntity.getUUID())) {
                    saveMetadata();
                }
            }
            case ClientboundDisconnectPacket ignored -> {
                return;
            }
            case ClientboundTrackedWaypointPacket ignored -> {
                return;
            }
            default -> {
            }
        }

        if (recorderOption.forceWeather != null && packet instanceof ClientboundGameEventPacket gameEvent) {
            ClientboundGameEventPacket.Type type = gameEvent.getEvent();
            if (type == ClientboundGameEventPacket.START_RAINING
                    || type == ClientboundGameEventPacket.STOP_RAINING
                    || type == ClientboundGameEventPacket.RAIN_LEVEL_CHANGE
                    || type == ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE) {
                return;
            }
        }

        if (recorderOption.ignoreChat && (packet instanceof ClientboundSystemChatPacket || packet instanceof ClientboundPlayerChatPacket)) {
            return;
        }

        savePacket(packet);
    }

    private void saveMetadata() {
        if (saveService.isShutdown()) {
            return;
        }
        try {
            saveService.execute(() -> {
                try {
                    replayFile.saveMetaData(metaData);
                } catch (IOException e) {
                    LOGGER.severe("Failed to save replay metadata", e);
                }
            });
        } catch (RejectedExecutionException e) {
            LOGGER.warning("Replay save executor is shut down; skipping metadata save", e);
        }
    }

    private void savePacket(Packet<?> packet) {
        this.savePacket(packet, state);
    }

    private void savePacket(Packet<?> packet, final ConnectionProtocol protocol) {
        final long timestamp = getCurrentTimeAndUpdate();
        try {
            replayFile.savePacket(timestamp, packet, protocol);
        } catch (Exception e) {
            LOGGER.severe("Error saving packet on thread " + Thread.currentThread() + ". Are you using some plugin that modify data asynchronously?", e);
        }
    }

    public boolean isSaved() {
        return isSaved;
    }

    public CompletableFuture<Void> saveRecording(File dest, boolean save) {
        if (!isSaving.compareAndSet(false, true)) {
            LOGGER.warning("saveRecording() called twice");
            return CompletableFuture.failedFuture(new IllegalStateException("saveRecording() called twice"));
        }
        final long duration = lastPacket;
        metaData.duration = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, duration));
        CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
            try {
                replayFile.saveMetaData(metaData);
                if (save) {
                    replayFile.closeAndSave(dest);
                } else {
                    replayFile.closeNotSave();
                }
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, saveService);
        return future.whenComplete((ignored, error) -> {
            if (error == null) {
                isSaved = true;
            } else {
                isSaving.set(false);
                if (error instanceof CompletionException && error.getCause() instanceof Exception cause) {
                    LOGGER.severe("Failed to save replay recording", cause);
                } else {
                    LOGGER.severe("Failed to save replay recording", new RuntimeException(error));
                }
            }
            saveService.shutdown();
        });
    }
}
