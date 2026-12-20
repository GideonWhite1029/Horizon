package dev.gideonwhite1029.horizon.protocol.syncmatica;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.protocol.syncmatica.exchange.ExchangeTarget;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PlayerIdentifierProvider {

    private final Map<UUID, PlayerIdentifier> identifiers = new ConcurrentHashMap<>();

    public PlayerIdentifierProvider() {
        identifiers.put(PlayerIdentifier.MISSING_PLAYER_UUID, PlayerIdentifier.MISSING_PLAYER);
    }

    public PlayerIdentifier createOrGet(final ExchangeTarget exchangeTarget) {
        final GameProfile profile = CommunicationManager.getGameProfile(exchangeTarget);
        if (profile == null) {
            return PlayerIdentifier.MISSING_PLAYER;
        }
        return createOrGet(profile);
    }

    public PlayerIdentifier createOrGet(final @NotNull GameProfile gameProfile) {
        return createOrGet(gameProfile.id(), gameProfile.name());
    }

    public PlayerIdentifier createOrGet(final UUID uuid, final String playerName) {
        final String safeName = playerName == null ? "" : playerName;
        return identifiers.computeIfAbsent(uuid, ignored -> new PlayerIdentifier(uuid, safeName));
    }

    public void updateName(final UUID uuid, final String playerName) {
        createOrGet(uuid, playerName).updatePlayerName(playerName == null ? "" : playerName);
    }

    public PlayerIdentifier fromJson(final @NotNull JsonObject obj) {
        if (!obj.has("uuid") || !obj.has("name")) {
            return PlayerIdentifier.MISSING_PLAYER;
        }

        try {
            final JsonElement uuidElement = obj.get("uuid");
            final JsonElement nameElement = obj.get("name");
            if (!uuidElement.isJsonPrimitive() || !nameElement.isJsonPrimitive()) {
                return PlayerIdentifier.MISSING_PLAYER;
            }
            final UUID jsonUUID = UUID.fromString(uuidElement.getAsString());
            final String name = nameElement.getAsString();
            return identifiers.computeIfAbsent(jsonUUID,
                ignored -> new PlayerIdentifier(jsonUUID, name)
            );
        } catch (final RuntimeException e) {
            HorizonLogger.LOGGER.warning("Invalid player identifier in syncmatica data", e);
            return PlayerIdentifier.MISSING_PLAYER;
        }
    }
}
