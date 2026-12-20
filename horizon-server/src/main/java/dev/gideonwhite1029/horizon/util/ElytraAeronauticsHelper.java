package dev.gideonwhite1029.horizon.util;

import ca.spottedleaf.moonrise.common.PlatformHooks;
import dev.gideonwhite1029.horizon.HorizonConfig;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * Handles optional chunk-load suppression for fast/high elytra flight.
 */
public final class ElytraAeronauticsHelper {

    private ElytraAeronauticsHelper() {
    }

    public static void flightBehaviour(Player player, Vec3 velocity) {
        if (!HorizonConfig.elytraAeronauticsNoChunk) {
            return;
        }
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }

        final boolean aboveMinimumSpeed = HorizonConfig.elytraAeronauticsNoChunkSpeed <= 0.0D
                || velocity.horizontalDistanceSqr() >= HorizonConfig.elytraAeronauticsNoChunkSpeed;
        final boolean aboveMinimumHeight = HorizonConfig.elytraAeronauticsNoChunkHeight <= 0.0D
                || player.getY() >= HorizonConfig.elytraAeronauticsNoChunkHeight;
        final boolean shouldEnable = aboveMinimumSpeed && aboveMinimumHeight;
        if (shouldEnable == player.elytraAeronauticsNoChunk) {
            return;
        }

        player.elytraAeronauticsNoChunk = shouldEnable;
        if (shouldEnable) {
            enableNoChunk(serverPlayer);
        } else {
            disableNoChunk(serverPlayer);
        }
    }

    private static void enableNoChunk(ServerPlayer player) {
        final ServerLevel level = (ServerLevel) player.level();
        if (HorizonConfig.elytraAeronauticsNoChunkMes) {
            player.sendSystemMessage(Component.literal(HorizonConfig.elytraAeronauticsNoChunkStartMes), true);
        }
        PlatformHooks.get().removePlayerFromDistanceMaps(level, player);
        level.getChunkSource().chunkMap.getDistanceManager().removePlayer(player.getLastSectionPos(), player);
    }

    private static void disableNoChunk(ServerPlayer player) {
        final ServerLevel level = (ServerLevel) player.level();
        if (HorizonConfig.elytraAeronauticsNoChunkMes) {
            player.sendSystemMessage(Component.literal(HorizonConfig.elytraAeronauticsNoChunkEndMes), true);
        }
        PlatformHooks.get().addPlayerToDistanceMaps(level, player);
        level.getChunkSource().chunkMap.getDistanceManager().addPlayer(SectionPos.of(player), player);
    }
}
