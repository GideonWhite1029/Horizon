package dev.gideonwhite1029.horizon;

import dev.gideonwhite1029.horizon.commands.GlobalConfigManager;
import dev.gideonwhite1029.horizon.commands.HorizonCommand;
import dev.gideonwhite1029.horizon.config.ConfigVerify;
import dev.gideonwhite1029.horizon.config.GlobalConfig;
import dev.gideonwhite1029.horizon.config.RemovedConfig;
import dev.gideonwhite1029.horizon.protocol.syncmatica.SyncmaticaProtocol;
import dev.gideonwhite1029.horizon.region.EnumRegionFileExtension;
import dev.gideonwhite1029.horizon.util.sentry.SentryManager;
import dev.gideonwhite1029.horizon.yggdrasil.HorizonMinecraftSessionService;
import io.papermc.paper.configuration.GlobalConfiguration;
import net.minecraft.server.MinecraftServer;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

public final class HorizonConfig {
    public static final List<String> CONFIG_HEADER = List.of(
            "This is the main configuration file for Horizon.",
            "",
            "Created by GideonWhite1029",
            "Boosty: https://boosty.to/gideonwhite1029"
    );
    public static final int CURRENT_CONFIG_VERSION = 7;

    private static File configFile;
    public static YamlConfiguration config;
    public static boolean createWorldSections = true;

    public static void init(final File file) {
        loadConfig(file);
        GlobalConfigManager.init();

        registerCommand("horizon", new HorizonCommand("horizon"));
    }

    /**
     * Reloads the configuration without re-registering the command.
     *
     * @param file the configuration file
     */
    public static void reload(final File file) {
        loadConfig(file);
        GlobalConfigManager.init();
    }

    private static void loadConfig(final File file) {
        HorizonConfig.configFile = file;
        config = new YamlConfiguration();
        config.options().setHeader(CONFIG_HEADER);
        config.options().copyDefaults(true);
        config.options().parseComments(true);

        if (!file.exists()) {
            try {
                if (!file.createNewFile()) {
                    throw new IOException("Can't create file: " + file);
                }
            } catch (final IOException ex) {
                Bukkit.getLogger().log(Level.SEVERE, "Failure to create horizon config", ex);
                throw new IllegalStateException("Failure to create horizon config", ex);
            }
        } else {
            try {
                config.load(file);
            } catch (final IOException | InvalidConfigurationException ex) {
                Bukkit.getLogger().log(Level.SEVERE, "Failure to load horizon config", ex);
                throw new IllegalStateException("Failure to load horizon config", ex);
            }
        }

        HorizonConfig.config.set("config-version", CURRENT_CONFIG_VERSION);
    }

    /**
     * Reads options needed before the server constructs world options and properties.
     * The full configuration is still loaded later by {@link #init(File)}.
     */
    public static void loadEarly(final File file) {
        if (file == null || !file.isFile()) {
            return;
        }
        try {
            final YamlConfiguration early = new YamlConfiguration();
            early.load(file);
            secureSeed = early.getBoolean("settings.features.secure-seed", secureSeed);
        } catch (IOException | InvalidConfigurationException ignored) {
            // Full initialization will report the problem with the server logger.
        }
    }

    public static void save() {
        try {
            config.save(HorizonConfig.configFile);
        } catch (final IOException ex) {
            Bukkit.getLogger().log(Level.SEVERE, "Unable to save horizon config", ex);
        }
    }

    public static void registerCommand(String name, Command command) {
        MinecraftServer.getServer().server.getCommandMap().register(name, "horizon", command);
        MinecraftServer.getServer().server.syncCommands();
    }

    public static void unregisterCommand(String name) {
        String normalizedName = name.toLowerCase(Locale.ENGLISH).trim();
        MinecraftServer.getServer().server.getCommandMap().getKnownCommands().remove(normalizedName);
        MinecraftServer.getServer().server.getCommandMap().getKnownCommands().remove("horizon:" + normalizedName);
        MinecraftServer.getServer().server.syncCommands();
    }

    @GlobalConfig(
        name = "no-chat-reports",
        category = {"features"},
        comment = {
            "Disables the Mojang chat reporting system.",
            "When enabled, players' chat messages are not forwarded to Mojang's servers for moderation.",
            "This prevents players from being able to report each other's messages.",
            "Recommended: true for private/community servers that handle moderation themselves."
        }
    )
    public static boolean noChatReports = true;

    @GlobalConfig(
        name = "vanilla-hopper",
        category = {"features"},
        comment = {
            "Use the vanilla hopper behavior instead of Paper's optimized implementation.",
            "Paper's hopper optimization reduces tick lag but can cause subtle differences",
            "in hopper timing compared to vanilla Minecraft.",
            "Enable this only if you rely on exact vanilla hopper mechanics (e.g. for farms)."
        }
    )
    public static boolean vanillaHopper = false;

    @GlobalConfig(
        name = "disable-books",
        category = {"features", "books"},
        comment = {
            "Prevents non-privileged players from editing books and quills.",
            "Books are a common target for duping exploits; disabling editing preemptively",
            "removes that attack surface. Players with the 'horizon.usebooks' permission",
            "are still allowed to edit books."
        }
    )
    public static boolean disableBooks = false;

