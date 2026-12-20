package dev.gideonwhite1029.horizon.compat.axiom;

import io.papermc.paper.antixray.ChunkPacketBlockController;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.chunk.LevelChunk;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

public final class AxiomChunkRefresh {

    private @Nullable ClientboundLevelChunkWithLightPacket originalPacket;
    private @Nullable LevelChunk originalChunk;
    private @Nullable ClientboundLevelChunkWithLightPacket filteredPacket;

    private AxiomChunkRefresh() {
    }

    public static @Nullable AxiomChunkRefresh forPlugin(final @Nullable Plugin plugin) {
        if (plugin == null || !"AxiomPaper".equals(plugin.getName())
            || !plugin.isEnabled()
            || !"com.moulberry.axiom.AxiomPaper".equals(plugin.getPluginMeta().getMainClass())) {
            return null;
        }
        return new AxiomChunkRefresh();
    }

    public @Nullable ClientboundLevelChunkWithLightPacket prepare(
        final ServerPlayer recipient,
        final ClientboundLevelChunkWithLightPacket packet
    ) {
        final ServerLevel level = recipient.level();
        final ChunkPacketBlockController controller = level.chunkPacketBlockController;
        if (controller == ChunkPacketBlockController.NO_OPERATION_INSTANCE) {
            return packet;
        }

        final LevelChunk chunk = level.getChunkIfLoaded(packet.x(), packet.z());
        if (chunk == null) {
            return null;
        }
        if (!controller.shouldModify(recipient, chunk)) {
            return packet;
        }

        // Axiom reuses the same refresh packet for all viewers of the edited chunk.
        if (this.originalPacket != packet || this.originalChunk != chunk) {
            this.filteredPacket = new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null, true);
            this.originalPacket = packet;
            this.originalChunk = chunk;
        }
        return this.filteredPacket;
    }
}
