package dev.imanity.antixray.sdk;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

/**
 * Internal bridge implemented by AntiXray integrations to receive block and
 * player interaction notifications from Horizon.
 */
public interface AntiXrayAdapter {
    /**
     * Call a block change to the AntiXray system
     * It should be at Level.setBlock(BlockPos, BlockState, flags, maxUpdateDepth)
     * Or World.setTypeAndData(BlockPosition, IBlockData, i) in legacy spigot versions
     *
     * @param world    the bukkit world
     * @param x        the x
     * @param y        the y
     * @param z        the z
     * @param material the bukkit material
     */
    @ApiStatus.Internal
    void callBlockChange(@NotNull World world, int x, int y, int z, @NotNull Material material);

    /**
     * Call a player left click block to the AntiXray system
     * It should be at ServerPlayerGameMode.handleBlockBreakAction(BlockPos, ServerboundPlayerActionPacket.Action, Direction, worldHeight, sequence)
     * Or PlayerInteractManager.a(BlockPosition, EnumDirection) in legacy spigot versions
     *
     * @param world  the bukkit world
     * @param player the bukkit player
     * @param x      the x
     * @param y      the y
     * @param z      the z
     */
    @ApiStatus.Internal
    void callPlayerLeftClickBlock(@NotNull World world, @NotNull Player player, int x, int y, int z);
}