    @GlobalConfig(
        name = "suffocation-optimization",
        category = {"optimization", "entities"},
        comment = {
            "Optimizes the suffocation check by only running the expensive in-wall test",
            "when the entity can actually take damage, and at most once per 10 ticks.",
            "This is visually indistinguishable from vanilla for players.",
            "Disable this if you rely on exact vanilla suffocation timing."
        }
    )
    public static boolean suffocationOptimization = true;

    @GlobalConfig(
        name = "disable-method-profiler",
        category = {"optimization"},
        comment = {
            "Disables Minecraft's method profiler when no profiling session is active.",
            "Removes profiler overhead from the main tick loop. Spark and other external",
            "profilers are unaffected."
        }
    )
    public static boolean disableMethodProfiler = true;

    @GlobalConfig(
        name = "allow-end-crystal-respawn",
        category = {"features", "end"},
        comment = {
            "Allows end crystals to respawn the ender dragon.",
            "On servers that expect end crystal fights in the end dimension, disabling this",
            "prevents the server from performing an expensive search whenever a player places",
            "an end crystal."
        }
    )
    public static boolean allowEndCrystalRespawn = true;

    @GlobalConfig(
        name = "max-loads-per-tick",
        category = {"optimization", "projectile"},
        verify = ConfigVerify.IntConfigVerify.class,
        comment = {
            "Maximum number of chunks that projectiles may synchronously load per tick.",
            "Once the limit is reached, projectiles stop loading new chunks for the rest of the tick.",
            "Set to 0 to prevent projectiles from synchronously loading chunks at all."
        }
    )
    public static int maxProjectileLoadsPerTick = 10;

    @GlobalConfig(
        name = "max-loads-per-projectile",
        category = {"optimization", "projectile"},
        verify = ConfigVerify.IntConfigVerify.class,
        comment = {
            "Maximum number of chunks a single projectile may synchronously load during its lifetime.",
            "Projectiles that exceed this limit are discarded."
        }
    )
    public static int maxProjectileLoadsPerProjectile = 10;

    @GlobalConfig(
        name = "spectator-dont-get-advancement",
        category = {"features"},
        comment = {
            "Prevents players in spectator mode from triggering advancements.",
            "By default, spectators can still complete advancement criteria when flying through the world.",
            "Enable this to make spectator mode truly passive with respect to progression."
        }
    )
    public static boolean spectatorDontGetAdvancement = false;

    @GlobalConfig(
        name = "use_virtual_thread_for_async_scheduler",
        category = {"utils"},
        comment = {
            "Use Java virtual threads for the Bukkit async scheduler.",
            "Virtual threads are lightweight and can improve throughput for I/O-heavy async tasks.",
            "Disable if you encounter compatibility issues with plugins using the async scheduler."
        }
    )
    public static boolean useVirtualThreadForAsyncScheduler = false;

    @GlobalConfig(
        name = "copper-bulb-1-gt-delay",
        category = {"features"},
        comment = {
            "Restores the 1-game-tick delay for copper bulbs, matching Java Edition behavior.",
            "In vanilla Minecraft (Java Edition), copper bulbs have an inherent 1gt delay when toggling.",
            "Paper removed this delay. Enable to restore parity with vanilla redstone behavior."
        }
    )
    public static boolean copperBulb1gt = false;

    @GlobalConfig(
        name = "crafter-1-gt-delay",
        category = {"features"},
        comment = {
            "Restores the 1-game-tick delay for crafters (auto-crafting blocks), matching Java Edition behavior.",
            "Paper removed this delay as an optimization. Enable to restore vanilla crafter timing,",
            "which is important for redstone contraptions that depend on exact crafter pulse timing."
        }
    )
    public static boolean crafter1gt = false;

    @GlobalConfig(
        name = "disable-packet-limit",
        category = {"features"},
        comment = {
            "Disables the incoming packet rate limit for players.",
            "By default, Paper kicks players that send too many packets per second.",
            "Enable this on servers with high-latency players or if plugins send many packets on behalf of clients.",
            "Warning: disabling this can make the server more vulnerable to packet-flood attacks."
        }
    )
    public static boolean disablePacketLimit = false;

    // @GlobalConfig(name = "fasterChunkSerialization", category = {"optimization"})
    // public static boolean fasterChunkSerialization = false;

    @RemovedConfig(name = "fasterChunkSerialization", category = {"optimization"})

    @GlobalConfig(
        name = "disableMovedWronglyThreshold",
        category = {"features"},
        comment = {
            "Disables the 'moved wrongly' player movement check.",
            "Vanilla and Paper reject player position updates that deviate too far from the server's expected position.",
            "Disabling this threshold can help on servers with rubberbanding issues or custom movement mechanics,",
            "but may allow some movement-based cheats to go undetected."
        }
    )
    public static boolean disableMovedWronglyThreshold = false;

    @GlobalConfig(
        name = "async-player-data-saving",
        category = {"optimization"},
        comment = {
            "Saves player data (inventory, location, stats) asynchronously on the I/O thread.",
            "This reduces main thread stalls caused by player data writes, especially with many players.",
            "Warning: if the server crashes mid-save there is a small risk of data loss.",
            "Recommended: true for servers with 50+ concurrent players."
        }
    )
    public static boolean asyncPlayerDataSaving = false;

