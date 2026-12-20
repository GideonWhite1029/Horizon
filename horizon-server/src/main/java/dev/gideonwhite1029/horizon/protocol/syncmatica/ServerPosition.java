package dev.gideonwhite1029.horizon.protocol.syncmatica;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.gideonwhite1029.horizon.HorizonLogger;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;

public class ServerPosition {

    private final BlockPos position;
    private final String dimensionId;

    public ServerPosition(final BlockPos pos, final String dim) {
        position = pos;
        dimensionId = dim;
    }

    @Nullable
    public static ServerPosition fromJson(final JsonObject obj) {
        if (obj == null || !obj.has("position") || !obj.has("dimension")) {
            return null;
        }
        final JsonElement positionElement = obj.get("position");
        if (!positionElement.isJsonArray()) {
            return null;
        }
        final JsonArray arr = positionElement.getAsJsonArray();
        if (arr.size() != 3) {
            return null;
        }
        try {
            final BlockPos pos = new BlockPos(
                arr.get(0).getAsInt(),
                arr.get(1).getAsInt(),
                arr.get(2).getAsInt()
            );
            return new ServerPosition(pos, obj.get("dimension").getAsString());
        } catch (final RuntimeException e) {
            HorizonLogger.LOGGER.warning("Invalid syncmatica position in JSON", e);
            return null;
        }
    }

    public BlockPos getBlockPosition() {
        return position;
    }

    public String getDimensionId() {
        return dimensionId;
    }

    public JsonObject toJson() {
        final JsonObject obj = new JsonObject();
        final JsonArray arr = new JsonArray();
        arr.add(new JsonPrimitive(position.getX()));
        arr.add(new JsonPrimitive(position.getY()));
        arr.add(new JsonPrimitive(position.getZ()));
        obj.add("position", arr);
        obj.add("dimension", new JsonPrimitive(dimensionId));
        return obj;
    }
}
