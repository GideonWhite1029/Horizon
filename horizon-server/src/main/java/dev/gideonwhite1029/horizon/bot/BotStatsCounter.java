package dev.gideonwhite1029.horizon.bot;

import com.google.gson.JsonElement;
import com.mojang.datafixers.DataFixer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stat;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.NotNull;

import java.io.File;

/**
 * Statistics counter for synthetic bot players. Bot statistics are
 * intentionally never persisted or read from disk.
 */
public class BotStatsCounter extends ServerStatsCounter {

    // Placeholder path; the superclass only reads regular files and this class
    // overrides parsing/saving so no statistics are ever written.
    private static final File UNUSED_STATS_FILE = new File("BOT_STATS_UNUSED");

    public BotStatsCounter(MinecraftServer server) {
        super(server, UNUSED_STATS_FILE.toPath());
    }

    @Override
    public void save() {
        // Bots do not persist statistics.
    }

    @Override
    public void setValue(@NotNull Player player, @NotNull Stat<?> stat, int value) {
        // Bots do not track statistics.
    }

    @Override
    public void parse(DataFixer fixerUpper, JsonElement json) {
        // Bots do not load statistics.
    }

    @Override
    public int getValue(@NotNull Stat<?> stat) {
        return 0;
    }
}
