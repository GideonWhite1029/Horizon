package dev.gideonwhite1029.horizon.commands.subcommands;

import dev.gideonwhite1029.horizon.HorizonConfig;
import dev.gideonwhite1029.horizon.HorizonLogger;
import dev.gideonwhite1029.horizon.commands.HorizonSubcommand;
import net.minecraft.server.MinecraftServer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;

import java.io.File;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.GREEN;
import static net.kyori.adventure.text.format.NamedTextColor.RED;

public class ReloadCommand implements HorizonSubcommand {
    @Override
    public boolean execute(CommandSender sender, String subCommand, String[] args) {
        MinecraftServer server = MinecraftServer.getServer();
        Object option = server.options.valueOf("horizon-settings");
        if (!(option instanceof File configFile)) {
            sender.sendMessage(text("Unable to locate the Horizon configuration file.", RED));
            return true;
        }
        try {
            HorizonConfig.reload(configFile);
        } catch (RuntimeException ex) {
            HorizonLogger.LOGGER.severe("Failed to reload horizon config", ex);
            sender.sendMessage(text("Failed to reload Horizon config; see console for details.", RED));
            return true;
        }
        Command.broadcastCommandMessage(sender, text("Horizon config reload complete.", GREEN));
        return true;
    }
}
