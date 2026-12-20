package dev.gideonwhite1029.horizon.protocol.syncmatica;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.gideonwhite1029.horizon.HorizonLogger;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class SyncmaticManager {

    public static final String PLACEMENTS_JSON_KEY = "placements";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Map<UUID, ServerPlacement> schematics = new ConcurrentHashMap<>();

    public void addPlacement(final ServerPlacement placement) {
        schematics.put(placement.getId(), placement);
        updateServerPlacement();
    }

    public ServerPlacement getPlacement(final UUID id) {
        return schematics.get(id);
    }

    public Collection<ServerPlacement> getAll() {
        return List.copyOf(schematics.values());
    }

    public void removePlacement(final @NotNull ServerPlacement placement) {
        schematics.remove(placement.getId());
        updateServerPlacement();
    }

    public void updateServerPlacement() {
        saveServer();
    }

    public void startup() {
        loadServer();
    }

    private synchronized void saveServer() {
        final JsonObject obj = new JsonObject();
        final JsonArray arr = new JsonArray();

        for (final ServerPlacement p : getAll()) {
            arr.add(p.toJson());
        }

        obj.add(PLACEMENTS_JSON_KEY, arr);
        final File backup = new File(SyncmaticaProtocol.getLitematicFolder(), "placements.json.bak");
        final File incoming = new File(SyncmaticaProtocol.getLitematicFolder(), "placements.json.new");
        final File current = new File(SyncmaticaProtocol.getLitematicFolder(), "placements.json");

        try (final FileWriter writer = new FileWriter(incoming)) {
            writer.write(GSON.toJson(obj));
        } catch (final IOException e) {
            HorizonLogger.LOGGER.warning("Failed to write syncmatica placements file " + incoming, e);
            return;
        }

        SyncmaticaProtocol.backupAndReplace(backup.toPath(), current.toPath(), incoming.toPath());
    }

    private void loadServer() {
        final File f = new File(SyncmaticaProtocol.getLitematicFolder(), "placements.json");
        if (!f.exists() || !f.isFile() || !f.canRead()) {
            return;
        }

        final JsonElement element;
        try (final FileReader reader = new FileReader(f)) {
            element = JsonParser.parseReader(reader);
        } catch (final Exception e) {
            HorizonLogger.LOGGER.warning("Failed to read syncmatica placements file " + f, e);
            return;
        }

        try {
            if (element == null || !element.isJsonObject()) {
                return;
            }
            final JsonObject obj = element.getAsJsonObject();
            if (!obj.has(PLACEMENTS_JSON_KEY) || !obj.get(PLACEMENTS_JSON_KEY).isJsonArray()) {
                return;
            }
            final JsonArray arr = obj.getAsJsonArray(PLACEMENTS_JSON_KEY);
            for (final JsonElement elem : arr) {
                if (!elem.isJsonObject()) {
                    HorizonLogger.LOGGER.warning("Skipping non-object placement entry in " + f);
                    continue;
                }
                try {
                    final ServerPlacement placement = ServerPlacement.fromJson(elem.getAsJsonObject());
                    if (placement != null) {
                        schematics.put(placement.getId(), placement);
                    }
                } catch (final RuntimeException e) {
                    HorizonLogger.LOGGER.warning("Skipping malformed placement entry in " + f, e);
                }
            }
        } catch (final RuntimeException e) {
            HorizonLogger.LOGGER.warning("Failed to parse syncmatica placements file " + f, e);
        }
    }
}
