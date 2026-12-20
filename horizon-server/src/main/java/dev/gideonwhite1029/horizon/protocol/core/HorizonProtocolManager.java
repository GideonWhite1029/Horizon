package dev.gideonwhite1029.horizon.protocol.core;

import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.protocol.core.invoker.BytebufReceiverInvokerHolder;
import dev.gideonwhite1029.horizon.protocol.core.invoker.EmptyInvokerHolder;
import dev.gideonwhite1029.horizon.protocol.core.invoker.InitInvokerHolder;
import dev.gideonwhite1029.horizon.protocol.core.invoker.MinecraftRegisterInvokerHolder;
import dev.gideonwhite1029.horizon.protocol.core.invoker.PayloadReceiverInvokerHolder;
import dev.gideonwhite1029.horizon.protocol.core.invoker.PlayerInvokerHolder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.JarURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Discovers protocol and payload classes in the protocol package, validates
 * their annotations, and dispatches lifecycle events and packets to them.
 */
public final class HorizonProtocolManager {

    private static final HorizonLogger LOGGER = HorizonLogger.LOGGER;
    private static final String PROTOCOL_PACKAGE = "dev.gideonwhite1029.horizon.protocol";

    private static final Map<Class<? extends HorizonCustomPayload>, PayloadReceiverInvokerHolder> PAYLOAD_RECEIVERS = new ConcurrentHashMap<>();
    private static final Map<Class<? extends HorizonCustomPayload>, Identifier> IDS = new ConcurrentHashMap<>();
    private static final Map<Class<? extends HorizonCustomPayload>, StreamCodec<? super RegistryFriendlyByteBuf, HorizonCustomPayload>> CODECS = new ConcurrentHashMap<>();
    private static final Map<Identifier, StreamCodec<? super RegistryFriendlyByteBuf, HorizonCustomPayload>> ID2CODEC = new ConcurrentHashMap<>();

    private static final Map<String, BytebufReceiverInvokerHolder> STRICT_BYTEBUF_RECEIVERS = new ConcurrentHashMap<>();
    private static final Map<String, BytebufReceiverInvokerHolder> NAMESPACED_BYTEBUF_RECEIVERS = new ConcurrentHashMap<>();
    private static final List<BytebufReceiverInvokerHolder> GENERIC_BYTEBUF_RECEIVERS = new CopyOnWriteArrayList<>();

    private static final Map<MinecraftRegisterKey, MinecraftRegisterInvokerHolder> STRICT_MINECRAFT_REGISTER = new ConcurrentHashMap<>();
    private static final Map<MinecraftRegisterKey, MinecraftRegisterInvokerHolder> NAMESPACED_MINECRAFT_REGISTER = new ConcurrentHashMap<>();
    private static final List<MinecraftRegisterInvokerHolder> WILD_MINECRAFT_REGISTER = new CopyOnWriteArrayList<>();

    private static final List<EmptyInvokerHolder<ProtocolHandler.Ticker>> TICKERS = new CopyOnWriteArrayList<>();
    private static final Set<String> WARNED_INVALID_TICKERS = ConcurrentHashMap.newKeySet();

    private static final List<PlayerInvokerHolder<ProtocolHandler.PlayerJoin>> PLAYER_JOIN = new CopyOnWriteArrayList<>();
    private static final List<PlayerInvokerHolder<ProtocolHandler.PlayerLeave>> PLAYER_LEAVE = new CopyOnWriteArrayList<>();
    private static final List<EmptyInvokerHolder<ProtocolHandler.ReloadServer>> RELOAD_SERVER = new CopyOnWriteArrayList<>();
    private static final List<EmptyInvokerHolder<ProtocolHandler.ReloadDataPack>> RELOAD_DATAPACK = new CopyOnWriteArrayList<>();

    private static boolean initialized;

    private HorizonProtocolManager() {
    }

    private record MinecraftRegisterKey(String channel, ProtocolHandler.Stage stage) {
    }