    @GlobalConfig(
        name = "use_virtual_thread_for_chat_executor",
        category = {"utils"},
        comment = {
            "Use Java virtual threads for the chat message executor.",
            "The chat executor processes and dispatches player chat messages.",
            "Virtual threads reduce overhead per chat message under high chat volume."
        }
    )
    public static boolean useVirtualThreadForChatExecutor = false;

    @GlobalConfig(
        name = "secure-seed",
        category = {"features"},
        comment = {
            "Hides the world seed from players and clients.",
            "When enabled, the /seed command returns a fake random seed and seed-revealing exploits are blocked.",
            "Useful for servers where the world seed should remain secret (e.g. competitive or adventure maps)."
        }
    )
    public static boolean secureSeed = false;

    @RemovedConfig(name = "use_virtual_thread_for_user_authenticator", category = {"utils"})

    @GlobalConfig(
        name = "no-chunk-load",
        category = {"features", "elytra-aeronautics"},
        comment = {
            "Enables the Elytra Aeronautics feature that suppresses chunk loading while flying at high altitude.",
            "Players flying above the configured height threshold will stop causing new chunks to load,",
            "significantly reducing server load during long elytra flights.",
            "Use no-chunk-height and no-chunk-speed to fine-tune when cruise mode activates."
        }
    )
    public static boolean elytraAeronauticsNoChunk = false;

    @GlobalConfig(
        name = "no-chunk-height",
        category = {"features", "elytra-aeronautics"},
        verify = ConfigVerify.DoubleConfigVerify.class,
        comment = {
            "Minimum altitude (Y coordinate) at which Elytra Aeronautics cruise mode can activate.",
            "Players must be flying above this height for chunk loading suppression to apply.",
            "Default: 500.0. Set higher to limit the feature to very high-altitude flight only."
        }
    )
    public static double elytraAeronauticsNoChunkHeight = 500.0D;

    @GlobalConfig(
        name = "no-chunk-speed",
        category = {"features", "elytra-aeronautics"},
        verify = ConfigVerify.DoubleConfigVerify.class,
        comment = {
            "Minimum horizontal speed (blocks/tick) required for Elytra Aeronautics cruise mode to activate.",
            "Set to -1.0 to disable the speed check and rely solely on altitude.",
            "Setting a positive value ensures only fast-moving players suppress chunk loading."
        }
    )
    public static double elytraAeronauticsNoChunkSpeed = -1.0D;

    @GlobalConfig(
        name = "message",
        category = {"features", "elytra-aeronautics"},
        comment = {
            "Whether to send a chat message to the player when Elytra Aeronautics cruise mode starts or ends.",
            "The message text is configured via message-start and message-end."
        }
    )
    public static boolean elytraAeronauticsNoChunkMes = true;

    @GlobalConfig(
        name = "message-start",
        category = {"features", "elytra-aeronautics"},
        verify = ConfigVerify.StringConfigVerify.class,
        comment = {
            "Message shown to the player when they enter Elytra Aeronautics cruise mode.",
            "Cruise mode suppresses chunk loading for high-altitude, high-speed elytra flight.",
            "Requires the 'message' option to be true."
        }
    )
    public static String elytraAeronauticsNoChunkStartMes = "Flight enter cruise mode";

    @GlobalConfig(
        name = "message-end",
        category = {"features", "elytra-aeronautics"},
        verify = ConfigVerify.StringConfigVerify.class,
        comment = {
            "Message shown to the player when they exit Elytra Aeronautics cruise mode.",
            "Cruise mode ends when the player descends below the height threshold or slows down.",
            "Requires the 'message' option to be true."
        }
    )
    public static String elytraAeronauticsNoChunkEndMes = "Flight exit cruise mode";

    // Horizon start - region
    @GlobalConfig(
        name = "format",
        category = "region",
        lock = true,
        verify = RegionFormatVerify.class,
        comment = {
            "Region file format used to store world chunk data.",
            "MCA      - Standard Minecraft Anvil format (.mca). Compatible with all tools and editors.",
            "LINEAR   - Leaves Linear format (.linear). ZSTD/LZ4 bucket compression with periodic async flushing,",
            "           read/write locking and automatic idle-buffer unloading (typically 30-60% size reduction).",
            "BUFFERED - Leaf Buffered Linear v3 format (.b_linear). Append-only WAL master file with ZSTD compression,",
            "           LZ4 swap storage and XXHash32 per-chunk integrity checks; auto-compacts and migrates older formats.",
            "WARNING: Changing this value after world creation requires a full region file conversion.",
            "This setting is locked after the first server start."
        }
    )
    public static EnumRegionFileExtension regionFormat = EnumRegionFileExtension.MCA;

    private static class RegionFormatVerify extends ConfigVerify.EnumConfigVerify<EnumRegionFileExtension> {
        @Override
        public String check(EnumRegionFileExtension old, EnumRegionFileExtension value) {
            return value == null ? "Invalid region format: null" : null;
        }
    }

    @GlobalConfig(
        name = "compression-level",
        category = {"region", "linear"},
        lock = true,
        verify = LinearCompressVerify.class,
        comment = {
            "ZSTD compression level used when writing Linear region files.",
            "Valid range: 1 to 22. Higher values produce smaller files but require more CPU during writes.",
            "Level 1 (default) gives the best speed/size balance for real-time chunk saving.",
            "Levels 3-6 are a good compromise. Levels 15+ are very slow and only useful for archiving.",
            "This setting is locked after the first server start."
        }
    )
    public static int linearCompressionLevel = 1;

