package dev.gideonwhite1029.horizon.protocol;

import dev.gideonwhite1029.horizon.HorizonConfig;
import dev.gideonwhite1029.horizon.protocol.core.Context;
import dev.gideonwhite1029.horizon.protocol.core.HorizonProtocol;
import dev.gideonwhite1029.horizon.protocol.core.ProtocolHandler;
import dev.gideonwhite1029.horizon.protocol.core.ProtocolUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.gamerules.GameRules;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@HorizonProtocol.Register(namespace = "appleskin")
public class AppleSkinProtocol implements HorizonProtocol {

    public static final String PROTOCOL_ID = "appleskin";

    private static final String SATURATION_CHANNEL = "saturation";
    private static final String EXHAUSTION_CHANNEL = "exhaustion";
    private static final String NATURAL_REGENERATION_CHANNEL = "natural_regeneration";

    private static final Identifier SATURATION_KEY = id(SATURATION_CHANNEL);
    private static final Identifier EXHAUSTION_KEY = id(EXHAUSTION_CHANNEL);
    private static final Identifier NATURAL_REGENERATION_KEY = id(NATURAL_REGENERATION_CHANNEL);
    private static final Set<String> KNOWN_CHANNELS = Set.of(
            SATURATION_CHANNEL,
            EXHAUSTION_CHANNEL,
            NATURAL_REGENERATION_CHANNEL
    );

    private static final float MINIMUM_EXHAUSTION_CHANGE_THRESHOLD = 0.01F;

    private static final Map<UUID, Float> PREVIOUS_SATURATION_LEVELS = new ConcurrentHashMap<>();
    private static final Map<UUID, Float> PREVIOUS_EXHAUSTION_LEVELS = new ConcurrentHashMap<>();
    private static final Map<UUID, Boolean> PREVIOUS_NATURAL_REGENERATION = new ConcurrentHashMap<>();

    private static final Map<UUID, Set<String>> SUBSCRIBED_CHANNELS = new ConcurrentHashMap<>();

    @Contract("_ -> new")
    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(PROTOCOL_ID, path);
    }

    @ProtocolHandler.PlayerJoin
    public static void onPlayerLoggedIn(@NotNull ServerPlayer player) {
        resetPlayerData(player.getUUID());
    }

    @ProtocolHandler.PlayerLeave
    public static void onPlayerLoggedOut(@NotNull ServerPlayer player) {
        UUID playerId = player.getUUID();
        SUBSCRIBED_CHANNELS.remove(playerId);
        resetPlayerData(playerId);
    }

    @ProtocolHandler.MinecraftRegister(onlyNamespace = true)
    public static void onPlayerSubscribed(@NotNull Context context, Identifier id) {
        String channel = id.getPath();
        if (!KNOWN_CHANNELS.contains(channel)) {
            return;
        }
        SUBSCRIBED_CHANNELS
                .computeIfAbsent(context.profile().id(), ignored -> ConcurrentHashMap.newKeySet())
                .add(channel);
    }

    @ProtocolHandler.Ticker
    public static void tick() {
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) {
            return;
        }
        for (Map.Entry<UUID, Set<String>> entry : SUBSCRIBED_CHANNELS.entrySet()) {
            UUID playerId = entry.getKey();
            ServerPlayer player = server.getPlayerList().getPlayer(playerId);
            if (player == null) {
                SUBSCRIBED_CHANNELS.remove(playerId);
                resetPlayerData(playerId);
                continue;
            }

            FoodData data = player.getFoodData();
            for (String channel : entry.getValue()) {
                switch (channel) {
                    case SATURATION_CHANNEL -> {
                        float saturation = data.getSaturationLevel();
                        Float previousSaturation = PREVIOUS_SATURATION_LEVELS.get(playerId);
                        if (previousSaturation == null || saturation != previousSaturation) {
                            ProtocolUtils.sendBytebufPacket(player, SATURATION_KEY, buf -> buf.writeFloat(saturation));
                            PREVIOUS_SATURATION_LEVELS.put(playerId, saturation);
                        }
                    }

                    case EXHAUSTION_CHANNEL -> {
                        float exhaustion = data.exhaustionLevel;
                        Float previousExhaustion = PREVIOUS_EXHAUSTION_LEVELS.get(playerId);
                        if (previousExhaustion == null || Math.abs(exhaustion - previousExhaustion) >= MINIMUM_EXHAUSTION_CHANGE_THRESHOLD) {
                            ProtocolUtils.sendBytebufPacket(player, EXHAUSTION_KEY, buf -> buf.writeFloat(exhaustion));
                            PREVIOUS_EXHAUSTION_LEVELS.put(playerId, exhaustion);
                        }
                    }

                    case NATURAL_REGENERATION_CHANNEL -> {
                        boolean regeneration = player.level().getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
                        Boolean previousRegeneration = PREVIOUS_NATURAL_REGENERATION.get(playerId);
                        if (previousRegeneration == null || regeneration != previousRegeneration) {
                            ProtocolUtils.sendBytebufPacket(player, NATURAL_REGENERATION_KEY, buf -> buf.writeBoolean(regeneration));
                            PREVIOUS_NATURAL_REGENERATION.put(playerId, regeneration);
                        }
                    }
                }
            }
        }
    }

    @ProtocolHandler.ReloadServer
    public static void onServerReload() {
        resetAllPlayerData();
    }

    /**
     * Removes all per-player state and subscriptions. Kept public for compatibility;
     * server reload uses {@link #resetAllPlayerData()} so existing clients keep their subscriptions.
     */
    public static void disableAllPlayer() {
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) {
            SUBSCRIBED_CHANNELS.clear();
            PREVIOUS_EXHAUSTION_LEVELS.clear();
            PREVIOUS_SATURATION_LEVELS.clear();
            PREVIOUS_NATURAL_REGENERATION.clear();
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            onPlayerLoggedOut(player);
        }
    }

    private static void resetAllPlayerData() {
        PREVIOUS_EXHAUSTION_LEVELS.clear();
        PREVIOUS_SATURATION_LEVELS.clear();
        PREVIOUS_NATURAL_REGENERATION.clear();
    }

    private static void resetPlayerData(UUID playerId) {
        PREVIOUS_EXHAUSTION_LEVELS.remove(playerId);
        PREVIOUS_SATURATION_LEVELS.remove(playerId);
        PREVIOUS_NATURAL_REGENERATION.remove(playerId);
    }

    @Override
    public int tickerInterval(String tickerID) {
        return HorizonConfig.syncTickInterval;
    }

    @Override
    public boolean isActive() {
        return HorizonConfig.appleskinEnable;
    }
}
