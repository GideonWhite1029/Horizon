package dev.gideonwhite1029.horizon.protocol.core;

import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

/**
 * Selects the stage-specific argument (configuration context or game player)
 * for a protocol handler.
 */
public record IdentifierSelector(@Nullable Context context, @Nullable ServerPlayer player) {

    /**
     * Returns the argument for the requested handler stage.
     */
    @Nullable
    public Object select(ProtocolHandler.Stage stage) {
        return switch (stage) {
            case CONFIGURATION -> context;
            case GAME -> player;
        };
    }

    /**
     * Returns the stage represented by this selector. A selector created for a
     * game connection always has a player; configuration connections do not.
     */
    public ProtocolHandler.Stage stage() {
        return player != null ? ProtocolHandler.Stage.GAME : ProtocolHandler.Stage.CONFIGURATION;
    }
}