    private static class LinearCompressVerify extends ConfigVerify.IntConfigVerify {
        private static final int MIN_COMPRESSION_LEVEL = 1;
        private static final int MAX_COMPRESSION_LEVEL = 22;

        @Override
        public String check(Integer old, Integer value) {
            if (value == null || value < MIN_COMPRESSION_LEVEL || value > MAX_COMPRESSION_LEVEL) {
                return "Linear region compression level must be between " + MIN_COMPRESSION_LEVEL
                        + " and " + MAX_COMPRESSION_LEVEL + " (got " + value + ")";
            }
            return null;
        }
    }

    @GlobalConfig(
        name = "io-thread-count",
        category = {"region", "linear"},
        lock = true,
        verify = ConfigVerify.IntConfigVerify.class,
        comment = {
            "Number of worker threads in the Buffered Linear I/O thread pool.",
            "These threads perform the actual master-file syncs for Buffered Linear region files.",
            "Recommended: set to the number of physical disk spindles, or 2-4 for SSDs.",
            "Higher values improve throughput on fast storage but add overhead on HDDs.",
            "This setting is locked after the first server start."
        }
    )
    public static int linearIoThreadCount = 6;

    @GlobalConfig(
        name = "buffered-flush-delay-ms",
        category = {"region", "buffered"},
        lock = true,
        verify = ConfigVerify.IntConfigVerify.class,
        comment = {
            "Delay in milliseconds after a write before Buffered Linear flushes dirty buckets to the master file.",
            "Higher values batch more writes per WAL append and reduce I/O, at the cost of a larger crash window.",
            "Default: 3000ms. The swap file is transient and is rebuilt on next start.",
            "This setting is locked after the first server start."
        }
    )
    public static int bufferedFlushDelayMs = 3000;

    @GlobalConfig(
        name = "io-flush-delay-ms",
        category = {"region", "linear"},
        lock = true,
        verify = ConfigVerify.IntConfigVerify.class,
        comment = {
            "Interval in milliseconds between flush checks by the Linear region flusher.",
            "The flusher periodically scans all open region files and writes any pending dirty data to disk.",
            "Lower values reduce the window for data loss on crash but increase I/O activity.",
            "Default: 100ms. Increase to 500-1000ms on HDDs to batch writes more aggressively.",
            "This setting is locked after the first server start."
        }
    )
    public static int linearIoFlushDelayMs = 100;

    @GlobalConfig(
        name = "use-virtual-thread",
        category = {"region", "linear"},
        comment = {
            "Use virtual threads for the Linear region flush worker pool.",
            "When enabled, each flush task gets a lightweight virtual thread.",
            "Disable to use a fixed platform thread pool sized by flush-max-threads.",
            "Requires a server restart to take effect."
        }
    )
    public static boolean linearUseVirtualThread = true;

    @GlobalConfig(
        name = "flush-max-threads",
        category = {"region", "linear"},
        lock = true,
        verify = ConfigVerify.IntConfigVerify.class,
        comment = {
            "Maximum number of platform threads used concurrently to flush Linear region files.",
            "Ignored when use-virtual-thread is enabled.",
            "Values <= 0 are relative to the available processor count: e.g. -2 means (cpus - 2).",
            "Default: 6.",
            "This setting is locked after the first server start."
        }
    )
    public static int linearFlushThreads = 6;

    @GlobalConfig(
        name = "max-flush-per-run",
        category = {"region", "linear"},
        lock = true,
        verify = ConfigVerify.IntConfigVerify.class,
        comment = {
            "Maximum number of queued Linear region flush tasks dispatched per scheduler tick.",
            "Limits I/O bursts while still batching multiple dirty regions per run.",
            "Default: 256.",
            "This setting is locked after the first server start."
        }
    )
    public static int linearMaxFlushPerRun = 256;

    @GlobalConfig(
        name = "region-unload-idle-ms",
        category = {"region", "linear"},
        lock = true,
        verify = ConfigVerify.IntConfigVerify.class,
        comment = {
            "Unload an idle Linear region file's in-memory buffers after this many milliseconds without access.",
            "The buffers are flushed to disk before unloading; they are reloaded on the next access.",
            "Default: 600000ms (10 minutes). Set to <= 0 to keep buffers loaded forever.",
            "This setting is locked after the first server start."
        }
    )
    public static int linearRegionUnloadIdleMs = 600000;

    @GlobalConfig(
        name = "region-unload-check-interval-ms",
        category = {"region", "linear"},
        lock = true,
        verify = ConfigVerify.IntConfigVerify.class,
        comment = {
            "Interval in milliseconds between checks for idle Linear region files.",
            "Default: 30000ms (30 seconds).",
            "This setting is locked after the first server start."
        }
    )
    public static int linearRegionUnloadCheckIntervalMs = 30000;

    public static int getLinearFlushThreads() {
        int configured = linearFlushThreads <= 0
                ? Runtime.getRuntime().availableProcessors() + linearFlushThreads
                : linearFlushThreads;
        return Math.max(configured, 1);
    }
    // Horizon end - region

    @GlobalConfig(
        name = "configurable-mc-67",
        category = {"optimization"},
        comment = {
            "Fix for MC-67: allow entities riding a vehicle (passengers) to use portals.",
            "In vanilla Minecraft, entities with passengers cannot use Nether/End portals.",
            "Enabling this (default: true) restores the ability for vehicles with passengers to teleport.",
            "Disable to enforce the vanilla restriction."
        }
    )
    public static boolean allowEntityPortalWithPassenger = true;