    public static synchronized void init() {
        if (initialized) {
            return;
        }
        resetRegistries();
        for (Class<?> clazz : getClasses(PROTOCOL_PACKAGE)) {
            if (HorizonCustomPayload.class.isAssignableFrom(clazz) && !clazz.equals(HorizonCustomPayload.class)) {
                registerPayloadClass(clazz);
                continue;
            }

            final HorizonProtocol.Register register = clazz.getAnnotation(HorizonProtocol.Register.class);
            if (register == null) {
                continue;
            }
            HorizonProtocol protocol = instantiateProtocol(clazz);
            if (protocol == null) {
                continue;
            }
            registerProtocolHandlers(protocol, clazz, register);
        }
        validatePayloadRegistrations();
        initialized = true;
    }

    private static void resetRegistries() {
        PAYLOAD_RECEIVERS.clear();
        IDS.clear();
        CODECS.clear();
        ID2CODEC.clear();
        STRICT_BYTEBUF_RECEIVERS.clear();
        NAMESPACED_BYTEBUF_RECEIVERS.clear();
        GENERIC_BYTEBUF_RECEIVERS.clear();
        STRICT_MINECRAFT_REGISTER.clear();
        NAMESPACED_MINECRAFT_REGISTER.clear();
        WILD_MINECRAFT_REGISTER.clear();
        TICKERS.clear();
        WARNED_INVALID_TICKERS.clear();
        PLAYER_JOIN.clear();
        PLAYER_LEAVE.clear();
        RELOAD_SERVER.clear();
        RELOAD_DATAPACK.clear();
    }

    @SuppressWarnings("unchecked")
    private static void registerPayloadClass(Class<?> clazz) {
        Class<? extends HorizonCustomPayload> payloadClass = (Class<? extends HorizonCustomPayload>) clazz;
        Identifier payloadId = null;
        StreamCodec<? super RegistryFriendlyByteBuf, HorizonCustomPayload> payloadCodec = null;

        for (Field field : clazz.getDeclaredFields()) {
            boolean hasId = field.isAnnotationPresent(HorizonCustomPayload.ID.class);
            boolean hasCodec = field.isAnnotationPresent(HorizonCustomPayload.Codec.class);
            if (!hasId && !hasCodec) {
                continue;
            }
            String fieldName = memberName(clazz, field.getName());
            if (!Modifier.isStatic(field.getModifiers())) {
                throw new IllegalArgumentException("@ID/@Codec field must be static: " + fieldName);
            }
            field.setAccessible(true);
            try {
                if (hasId) {
                    if (payloadId != null) {
                        throw new IllegalArgumentException("Multiple @ID fields in " + clazz.getName());
                    }
                    if (!Identifier.class.isAssignableFrom(field.getType())) {
                        throw new IllegalArgumentException("@ID field must be an Identifier: " + fieldName);
                    }
                    Object value = field.get(null);
                    if (!(value instanceof Identifier identifier)) {
                        throw new IllegalArgumentException("@ID field must be a non-null Identifier: " + fieldName);
                    }
                    payloadId = identifier;
                }
                if (hasCodec) {
                    if (payloadCodec != null) {
                        throw new IllegalArgumentException("Multiple @Codec fields in " + clazz.getName());
                    }
                    if (!StreamCodec.class.isAssignableFrom(field.getType())) {
                        throw new IllegalArgumentException("@Codec field must be a StreamCodec: " + fieldName);
                    }
                    Object value = field.get(null);
                    if (!(value instanceof StreamCodec<?, ?> codec)) {
                        throw new IllegalArgumentException("@Codec field must be a non-null StreamCodec: " + fieldName);
                    }
                    payloadCodec = (StreamCodec<? super RegistryFriendlyByteBuf, HorizonCustomPayload>) codec;
                }
            } catch (IllegalAccessException e) {
                throw new IllegalArgumentException("Cannot read payload metadata field " + fieldName, e);
            }
        }

        if (payloadId == null && payloadCodec == null) {
            // Some payload implementations are local-only and never registered on the wire.
            return;
        }
        if (payloadId == null) {
            throw new IllegalArgumentException("Payload " + clazz.getName() + " has a @Codec field but is missing an @ID field");
        }
        if (payloadCodec == null) {
            throw new IllegalArgumentException("Payload " + clazz.getName() + " has an @ID field but is missing a @Codec field");
        }
        if (ID2CODEC.containsKey(payloadId)) {
            throw new IllegalArgumentException("Duplicate payload id " + payloadId + " in " + clazz.getName());
        }
        IDS.put(payloadClass, payloadId);
        CODECS.put(payloadClass, payloadCodec);
        ID2CODEC.put(payloadId, payloadCodec);
    }

