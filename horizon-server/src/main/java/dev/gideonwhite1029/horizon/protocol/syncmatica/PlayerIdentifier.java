package dev.gideonwhite1029.horizon.protocol.syncmatica;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;
import java.util.UUID;

public class PlayerIdentifier {

    public static final UUID MISSING_PLAYER_UUID = UUID.fromString("4c1b738f-56fa-4011-8273-498c972424ea");
    public static final PlayerIdentifier MISSING_PLAYER = new PlayerIdentifier(MISSING_PLAYER_UUID, "No Player");

    private final UUID uuid;
    private volatile String bufferedPlayerName;

    PlayerIdentifier(final @NotNull UUID uuid, final @NotNull String bufferedPlayerName) {
        this.uuid = Objects.requireNonNull(uuid, "uuid");
        this.bufferedPlayerName = Objects.requireNonNull(bufferedPlayerName, "bufferedPlayerName");
    }

    public UUID getUuid() {
        return uuid;
    }

    public String getName() {
        return bufferedPlayerName;
    }

    public void updatePlayerName(final @NotNull String name) {
        if (this == MISSING_PLAYER) {
            return;
        }
        bufferedPlayerName = Objects.requireNonNull(name, "name");
    }

    public JsonObject toJson() {
        final JsonObject jsonObject = new JsonObject();

        jsonObject.add("uuid", new JsonPrimitive(uuid.toString()));
        jsonObject.add("name", new JsonPrimitive(bufferedPlayerName));

        return jsonObject;
    }
}