    @GlobalConfig(
        name = "horizon-packet-event",
        category = {"features"},
        comment = {
            "Enables the Horizon custom packet event API.",
            "When enabled, plugins can listen to raw incoming and outgoing packets via Horizon's API.",
            "Disable if no plugins use this API to avoid the minor overhead of firing packet events."
        }
    )
    public static boolean horizonPacketEvent = false;

    // Horizon start - protocols

    // AppleSkin
    @GlobalConfig(
        name = "appleskin-enable",
        category = {"protocols", "appleskin"},
        comment = {
            "Enable server-side support for the AppleSkin mod protocol.",
            "AppleSkin shows accurate hunger, saturation and exhaustion values in the HUD.",
            "When enabled, the server periodically sends food data to clients with the mod installed.",
            "Clients without the mod are unaffected."
        }
    )
    public static boolean appleskinEnable = false;

    @GlobalConfig(
        name = "sync-tick-interval",
        category = {"protocols", "appleskin"},
        verify = ConfigVerify.IntConfigVerify.class,
        comment = {
            "How often (in server ticks) the server sends food stats to AppleSkin clients.",
            "Default: 20 ticks (1 second). Lower values give clients more real-time data",
            "but increase network traffic. Values below 5 are not recommended."
        }
    )
    public static int syncTickInterval = 20;

    // Jade
    // @GlobalConfig(name = "jade-enable", category = {"protocols", "jade"})
    // public static boolean jadeEnable = false;

    @RemovedConfig(name = "jade-enable", category = {"protocols", "jade"})

    // REI
    @GlobalConfig(
        name = "rei-enable",
        category = {"protocols", "rei"},
        comment = {
            "Enable server-side support for the REI (Roughly Enough Items) mod protocol.",
            "REI is a client-side recipe viewer. This option enables protocol-level communication",
            "between the server and REI clients, allowing features like server-side recipe filtering.",
            "Clients without REI are unaffected."
        }
    )
    public static boolean reiEnable = false;

    @GlobalConfig(
        name = "maps-block-message",
        category = {"protocols"},
        verify = ConfigVerify.StringConfigVerify.class,
        comment = {
            "Message sent to players when their minimap mod is blocked by the server.",
            "Applies to mods blocked via xaeromap-block-enable or journeymap-block-enable.",
            "Supports plain text. The message is sent as a chat message to the player."
        }
    )
    public static String blockMinimapsMessage = "On the server banned these mods (Xaero's Minimap/Xaero's World Map/JourneyMap)!";

    // XaeroMap
    @GlobalConfig(
        name = "xaeromap-enable",
        category = {"protocols", "xaeromap"},
        comment = {
            "Enable server-side support for the Xaero's World Map and Xaero's Minimap protocol.",
            "When enabled, the server sends a unique server identifier to Xaero's clients so they",
            "can maintain separate map data per server (avoiding map data mix-ups on reconnect).",
            "Clients without Xaero's mods are unaffected."
        }
    )
    public static boolean xaeroMapEnable = false;

    @GlobalConfig(
        name = "xaeromap-block-enable",
        category = {"protocols", "xaeromap"},
        comment = {
            "Block players using Xaero's Minimap or Xaero's World Map from connecting.",
            "When enabled, clients running these mods will be disconnected with the maps-block-message.",
            "Use if your server prohibits minimap usage for fairness (e.g. PvP servers)."
        }
    )
    public static boolean blockXaeromap = false;

    @GlobalConfig(
        name = "xaero-map-server-id",
        category = {"protocols", "xaeromap"},
        verify = ConfigVerify.IntConfigVerify.class,
        comment = {
            "A unique integer identifier sent to Xaero's mod clients to distinguish this server.",
            "Xaero's mods use this ID to separate map data across different servers.",
            "Default: randomly generated at first startup. Change only if you need a stable, predictable ID.",
            "Requires xaeromap-enable to be true."
        }
    )
    public static int xaeroMapServerID = ThreadLocalRandom.current().nextInt();

    // JourneyMap
    @GlobalConfig(
        name = "journeymap-block-enable",
        category = {"protocols", "journeymap"},
        comment = {
            "Block players using the JourneyMap minimap mod from connecting.",
            "When enabled, clients running JourneyMap will be disconnected with the maps-block-message.",
            "Use if your server prohibits minimap usage for fairness (e.g. PvP servers)."
        }
    )
    public static boolean blockJourneyMap = false;

    // Carpet
    @GlobalConfig(
        name = "carpet-enable",
        category = {"protocols", "carpet"},
        comment = {
            "Enable server-side support for the Carpet mod protocol.",
            "Carpet is a technical Minecraft mod providing debugging tools, tweaks and automation features.",
            "Enabling this allows Carpet clients to communicate with the server using the Carpet protocol.",
            "Clients without Carpet are unaffected."
        }
    )
    public static boolean carpetEnable = false;