    private static void validatePayloadRegistrations() {
        for (Class<? extends HorizonCustomPayload> payloadClass : PAYLOAD_RECEIVERS.keySet()) {
            if (!IDS.containsKey(payloadClass) || !CODECS.containsKey(payloadClass)) {
                throw new IllegalArgumentException("Payload receiver " + payloadClass.getName()
                        + " does not reference a payload with @ID/@Codec metadata");
            }
        }
    }

    private static HorizonProtocol instantiateProtocol(Class<?> clazz) {
        try {
            Constructor<?> constructor = clazz.getDeclaredConstructor();
            constructor.setAccessible(true);
            return (HorizonProtocol) constructor.newInstance();
        } catch (Exception e) {
            LOGGER.severe("Failed to load protocol class " + clazz.getName(), e);
            return null;
        } catch (LinkageError e) {
            LOGGER.severe("Failed to load protocol class " + clazz.getName() + ": " + e);
            return null;
        }
    }

    private static void registerProtocolHandlers(HorizonProtocol protocol, Class<?> clazz, HorizonProtocol.Register register) {
        for (final Method method : clazz.getDeclaredMethods()) {
            if (method.isBridge() || method.isSynthetic()) {
                continue;
            }
            method.setAccessible(true);
            try {
                registerHandlerMethod(protocol, clazz, register, method);
            } catch (RuntimeException exception) {
                LOGGER.severe("Failed to register handler method " + method.getName() + " in " + clazz.getName(), exception);
            }
        }
    }

    private static void registerHandlerMethod(HorizonProtocol protocol, Class<?> clazz, HorizonProtocol.Register register, Method method) {
        final ProtocolHandler.Init init = method.getAnnotation(ProtocolHandler.Init.class);
        if (init != null) {
            invokeInitMethod(protocol, clazz, method, init);
            return;
        }

        final ProtocolHandler.PayloadReceiver payloadReceiver = method.getAnnotation(ProtocolHandler.PayloadReceiver.class);
        if (payloadReceiver != null) {
            PayloadReceiverInvokerHolder holder = new PayloadReceiverInvokerHolder(protocol, method, payloadReceiver);
            if (PAYLOAD_RECEIVERS.putIfAbsent(payloadReceiver.payload(), holder) != null) {
                throw new IllegalArgumentException("Duplicate payload receiver for " + payloadReceiver.payload().getName());
            }
            return;
        }

        final ProtocolHandler.BytebufReceiver bytebufReceiver = method.getAnnotation(ProtocolHandler.BytebufReceiver.class);
        if (bytebufReceiver != null) {
            registerBytebufReceiver(protocol, method, bytebufReceiver, register.namespace());
            return;
        }

        final ProtocolHandler.Ticker ticker = method.getAnnotation(ProtocolHandler.Ticker.class);
        if (ticker != null) {
            TICKERS.add(new EmptyInvokerHolder<>(protocol, method, ticker));
            return;
        }

        final ProtocolHandler.PlayerJoin playerJoin = method.getAnnotation(ProtocolHandler.PlayerJoin.class);
        if (playerJoin != null) {
            PLAYER_JOIN.add(new PlayerInvokerHolder<>(protocol, method, playerJoin));
            return;
        }

        final ProtocolHandler.PlayerLeave playerLeave = method.getAnnotation(ProtocolHandler.PlayerLeave.class);
        if (playerLeave != null) {
            PLAYER_LEAVE.add(new PlayerInvokerHolder<>(protocol, method, playerLeave));
            return;
        }

        final ProtocolHandler.ReloadServer reloadServer = method.getAnnotation(ProtocolHandler.ReloadServer.class);
        if (reloadServer != null) {
            RELOAD_SERVER.add(new EmptyInvokerHolder<>(protocol, method, reloadServer));
            return;
        }

        final ProtocolHandler.ReloadDataPack reloadDataPack = method.getAnnotation(ProtocolHandler.ReloadDataPack.class);
        if (reloadDataPack != null) {
            RELOAD_DATAPACK.add(new EmptyInvokerHolder<>(protocol, method, reloadDataPack));
            return;
        }

        final ProtocolHandler.MinecraftRegister minecraftRegister = method.getAnnotation(ProtocolHandler.MinecraftRegister.class);
        if (minecraftRegister != null) {
            registerMinecraftRegisterReceiver(protocol, method, minecraftRegister, register.namespace());
        }
    }

