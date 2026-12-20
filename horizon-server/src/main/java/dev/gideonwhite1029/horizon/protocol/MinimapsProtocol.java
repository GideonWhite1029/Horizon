package dev.gideonwhite1029.horizon.protocol;

import dev.gideonwhite1029.horizon.HorizonConfig;
import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.protocol.core.Context;
import dev.gideonwhite1029.horizon.protocol.core.HorizonProtocol;
import dev.gideonwhite1029.horizon.protocol.core.ProtocolHandler;
import dev.gideonwhite1029.horizon.protocol.core.ProtocolUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import org.bukkit.event.player.PlayerKickEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@HorizonProtocol.Register(namespace = "xaerominimap")
public class MinimapsProtocol implements HorizonProtocol {

    private static final HorizonLogger LOGGER = HorizonLogger.LOGGER;

    public static final String PROTOCOL_ID_XAERO_MINI = "xaerominimap";
    public static final String PROTOCOL_ID_XAERO_WORLD = "xaeroworldmap";
    public static final String PROTOCOL_ID_JOURNEY = "journeymap";

    private static final Identifier XAERO_MINIMAP_KEY = idXaeroMini("main");
    private static final Identifier XAERO_WORLDMAP_KEY = idXaeroWorld("main");

    private static final byte XAERO_SERVER_INFO_OPCODE = 0;

    private static final Map<UUID, String> PLAYERS_WITH_MINIMAPS = new ConcurrentHashMap<>();

    @Nullable
    public static Identifier idXaeroMini(String path) {
        return Identifier.tryBuild(PROTOCOL_ID_XAERO_MINI, path);
    }

    @Nullable
    public static Identifier idXaeroWorld(String path) {
        return Identifier.tryBuild(PROTOCOL_ID_XAERO_WORLD, path);
    }

    @Nullable
    public static Identifier idJourneyMap(String path) {
        return Identifier.tryBuild(PROTOCOL_ID_JOURNEY, path);
    }

    @ProtocolHandler.Init
    public static void init() {
        LOGGER.info("Initializing MiniMaps protocol handler (Xaero's Map, JourneyMap)");
    }

    @ProtocolHandler.PlayerJoin
    public static void onPlayerJoin(ServerPlayer player) {
        if (HorizonConfig.xaeroMapEnable && !HorizonConfig.blockXaeromap) {
            sendXaeroServerInfo(player);
        }
    }

    @ProtocolHandler.PlayerLeave
    public static void onPlayerLeave(ServerPlayer player) {
        PLAYERS_WITH_MINIMAPS.remove(player.getUUID());
    }

    @ProtocolHandler.MinecraftRegister(key = PROTOCOL_ID_XAERO_MINI + ":main", stage = ProtocolHandler.Stage.CONFIGURATION)
    public static void onXaeroMinimapRegisterConfig(Context context, Identifier channelId) {
        handleConfigurationRegistration(context, "Xaero's Minimap", "Xaero's Map", HorizonConfig.blockXaeromap);
    }

    @ProtocolHandler.MinecraftRegister(key = PROTOCOL_ID_XAERO_WORLD + ":main", stage = ProtocolHandler.Stage.CONFIGURATION)
    public static void onXaeroWorldmapRegisterConfig(Context context, Identifier channelId) {
        handleConfigurationRegistration(context, "Xaero's Worldmap", "Xaero's Map", HorizonConfig.blockXaeromap);
    }

    @ProtocolHandler.MinecraftRegister(key = PROTOCOL_ID_JOURNEY + ":perm_req", stage = ProtocolHandler.Stage.CONFIGURATION)
    public static void onJourneyMapRegisterConfig(Context context, Identifier channelId) {
        handleConfigurationRegistration(context, "JourneyMap", "JourneyMap", HorizonConfig.blockJourneyMap);
    }

