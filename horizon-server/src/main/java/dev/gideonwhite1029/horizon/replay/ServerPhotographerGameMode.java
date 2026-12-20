package dev.gideonwhite1029.horizon.replay;

import net.kyori.adventure.text.Component;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.level.GameType;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Spectator-only game mode for photographer entities; game mode changes are ignored.
 */
public class ServerPhotographerGameMode extends ServerPlayerGameMode {

    public ServerPhotographerGameMode(ServerPhotographer photographer) {
        super(photographer);
        super.setGameModeForPlayer(GameType.SPECTATOR, null);
    }

    @Override
    public boolean changeGameModeForPlayer(@NotNull GameType gameMode) {
        // Photographers must stay in spectator mode.
        return false;
    }

    @Nullable
    @Override
    public PlayerGameModeChangeEvent changeGameModeForPlayer(@NotNull GameType gameMode, PlayerGameModeChangeEvent.@NotNull Cause cause, @Nullable Component cancelMessage) {
        // Photographers must stay in spectator mode.
        return null;
    }

    @Override
    protected void setGameModeForPlayer(@NotNull GameType gameMode, @Nullable GameType previousGameMode) {
        // Photographers must stay in spectator mode.
    }

    @Override
    public void tick() {
        // Game mode ticking is intentionally skipped.
    }
}