    private static void invokeInitMethod(HorizonProtocol protocol, Class<?> clazz, Method method, ProtocolHandler.Init init) {
        InitInvokerHolder holder = new InitInvokerHolder(protocol, method, init);
        try {
            holder.invoke();
        } catch (RuntimeException exception) {
            LOGGER.severe("Failed to invoke init method " + method.getName() + " in " + clazz.getName(), exception);
        }
    }

    private static void registerBytebufReceiver(
            HorizonProtocol protocol,
            Method method,
            ProtocolHandler.BytebufReceiver annotation,
            String namespace
    ) {
        String key = annotation.key();
        BytebufReceiverInvokerHolder holder = new BytebufReceiverInvokerHolder(protocol, method, annotation);
        if (annotation.onlyNamespace()) {
            String namespaceKey = key.isEmpty() ? namespace : key;
            if (NAMESPACED_BYTEBUF_RECEIVERS.putIfAbsent(namespaceKey, holder) != null) {
                throw new IllegalArgumentException("Duplicate bytebuf namespace receiver for " + namespaceKey);
            }
            return;
        }
        if (key.isEmpty()) {
            GENERIC_BYTEBUF_RECEIVERS.add(holder);
            return;
        }
        String channel = normalizeChannelKey(key, namespace);
        if (STRICT_BYTEBUF_RECEIVERS.putIfAbsent(channel, holder) != null) {
            throw new IllegalArgumentException("Duplicate bytebuf receiver for channel " + channel);
        }
    }

    private static void registerMinecraftRegisterReceiver(
            HorizonProtocol protocol,
            Method method,
            ProtocolHandler.MinecraftRegister annotation,
            String namespace
    ) {
        String key = annotation.key();
        MinecraftRegisterInvokerHolder holder = new MinecraftRegisterInvokerHolder(protocol, method, annotation);
        if (annotation.onlyNamespace()) {
            String namespaceKey = key.isEmpty() ? namespace : key;
            putMinecraftRegister(NAMESPACED_MINECRAFT_REGISTER,
                    new MinecraftRegisterKey(namespaceKey, annotation.stage()), holder);
            return;
        }
        if (key.isEmpty()) {
            WILD_MINECRAFT_REGISTER.add(holder);
            return;
        }
        String channel = normalizeChannelKey(key, namespace);
        putMinecraftRegister(STRICT_MINECRAFT_REGISTER,
                new MinecraftRegisterKey(channel, annotation.stage()), holder);
    }

    private static void putMinecraftRegister(
            Map<MinecraftRegisterKey, MinecraftRegisterInvokerHolder> map,
            MinecraftRegisterKey key,
            MinecraftRegisterInvokerHolder holder
    ) {
        if (map.putIfAbsent(key, holder) != null) {
            throw new IllegalArgumentException("Duplicate Minecraft register handler for "
                    + key.channel() + " at stage " + key.stage());
        }
    }

    private static String normalizeChannelKey(String key, String namespace) {
        return key.contains(":") ? key : namespace + ":" + key;
    }

    private static String memberName(Class<?> clazz, String name) {
        return clazz.getName() + "#" + name;
    }

    public static HorizonCustomPayload decode(Identifier location, FriendlyByteBuf buf) {
        var codec = ID2CODEC.get(location);
        if (codec == null) {
            return null;
        }
        try {
            return codec.decode(ProtocolUtils.decorate(buf));
        } catch (Exception e) {
            LOGGER.severe("Failed to decode payload " + location, e);
            throw e;
        }
    }

    public static void encode(FriendlyByteBuf buf, HorizonCustomPayload payload) {
        var location = IDS.get(payload.getClass());
        var codec = CODECS.get(payload.getClass());
        if (location == null || codec == null) {
            throw new IllegalArgumentException("Payload " + payload.getClass() + " is not configured correctly " + location + " " + codec);
        }
        try {
            buf.writeIdentifier(location);
            codec.encode(ProtocolUtils.decorate(buf), payload);
        } catch (Exception e) {
            LOGGER.severe("Failed to encode payload " + location, e);
            throw e;
        }
    }