    @ProtocolHandler.MinecraftRegister(key = PROTOCOL_ID_XAERO_MINI + ":main", stage = ProtocolHandler.Stage.GAME)
    public static void onXaeroMinimapRegister(ServerPlayer player, Identifier channelId) {
        handleGameRegistration(player, "Xaero's Minimap", "Xaero's Map", HorizonConfig.blockXaeromap);
    }

    @ProtocolHandler.MinecraftRegister(key = PROTOCOL_ID_XAERO_WORLD + ":main", stage = ProtocolHandler.Stage.GAME)
    public static void onXaeroWorldmapRegister(ServerPlayer player, Identifier channelId) {
        handleGameRegistration(player, "Xaero's Worldmap", "Xaero's Map", HorizonConfig.blockXaeromap);
    }

    @ProtocolHandler.MinecraftRegister(key = PROTOCOL_ID_JOURNEY + ":perm_req", stage = ProtocolHandler.Stage.GAME)
    public static void onJourneyMapRegister(ServerPlayer player, Identifier channelId) {
        handleGameRegistration(player, "JourneyMap", "JourneyMap", HorizonConfig.blockJourneyMap);
    }

    private static void handleConfigurationRegistration(
            Context context,
            String modName,
            String minimapType,
            boolean block
    ) {
        UUID playerId = context.profile().id();
        String playerName = sanitizeForLog(context.profile().name());
        LOGGER.info("Player " + playerName + " has " + modName + " installed (config stage)");
        PLAYERS_WITH_MINIMAPS.put(playerId, minimapType);

        if (block) {
            context.connection().disconnect(Component.literal(HorizonConfig.blockMinimapsMessage));
            LOGGER.info("Player " + playerName + " was kicked for using " + modName);
        }
    }

    private static void handleGameRegistration(
            ServerPlayer player,
            String modName,
            String minimapType,
            boolean block
    ) {
        UUID playerId = player.getUUID();
        String playerName = sanitizeForLog(player.getScoreboardName());
        LOGGER.info("Player " + playerName + " has " + modName + " installed");
        PLAYERS_WITH_MINIMAPS.put(playerId, minimapType);

        if (block) {
            player.connection.disconnect(Component.literal(HorizonConfig.blockMinimapsMessage), PlayerKickEvent.Cause.KICK_COMMAND);
            LOGGER.info("Player " + playerName + " was kicked for using " + modName);
        }
    }

    public static void sendXaeroServerInfo(@NotNull ServerPlayer player) {
        if (!HorizonConfig.xaeroMapEnable || HorizonConfig.blockXaeromap) {
            return;
        }
        sendXaeroServerId(player, XAERO_MINIMAP_KEY);
        sendXaeroServerId(player, XAERO_WORLDMAP_KEY);
        LOGGER.info("Sent Xaero's Map server ID to player " + sanitizeForLog(player.getScoreboardName()));
    }

    private static void sendXaeroServerId(ServerPlayer player, Identifier key) {
        ProtocolUtils.sendBytebufPacket(player, key, buf -> {
            buf.writeByte(XAERO_SERVER_INFO_OPCODE);
            buf.writeInt(HorizonConfig.xaeroMapServerID);
        });
    }

    public static boolean hasAnyMinimap(@NotNull ServerPlayer player) {
        return PLAYERS_WITH_MINIMAPS.containsKey(player.getUUID());
    }

    @Nullable
    public static String getMinimapType(@NotNull ServerPlayer player) {
        return PLAYERS_WITH_MINIMAPS.get(player.getUUID());
    }

    private static String sanitizeForLog(@Nullable String value) {
        if (value == null) {
            return "";
        }
        StringBuilder result = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            result.append(Character.isISOControl(c) ? ' ' : c);
        }
        return result.toString();
    }

    @Override
    public boolean isActive() {
        return HorizonConfig.xaeroMapEnable || HorizonConfig.blockXaeromap || HorizonConfig.blockJourneyMap;
    }
}
