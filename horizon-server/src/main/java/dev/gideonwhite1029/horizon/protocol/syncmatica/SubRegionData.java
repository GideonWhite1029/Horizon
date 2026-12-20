package dev.gideonwhite1029.horizon.protocol.syncmatica;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public class SubRegionData {

    private boolean isModified;
    private Map<String, SubRegionPlacementModification> modificationData; // is null when isModified is false

    public SubRegionData() {
        this(false, null);
    }

    public SubRegionData(final boolean isModified, final Map<String, SubRegionPlacementModification> modificationData) {
        this.isModified = isModified;
        this.modificationData = modificationData == null ? null : new HashMap<>(modificationData);
    }

    @NotNull
    public static SubRegionData fromJson(final @NotNull JsonElement obj) {
        final SubRegionData newSubRegionData = new SubRegionData();
        newSubRegionData.isModified = true;

        if (obj.isJsonArray()) {
            for (final JsonElement modification : obj.getAsJsonArray()) {
                if (modification.isJsonObject()) {
                    newSubRegionData.modify(SubRegionPlacementModification.fromJson(modification.getAsJsonObject()));
                }
            }
        }

        return newSubRegionData;
    }

    public void reset() {
        isModified = false;
        modificationData = null;
    }

    public void modify(final String name, final BlockPos position, final Rotation rotation, final Mirror mirror) {
        modify(new SubRegionPlacementModification(name, position, rotation, mirror));
    }

    public void modify(final SubRegionPlacementModification subRegionPlacementModification) {
        if (subRegionPlacementModification == null) {
            return;
        }
        isModified = true;
        if (modificationData == null) {
            modificationData = new HashMap<>();
        }
        modificationData.put(subRegionPlacementModification.name, subRegionPlacementModification);
    }

    public boolean isModified() {
        return isModified;
    }

    public Map<String, SubRegionPlacementModification> getModificationData() {
        if (modificationData == null) {
            return null;
        }
        return Collections.unmodifiableMap(new HashMap<>(modificationData));
    }

    public JsonElement toJson() {
        final JsonArray arr = new JsonArray();
        if (isModified && modificationData != null) {
            for (final SubRegionPlacementModification modification : modificationData.values()) {
                arr.add(modification.toJson());
            }
        }
        return arr;
    }

    @Override
    public String toString() {
        if (!isModified) {
            return "[]";
        }
        return modificationData == null ? "[]" : modificationData.toString();
    }
}