    public static void handlePayload(IdentifierSelector selector, HorizonCustomPayload payload) {
        PayloadReceiverInvokerHolder holder = PAYLOAD_RECEIVERS.get(payload.getClass());
        if (holder != null) {
            holder.invoke(selector, payload);
        }
    }

    public static boolean handleBytebuf(IdentifierSelector selector, Identifier location, ByteBuf buf) {
        RegistryFriendlyByteBuf buf1 = ProtocolUtils.decorate(buf);
        BytebufReceiverInvokerHolder holder = STRICT_BYTEBUF_RECEIVERS.get(location.toString());
        if (holder != null && holder.invoke(selector, buf1)) {
            return true;
        }
        holder = NAMESPACED_BYTEBUF_RECEIVERS.get(location.getNamespace());
        if (holder != null && holder.invoke(selector, buf1)) {
            return true;
        }
        for (var genericHolder : GENERIC_BYTEBUF_RECEIVERS) {
            if (genericHolder.invoke(selector, buf1)) {
                return true;
            }
        }
        return false;
    }

    public static void handleTick(long tickCount) {
        for (var tickerInfo : TICKERS) {
            int interval = tickerInfo.owner().tickerInterval(tickerInfo.handler().tickerId());
            if (interval <= 0) {
                String tickerKey = tickerInfo.owner().getClass().getName() + "#" + tickerInfo.handler().tickerId();
                if (WARNED_INVALID_TICKERS.add(tickerKey)) {
                    LOGGER.warning("Invalid ticker interval " + interval + " for " + tickerKey + "; using 1");
                }
                interval = 1;
            }
            if (tickCount % interval == 0) {
                tickerInfo.invoke();
            }
        }
    }

    public static void handlePlayerJoin(ServerPlayer player) {
        sendKnownId(player);
        for (var join : PLAYER_JOIN) {
            join.invoke(player);
        }
    }

    public static void handlePlayerLeave(ServerPlayer player) {
        for (var leave : PLAYER_LEAVE) {
            leave.invoke(player);
        }
    }

    public static void handleServerReload() {
        for (var reload : RELOAD_SERVER) {
            reload.invoke();
        }
    }

    public static void handleDataPackReload() {
        for (var reload : RELOAD_DATAPACK) {
            reload.invoke();
        }
    }

    public static void handleMinecraftRegister(String channelId, IdentifierSelector selector) {
        Identifier location = Identifier.tryParse(channelId);
        if (location == null) {
            return;
        }

        ProtocolHandler.Stage stage = selector.stage();
        invokeWildMinecraftRegister(selector, location, stage);

        MinecraftRegisterInvokerHolder holder = findMinecraftRegister(
                STRICT_MINECRAFT_REGISTER, location.toString(), stage);
        if (holder != null) {
            holder.invoke(selector, location);
        }
        holder = findMinecraftRegister(
                NAMESPACED_MINECRAFT_REGISTER, location.getNamespace(), stage);
        if (holder != null) {
            holder.invoke(selector, location);
        }
    }

    private static void invokeWildMinecraftRegister(
            IdentifierSelector selector,
            Identifier location,
            ProtocolHandler.Stage stage
    ) {
        boolean invoked = false;
        for (var wildHolder : WILD_MINECRAFT_REGISTER) {
            if (wildHolder.handler().stage() == stage) {
                wildHolder.invoke(selector, location);
                invoked = true;
            }
        }
        if (invoked || stage != ProtocolHandler.Stage.GAME) {
            return;
        }
        for (var wildHolder : WILD_MINECRAFT_REGISTER) {
            if (wildHolder.handler().stage() == ProtocolHandler.Stage.CONFIGURATION) {
                wildHolder.invoke(selector, location);
            }
        }
    }

    private static MinecraftRegisterInvokerHolder findMinecraftRegister(
            Map<MinecraftRegisterKey, MinecraftRegisterInvokerHolder> map,
            String channel,
            ProtocolHandler.Stage stage
    ) {
        MinecraftRegisterInvokerHolder holder = map.get(new MinecraftRegisterKey(channel, stage));
        if (holder == null && stage == ProtocolHandler.Stage.GAME) {
            holder = map.get(new MinecraftRegisterKey(channel, ProtocolHandler.Stage.CONFIGURATION));
        }
        return holder;
    }

