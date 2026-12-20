package dev.gideonwhite1029.horizon.protocol;

import dev.gideonwhite1029.horizon.HorizonConfig;
import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.protocol.core.HorizonCustomPayload;
import dev.gideonwhite1029.horizon.protocol.core.HorizonProtocol;
import dev.gideonwhite1029.horizon.protocol.core.ProtocolHandler;
import dev.gideonwhite1029.horizon.protocol.core.ProtocolUtils;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@HorizonProtocol.Register(namespace = "carpet")
public class CarpetServerProtocol implements HorizonProtocol {

    public static final String PROTOCOL_ID = "carpet";
    public static final String VERSION = ProtocolUtils.buildProtocolVersion(PROTOCOL_ID);

    // Wire keys used by the Carpet protocol handshake; their literal values are part of the protocol.
    private static final String VERSION_TAG = "69";
    private static final String HELLO_TAG = "420";

    private static final long HELLO_COOLDOWN_MILLIS = 1000L;
    private static final int MAX_VERSION_LENGTH = 64;

    private static final Map<UUID, Long> LAST_HELLO_BY_PLAYER = new ConcurrentHashMap<>();

    @Nullable
    public static Identifier id(String path) {
        return Identifier.tryBuild(PROTOCOL_ID, path);
    }

    @ProtocolHandler.PlayerJoin
    public static void onPlayerJoin(ServerPlayer player) {
        CompoundTag data = new CompoundTag();
        data.putString(VERSION_TAG, VERSION);
        ProtocolUtils.sendPayloadPacket(player, new CarpetPayload(data));
    }

    @ProtocolHandler.PlayerLeave
    public static void onPlayerLeave(ServerPlayer player) {
        LAST_HELLO_BY_PLAYER.remove(player.getUUID());
    }

    @ProtocolHandler.PayloadReceiver(payload = CarpetPayload.class)
    private static void handleHello(@NotNull ServerPlayer player, @NotNull CarpetServerProtocol.CarpetPayload payload) {
        if (!payload.nbt.contains(HELLO_TAG)) {
            return;
        }
        String version = payload.nbt.getString(HELLO_TAG).orElse("");
        if (version.isEmpty() || version.length() > MAX_VERSION_LENGTH) {
            return;
        }

        UUID playerId = player.getUUID();
        long now = System.currentTimeMillis();
        Long lastHello = LAST_HELLO_BY_PLAYER.get(playerId);
        if (lastHello != null && now - lastHello < HELLO_COOLDOWN_MILLIS) {
            return;
        }
        LAST_HELLO_BY_PLAYER.put(playerId, now);

        HorizonLogger.LOGGER.info("Player " + sanitizeForLog(player.getScoreboardName())
                + " joined with carpet " + sanitizeForLog(version));
        CompoundTag data = new CompoundTag();
        CarpetRules.write(data);
        ProtocolUtils.sendPayloadPacket(player, new CarpetPayload(data));
    }

    private static String sanitizeForLog(String value) {
        StringBuilder result = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            result.append(Character.isISOControl(c) ? ' ' : c);
        }
        return result.toString();
    }

    @Override
    public boolean isActive() {
        return HorizonConfig.carpetEnable;
    }

    public static class CarpetRules {

        private static final Map<String, CarpetRule> RULES = new ConcurrentHashMap<>();

        public static void write(@NotNull CompoundTag tag) {
            CompoundTag rulesNbt = new CompoundTag();
            RULES.values().forEach(rule -> rule.writeNBT(rulesNbt));

            tag.put("Rules", rulesNbt);
        }

        public static void register(@NotNull CarpetRule rule) {
            Objects.requireNonNull(rule, "rule");
            if (RULES.putIfAbsent(rule.name(), rule) != null) {
                throw new IllegalArgumentException("Duplicate carpet rule: " + rule.name());
            }
        }
    }

    public record CarpetRule(String identifier, String name, String value) {

        public CarpetRule {
            Objects.requireNonNull(identifier, "identifier");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(value, "value");
        }

        @NotNull
        @Contract("_, _, _ -> new")
        public static CarpetRule of(String identifier, String name, Enum<?> value) {
            return new CarpetRule(identifier, name, Objects.requireNonNull(value, "value").name().toLowerCase(Locale.ROOT));
        }

        @NotNull
        @Contract("_, _, _ -> new")
        public static CarpetRule of(String identifier, String name, boolean value) {
            return new CarpetRule(identifier, name, Boolean.toString(value));
        }

        public void writeNBT(@NotNull CompoundTag rules) {
            Objects.requireNonNull(rules, "rules");
            CompoundTag rule = new CompoundTag();
            String key = name;

            if (rules.contains(key)) {
                int suffix = 2;
                while (rules.contains(name + suffix)) {
                    suffix++;
                }
                key = name + suffix;
            }

            rule.putString("Value", value);
            rule.putString("Manager", identifier);
            rule.putString("Rule", name);
            rules.put(key, rule);
        }
    }

    public record CarpetPayload(CompoundTag nbt) implements HorizonCustomPayload {
        @ID
        private static final Identifier HELLO_ID = Identifier.fromNamespaceAndPath(PROTOCOL_ID, "hello");

        @Codec
        private static final StreamCodec<FriendlyByteBuf, CarpetPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.COMPOUND_TAG, CarpetPayload::nbt, CarpetPayload::new
        );
    }
}
