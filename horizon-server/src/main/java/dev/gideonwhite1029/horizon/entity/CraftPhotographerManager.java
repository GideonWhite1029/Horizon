package dev.gideonwhite1029.horizon.entity;

import dev.gideonwhite1029.horizon.replay.BukkitRecorderOption;
import dev.gideonwhite1029.horizon.replay.Photographer;
import dev.gideonwhite1029.horizon.replay.PhotographerManager;
import dev.gideonwhite1029.horizon.replay.RecorderOption;
import dev.gideonwhite1029.horizon.replay.ServerPhotographer;
import org.bukkit.Location;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public class CraftPhotographerManager implements PhotographerManager {

    @Nullable
    private static Photographer toBukkitPhotographer(@Nullable ServerPhotographer photographer) {
        return photographer == null ? null : photographer.getBukkitPlayer();
    }

    @Override
    public @Nullable Photographer getPhotographer(@NotNull UUID uuid) {
        return toBukkitPhotographer(ServerPhotographer.getPhotographer(uuid));
    }

    @Override
    public @Nullable Photographer getPhotographer(@NotNull String id) {
        return toBukkitPhotographer(ServerPhotographer.getPhotographer(id));
    }

    @Override
    public @Nullable Photographer createPhotographer(@NotNull String id, @NotNull Location location) {
        ServerPhotographer photographer = new ServerPhotographer.PhotographerCreateState(
                location, id, RecorderOption.createDefaultOption()).createSync();
        return toBukkitPhotographer(photographer);
    }

    @Override
    public @Nullable Photographer createPhotographer(@NotNull String id, @NotNull Location location, @NotNull BukkitRecorderOption recorderOption) {
        ServerPhotographer photographer = new ServerPhotographer.PhotographerCreateState(
                location, id, RecorderOption.createFromBukkit(recorderOption)).createSync();
        return toBukkitPhotographer(photographer);
    }

    @Override
    public void removePhotographer(@NotNull String id) {
        ServerPhotographer photographer = ServerPhotographer.getPhotographer(id);
        if (photographer != null) {
            photographer.remove(true);
        }
    }

    @Override
    public void removePhotographer(@NotNull UUID uuid) {
        ServerPhotographer photographer = ServerPhotographer.getPhotographer(uuid);
        if (photographer != null) {
            photographer.remove(true);
        }
    }

    @Override
    public void removeAllPhotographers() {
        for (ServerPhotographer photographer : ServerPhotographer.getPhotographers()) {
            photographer.remove(true);
        }
    }

    @Override
    public Collection<Photographer> getPhotographers() {
        List<Photographer> snapshot = new ArrayList<>();
        for (ServerPhotographer photographer : ServerPhotographer.getPhotographers()) {
            snapshot.add(photographer.getBukkitPlayer());
        }
        return List.copyOf(snapshot);
    }
}