    // Syncmatica
    @GlobalConfig(
        name = "syncmatica-enable",
        category = {"protocols", "syncmatica"},
        verify = SyncmaticaVerify.class,
        comment = {
            "Enable the Syncmatica protocol for sharing Litematica schematics between players.",
            "Syncmatica allows players to upload, download and manage shared schematics on the server.",
            "Requires clients to have the Syncmatica mod installed. Clients without it are unaffected.",
            "Enable quota and quota-limit to restrict schematic file sizes."
        }
    )
    public static boolean syncmaticaProtocol = false;

    @GlobalConfig(
        name = "quota",
        category = {"protocols", "syncmatica"},
        comment = {
            "Enable per-player storage quotas for Syncmatica schematic uploads.",
            "When enabled, each player is limited to quota-limit bytes of schematic storage.",
            "Requires syncmatica-enable to be true."
        }
    )
    public static boolean syncmaticaQuota = false;

    @GlobalConfig(
        name = "quota-limit",
        category = {"protocols", "syncmatica"},
        verify = ConfigVerify.IntConfigVerify.class,
        comment = {
            "Maximum number of bytes a single player can upload via Syncmatica.",
            "Default: 40000000 (40 MB). Adjust based on available disk space and player trust.",
            "Requires syncmatica-enable and quota to both be true."
        }
    )
    public static int syncmaticaQuotaLimit = 40000000;

    public static class SyncmaticaVerify extends ConfigVerify.BooleanConfigVerify {
        @Override
        public void runAfterLoader(Boolean value) {
            if (Boolean.TRUE.equals(value)) {
                SyncmaticaProtocol.init(true);
            }
        }
    }
    // Horizon end - protocols

    @GlobalConfig(
        name = "extra-yggdrasil-service-enable",
        category = {"features", "yggdrasil"},
        verify = ExtraYggdrasilServiceVerify.class,
        comment = {
            "Enable support for additional (non-Mojang) Yggdrasil authentication services.",
            "This allows players authenticated via authlib-injector or alternative login providers to join.",
            "WARNING: This is an unofficial feature. Enabling it may introduce data security risks.",
            "Always review the authentication URLs listed in 'urls' before enabling.",
            "Automatically forces username validation to be enabled when active."
        }
    )
    public static boolean extraYggdrasilService = false;

    public static class ExtraYggdrasilServiceVerify extends ConfigVerify.BooleanConfigVerify {
        @Override
        public void runAfterLoader(Boolean value) {
            if (Boolean.TRUE.equals(value)) {
                HorizonLogger.LOGGER.warning("extra-yggdrasil-service is an unofficial support. Enabling it may cause data security problems!");
                GlobalConfiguration.get().unsupportedSettings.performUsernameValidation = true; // always check username
            }
        }
    }

    @GlobalConfig(
        name = "login-protect",
        category = {"features", "yggdrasil"},
        comment = {
            "Enables a login protection mechanism for players authenticated via extra Yggdrasil services.",
            "Prevents account takeover by requiring re-authentication on suspicious logins.",
            "Only meaningful when extra-yggdrasil-service-enable is true."
        }
    )
    public static boolean loginProtect = false;

    @GlobalConfig(
        name = "urls",
        category = {"features", "yggdrasil"},
        lock = true,
        verify = ExtraYggdrasilUrlsValidator.class,
        comment = {
            "List of authlib-injector-compatible Yggdrasil authentication service URLs.",
            "Players will be authenticated against these services in addition to (or instead of) Mojang.",
            "Each entry must be a valid HTTPS URL pointing to an authlib-injector Yggdrasil endpoint.",
            "Example: https://auth.example.com/",
            "Requires extra-yggdrasil-service-enable to be true.",
            "This setting is locked after the first server start."
        }
    )
    public static List<String> serviceList = List.of("https://url.with.authlib-injector-yggdrasil");

    public static class ExtraYggdrasilUrlsValidator extends ConfigVerify.ListConfigVerify {
        @Override
        public String check(List<?> old, List<?> value) {
            if (value == null) {
                return "Yggdrasil service URL list cannot be null";
            }
            for (Object entry : value) {
                if (!(entry instanceof String url)) {
                    return "Yggdrasil service URLs must be non-empty strings";
                }
                if (url.isBlank()) {
                    return "Yggdrasil service URLs must be non-empty strings";
                }
                try {
                    URI uri = new URI(url.trim());
                    if (!"https".equalsIgnoreCase(uri.getScheme())
                            || uri.getHost() == null || uri.getHost().isBlank()) {
                        return "Yggdrasil service URL must be a valid HTTPS URL: " + url;
                    }
                } catch (URISyntaxException e) {
                    return "Invalid Yggdrasil service URL: " + url;
                }
            }
            return null;
        }

        @Override
        public void runAfterLoader(List<?> value) {
            List<String> urls = new ArrayList<>();
            if (value != null) {
                for (Object entry : value) {
                    if (entry instanceof String url && !url.isBlank()) {
                        urls.add(url.trim());
                    }
                }
            }
            HorizonMinecraftSessionService.initExtraYggdrasilList(List.copyOf(urls));
        }
    }

    @GlobalConfig(
        name = "sentry-dsn",
        category = {"features", "sentry"},
        verify = SentryDsnVerify.class,
        comment = {
            "Sentry Data Source Name (DSN) for automatic error reporting.",
            "When set, uncaught exceptions and warnings from the server are sent to your Sentry project.",
            "Leave empty to disable Sentry integration.",
            "You can also set the SENTRY_DSN environment variable, which takes priority over this value.",
            "Obtain a DSN from your Sentry project settings at sentry.io or your self-hosted instance."
        }
    )
    public static String sentryDsn = "";

