package org.bukkit.craftbukkit.scheduler;

import dev.gideonwhite1029.horizon.compat.axiom.AxiomChunkRefresh;
import io.papermc.paper.antixray.ChunkPacketBlockController;
import io.papermc.paper.plugin.configuration.PluginMeta;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.bukkit.plugin.Plugin;
import org.bukkit.support.environment.Normal;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

@Normal
class AxiomChunkRefreshTest {

    @Test
    void limitsRefreshContextToAxiomTask() {
        final CraftScheduler scheduler = new CraftScheduler(true);
        final Plugin other = plugin("OtherPlugin", "example.OtherPlugin");
        final Plugin connector = plugin("AxiomPaper", "com.moulberry.axiom.AxiomPaper");
        final List<@Nullable AxiomChunkRefresh> contexts = new ArrayList<>();

        scheduler.runTask(other, () -> contexts.add(scheduler.getAxiomChunkRefresh()));
        scheduler.runTask(connector, () -> contexts.add(scheduler.getAxiomChunkRefresh()));
        scheduler.runTask(other, () -> contexts.add(scheduler.getAxiomChunkRefresh()));
        scheduler.mainThreadHeartbeat();
        assertEquals(3, contexts.size());
        assertNull(contexts.get(0));
        assertNotNull(contexts.get(1));
        assertNull(contexts.get(2));
        assertNull(scheduler.getAxiomChunkRefresh());
        assertNull(AxiomChunkRefresh.forPlugin(plugin("AxiomPaper", "example.OtherPlugin")));

        when(connector.isEnabled()).thenReturn(false);
        assertNull(AxiomChunkRefresh.forPlugin(connector));
    }

    @Test
    void reusesFilteredPacketAndPreservesBypass() throws ReflectiveOperationException {
        final ServerLevel level = mock(ServerLevel.class);
        final LevelChunk chunk = mock(LevelChunk.class);
        final ChunkPacketBlockController controller = mock(ChunkPacketBlockController.class);
        final Field controllerField = Level.class.getField("chunkPacketBlockController");
        controllerField.setAccessible(true);
        controllerField.set(level, controller);
        when(level.getChunkIfLoaded(1, 2)).thenReturn(chunk);

        final ServerPlayer builder = mock(ServerPlayer.class);
        final ServerPlayer viewer = mock(ServerPlayer.class);
        final ServerPlayer secondViewer = mock(ServerPlayer.class);
        when(builder.level()).thenReturn(level);
        when(viewer.level()).thenReturn(level);
        when(secondViewer.level()).thenReturn(level);
        when(controller.shouldModify(viewer, chunk)).thenReturn(true);
        when(controller.shouldModify(secondViewer, chunk)).thenReturn(true);

        final AxiomChunkRefresh refresh = AxiomChunkRefresh.forPlugin(plugin("AxiomPaper", "com.moulberry.axiom.AxiomPaper"));
        assertNotNull(refresh);
        final ClientboundLevelChunkWithLightPacket original = new ClientboundLevelChunkWithLightPacket(
            1, 2, mock(ClientboundLevelChunkPacketData.class), mock(ClientboundLightUpdatePacketData.class)
        );

        try (var construction = mockConstruction(ClientboundLevelChunkWithLightPacket.class)) {
            final ClientboundLevelChunkWithLightPacket filtered = refresh.prepare(viewer, original);
            assertNotNull(filtered);
            assertNotSame(original, filtered);
            assertSame(original, refresh.prepare(builder, original));
            assertSame(filtered, refresh.prepare(secondViewer, original));
            assertEquals(1, construction.constructed().size());
        }

        when(level.getChunkIfLoaded(1, 2)).thenReturn(null);
        assertNull(refresh.prepare(viewer, original));
        controllerField.set(level, ChunkPacketBlockController.NO_OPERATION_INSTANCE);
        assertSame(original, refresh.prepare(viewer, original));
    }

    private static Plugin plugin(final String name, final String mainClass) {
        final Plugin plugin = mock(Plugin.class);
        final PluginMeta metadata = mock(PluginMeta.class);
        when(plugin.getName()).thenReturn(name);
        when(plugin.getPluginMeta()).thenReturn(metadata);
        when(plugin.isEnabled()).thenReturn(true);
        when(metadata.getMainClass()).thenReturn(mainClass);
        return plugin;
    }
}