    private static void sendKnownId(ServerPlayer player) {
        Set<String> set = new HashSet<>();
        PAYLOAD_RECEIVERS.forEach((clazz, holder) -> {
            if (holder.owner().isActive()) {
                Identifier id = IDS.get(clazz);
                if (id != null) {
                    set.add(id.toString());
                }
            }
        });
        STRICT_BYTEBUF_RECEIVERS.forEach((key, holder) -> {
            if (holder.owner().isActive()) {
                set.add(key);
            }
        });
        ProtocolUtils.sendBytebufPacket(player, Identifier.fromNamespaceAndPath("minecraft", "register"), buf -> {
            for (String channel : set) {
                buf.writeBytes(channel.getBytes(StandardCharsets.US_ASCII));
                buf.writeByte(0);
            }
            buf.writerIndex(Math.max(buf.writerIndex() - 1, 0));
        });
    }

    public static Set<Class<?>> getClasses(String pack) {
        Set<Class<?>> classes = new LinkedHashSet<>();
        String packageDirName = pack.replace('.', '/');
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        if (classLoader == null) {
            classLoader = HorizonProtocolManager.class.getClassLoader();
        }
        Enumeration<URL> dirs;
        try {
            dirs = classLoader.getResources(packageDirName);
        } catch (IOException exception) {
            LOGGER.warning("Failed to load classes from package " + pack, exception);
            return classes;
        }
        while (dirs.hasMoreElements()) {
            URL url = dirs.nextElement();
            String protocol = url.getProtocol();
            if ("file".equals(protocol)) {
                String filePath = URLDecoder.decode(url.getFile(), StandardCharsets.UTF_8);
                findClassesInPackageByFile(pack, filePath, classes);
            } else if ("jar".equals(protocol)) {
                try {
                    JarURLConnection connection = (JarURLConnection) url.openConnection();
                    connection.setUseCaches(false);
                    try (JarFile jar = connection.getJarFile()) {
                        findClassesInPackageByJar(jar.entries(), packageDirName, classes);
                    }
                } catch (IOException exception) {
                    LOGGER.warning("Failed to load jar file from " + url, exception);
                }
            }
        }
        return classes;
    }

    private static void findClassesInPackageByFile(String packageName, String packagePath, Set<Class<?>> classes) {
        File dir = new File(packagePath);
        if (!dir.exists() || !dir.isDirectory()) {
            return;
        }
        File[] dirfiles = dir.listFiles((file) -> file.isDirectory() || file.getName().endsWith(".class"));
        if (dirfiles != null) {
            for (File file : dirfiles) {
                if (file.isDirectory()) {
                    findClassesInPackageByFile(packageName + "." + file.getName(), file.getAbsolutePath(), classes);
                } else {
                    String className = file.getName().substring(0, file.getName().length() - 6);
                    String fullClassName = packageName + '.' + className;
                    try {
                        classes.add(Class.forName(fullClassName));
                    } catch (ClassNotFoundException exception) {
                        LOGGER.warning("Failed to load class " + fullClassName, exception);
                    }
                }
            }
        }
    }

    private static void findClassesInPackageByJar(Enumeration<JarEntry> entries, String packageDirName, Set<Class<?>> classes) {
        String packagePrefix = packageDirName.endsWith("/") ? packageDirName : packageDirName + "/";
        while (entries.hasMoreElements()) {
            JarEntry entry = entries.nextElement();
            String name = entry.getName();
            if (name.startsWith("/")) {
                name = name.substring(1);
            }
            if (entry.isDirectory() || !name.startsWith(packagePrefix) || !name.endsWith(".class")) {
                continue;
            }
            int idx = name.lastIndexOf('/');
            if (idx < 0) {
                continue;
            }
            String entryPackage = name.substring(0, idx).replace('/', '.');
            String simpleName = name.substring(idx + 1, name.length() - 6);
            String fullClassName = entryPackage + '.' + simpleName;
            try {
                classes.add(Class.forName(fullClassName));
            } catch (ClassNotFoundException exception) {
                LOGGER.warning("Failed to load class " + fullClassName, exception);
            }
        }
    }
}