    @GlobalConfig(
        name = "sentry-only-log-thrown",
        category = {"features", "sentry"},
        comment = {
            "Only send events to Sentry that include a thrown exception (stack trace).",
            "When false (default), all WARN-level log messages are forwarded to Sentry.",
            "Enable this to reduce noise in Sentry and focus on actionable errors only."
        }
    )
    public static boolean onlyLogThrown = false;

    public static class SentryDsnVerify extends ConfigVerify.StringConfigVerify {
        @Override
        public void runAfterLoader(String value) {
            String sentryEnvironment = System.getenv("SENTRY_DSN");
            String finalDsn = sentryEnvironment != null && !sentryEnvironment.isBlank()
                    ? sentryEnvironment
                    : value;
            sentryDsn = finalDsn;
            if (finalDsn != null && !finalDsn.isBlank()) {
                try {
                    SentryManager.init(org.apache.logging.log4j.Level.WARN);
                    HorizonLogger.LOGGER.info("Sentry initialized with DSN");
                } catch (RuntimeException ex) {
                    HorizonLogger.LOGGER.warning("Failed to initialize Sentry", ex);
                }
            } else {
                HorizonLogger.LOGGER.info("Sentry disabled (no DSN provided)");
            }
        }
    }

    @GlobalConfig(
        name = "enable",
        category = {"security", "obfuscation-detection"},
        comment = {
            "Enable the obfuscation detection system for loaded plugins.",
            "When enabled, Horizon analyzes plugin JAR files at load time and flags those",
            "that show signs of code obfuscation (suspicious class names, encrypted strings, anti-debug, etc.).",
            "Suspicious plugins are logged as warnings. Thresholds below control sensitivity.",
            "Set auto-disable-suspicious-plugins to block detected plugins instead of only warning."
        }
    )
    public static boolean obfuscationDetectionEnabled = true;

    @GlobalConfig(
        name = "auto-disable-suspicious-plugins",
        category = {"security", "obfuscation-detection"},
        comment = {
            "Automatically block suspicious/obfuscated plugins detected at load time.",
            "When enabled, a plugin that triggers detection is not initialized and is reported as invalid.",
            "Disabled by default to avoid breaking legitimate protected or obfuscated plugins; check warnings first."
        }
    )
    public static boolean obfuscationAutoDisable = false;

    @GlobalConfig(
        name = "score-threshold",
        category = {"security", "obfuscation-detection"},
        verify = ScoreVerify.class,
        comment = {
            "Minimum weighted obfuscation confidence score required to flag a plugin.",
            "Range: 0.0 to 100.0. Lower = more sensitive. Default: 35.0.",
            "Signals are weighted and combined: class/member renaming, encoded strings,",
            "anti-analysis APIs, control-flow/arithmetic obfuscation, crypto usage and JAR anomalies.",
            "A single weak signal is normally not enough; two correlated signals or a strong anomaly can flag a plugin."
        }
    )
    public static double obfuscationScoreThreshold = 35.0;

    @GlobalConfig(
        name = "suspicious-name-threshold",
        category = {"security", "obfuscation-detection"},
        verify = ThresholdVerify.class,
        comment = {
            "Fraction of class names that must look 'suspicious' (short, sequential, random-looking or in single-letter packages).",
            "Range: 0.0 to 1.0. Lower = more sensitive. Default: 0.30 (30% of classes).",
            "Suspicious names are typically single letters, numbered sequences or short random strings used by obfuscators."
        }
    )
    public static double suspiciousNameThreshold = 0.30;

    @GlobalConfig(
        name = "short-name-threshold",
        category = {"security", "obfuscation-detection"},
        verify = ThresholdVerify.class,
        comment = {
            "Fraction of class names that are very short (1-2 characters) to trigger a warning.",
            "Range: 0.0 to 1.0. Default: 0.20 (20% of classes).",
            "A high proportion of very short class names is a strong indicator of name obfuscation."
        }
    )
    public static double shortNameThreshold = 0.20;

    @GlobalConfig(
        name = "advanced-obfuscation-threshold",
        category = {"security", "obfuscation-detection"},
        verify = ThresholdVerify.class,
        comment = {
            "Fraction of classes with advanced naming anomalies (confusable/homoglyph names, non-ASCII names, sequential names).",
            "Range: 0.0 to 1.0. Default: 0.10 (10% of classes).",
            "Lower this value to catch more sophisticated name obfuscation at the cost of more false positives."
        }
    )
    public static double advancedObfuscationThreshold = 0.10;

    @GlobalConfig(
        name = "encrypted-string-threshold",
        category = {"security", "obfuscation-detection"},
        verify = ThresholdVerify.class,
        comment = {
            "Fraction of encoded/encrypted string constants, string-decryption routines or large obfuscated initializers.",
            "Range: 0.0 to 1.0. Default: 0.15 (15% of strings or classes).",
            "String encryption is commonly used to hide malicious URLs, commands, or payloads."
        }
    )
    public static double encryptedStringThreshold = 0.15;

    @GlobalConfig(
        name = "anti-debug-threshold",
        category = {"security", "obfuscation-detection"},
        verify = ThresholdVerify.class,
        comment = {
            "Fraction of classes containing anti-debugging or anti-analysis techniques.",
            "Range: 0.0 to 1.0. Default: 0.05 (5% of classes).",
            "Anti-debug code (JVM agent detection, timing checks) is rare in legitimate plugins",
            "and is a strong indicator of malicious intent. Keep this threshold low."
        }
    )
    public static double antiDebugThreshold = 0.05;

    @GlobalConfig(
        name = "access-obfuscation-threshold",
        category = {"security", "obfuscation-detection"},
        verify = ThresholdVerify.class,
        comment = {
            "Fraction of classes with an unusually high share of synthetic/bridge members.",
            "Range: 0.0 to 1.0. Default: 0.25 (25% of classes).",
            "Obfuscators often apply synthetic flags to normal fields/methods to confuse decompilers;",
            "compiler-generated lambda/accessor names are ignored to avoid false positives."
        }
    )
    public static double accessObfuscationThreshold = 0.25;

    @GlobalConfig(
        name = "arithmetic-obfuscation-threshold",
        category = {"security", "obfuscation-detection"},
        verify = ThresholdVerify.class,
        comment = {
            "Fraction of methods containing arithmetic obfuscation (constants replaced with complex expressions).",
            "Range: 0.0 to 1.0. Default: 0.20 (20% of methods).",
            "Arithmetic obfuscation replaces simple values like '1' with chains of XOR/shift operations."
        }
    )
    public static double arithmeticObfuscationThreshold = 0.20;

    @GlobalConfig(
        name = "crypto-usage-threshold",
        category = {"security", "obfuscation-detection"},
        verify = ThresholdVerify.class,
        comment = {
            "Fraction of classes referencing high-risk cryptographic APIs (javax.crypto, key generation).",
            "Range: 0.0 to 1.0. Default: 0.10 (10% of classes).",
            "Plain MessageDigest hashing and Base64 codecs are not counted; Cipher/SecretKeySpec usage",
            "combined with encrypted strings can indicate payload decryption or C2 communication."
        }
    )
    public static double cryptoUsageThreshold = 0.10;

    @GlobalConfig(
        name = "member-name-threshold",
        category = {"security", "obfuscation-detection"},
        verify = ThresholdVerify.class,
        comment = {
            "Fraction of non-compiler-generated method names that are very short (1-2 characters).",
            "Range: 0.0 to 1.0. Default: 0.35 (35% of methods).",
            "Method renaming is a strong obfuscation indicator; constructors, lambdas and Kotlin default helpers are ignored."
        }
    )
    public static double memberNameThreshold = 0.35;

    @GlobalConfig(
        name = "control-flow-threshold",
        category = {"security", "obfuscation-detection"},
        verify = ThresholdVerify.class,
        comment = {
            "Fraction of classes containing methods with suspiciously dense jump/goto control flow.",
            "Range: 0.0 to 1.0. Default: 0.30 (30% of classes).",
            "Opaque predicates and flattened control flow often produce many jumps and gotos in small methods."
        }
    )
    public static double controlFlowThreshold = 0.30;

    @GlobalConfig(
        name = "small-plugin-short-name-threshold",
        category = {"security", "obfuscation-detection"},
        verify = ThresholdVerify.class,
        comment = {
            "Short-name threshold applied specifically to small plugins (below minimum-classes-for-large-plugin).",
            "Range: 0.0 to 1.0. Default: 0.40 (40% of class names).",
            "Small plugins naturally have fewer classes, so a higher threshold prevents false positives",
            "on tiny plugins with a few short utility class names."
        }
    )
    public static double smallPluginShortNameThreshold = 0.40;

    @GlobalConfig(
        name = "minimum-classes-for-large-plugin",
        category = {"security", "obfuscation-detection"},
        verify = ConfigVerify.IntConfigVerify.class,
        comment = {
            "Minimum number of classes in a JAR for it to be treated as a 'large' plugin.",
            "Default: 10. Plugins with fewer classes use the small-plugin-short-name-threshold,",
            "while plugins with this many classes or more use the standard suspicious-name-threshold.",
            "Adjust if you load many tiny utility plugins that trigger false positives."
        }
    )
    public static int minimumClassesForLargePlugin = 10;

    public static class ThresholdVerify extends ConfigVerify.DoubleConfigVerify {
        private static final double MIN_THRESHOLD = 0.0;
        private static final double MAX_THRESHOLD = 1.0;

        @Override
        public String check(Double old, Double value) {
            String baseCheck = super.check(old, value);
            if (baseCheck != null) {
                return baseCheck;
            }
            if (value < MIN_THRESHOLD || value > MAX_THRESHOLD) {
                return "Obfuscation detection threshold must be between " + MIN_THRESHOLD
                        + " and " + MAX_THRESHOLD + " (got " + value + ")";
            }
            return null;
        }
    }

    public static class ScoreVerify extends ConfigVerify.DoubleConfigVerify {
        private static final double MIN_SCORE = 0.0;
        private static final double MAX_SCORE = 100.0;

        @Override
        public String check(Double old, Double value) {
            String baseCheck = super.check(old, value);
            if (baseCheck != null) {
                return baseCheck;
            }
            if (value < MIN_SCORE || value > MAX_SCORE) {
                return "Obfuscation score threshold must be between " + MIN_SCORE
                        + " and " + MAX_SCORE + " (got " + value + ")";
            }
            return null;
        }
    }

}
