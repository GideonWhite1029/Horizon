package dev.gideonwhite1029.horizon.commands.subcommands;

import dev.gideonwhite1029.horizon.commands.GlobalConfigManager;
import dev.gideonwhite1029.horizon.commands.HorizonSubcommand;
import io.papermc.paper.command.CommandUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class ConfigCommand implements HorizonSubcommand {

    @Override
    public boolean execute(CommandSender sender, String subCommand, String[] args) {
        if (args.length < 1) {
            sender.sendMessage(Component.text("Horizon Config", NamedTextColor.GRAY));
            return true;
        }

        GlobalConfigManager.VerifiedConfig verifiedConfig = GlobalConfigManager.getVerifiedConfig(args[0]);
        if (verifiedConfig == null) {
            sender.sendMessage(Component.join(JoinConfiguration.noSeparators(),
                    Component.text("Config ", NamedTextColor.GRAY),
                    Component.text(args[0], NamedTextColor.RED),
                    Component.text(" is not found.", NamedTextColor.GRAY)
            ));
            return true;
        }

        if (args.length > 1) {
            String realValue = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
            try {
                verifiedConfig.set(realValue);
                sender.sendMessage(Component.join(JoinConfiguration.noSeparators(),
                        Component.text("Config ", NamedTextColor.GRAY),
                        Component.text(args[0], NamedTextColor.AQUA),
                        Component.text(" changed to ", NamedTextColor.GRAY),
                        Component.text(verifiedConfig.getString(), NamedTextColor.AQUA)
                ));
            } catch (IllegalArgumentException exception) {
                String errorMessage = exception.getMessage() != null ? exception.getMessage() : exception.toString();
                sender.sendMessage(Component.join(JoinConfiguration.noSeparators(),
                        Component.text("Config ", NamedTextColor.GRAY),
                        Component.text(args[0], NamedTextColor.RED),
                        Component.text(" modify error: ", NamedTextColor.GRAY),
                        Component.text(errorMessage, NamedTextColor.RED)
                ));
            }
        } else {
            sender.sendMessage(Component.join(JoinConfiguration.noSeparators(),
                    Component.text("Config ", NamedTextColor.GRAY),
                    Component.text(args[0], NamedTextColor.AQUA),
                    Component.text(" value is ", NamedTextColor.GRAY),
                    Component.text(verifiedConfig.getString(), NamedTextColor.AQUA)
            ));
        }

        return true;
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String subCommand, String[] args) {
        return switch (args.length) {
            case 1 -> CommandUtil.getListMatchingLast(sender, args,
                    new ArrayList<>(GlobalConfigManager.getVerifiedConfigPaths()));
            case 2 -> {
                GlobalConfigManager.VerifiedConfig verifiedConfig = GlobalConfigManager.getVerifiedConfig(args[0]);
                if (verifiedConfig == null) {
                    yield List.of("<ERROR CONFIG>");
                }
                if (verifiedConfig.config().lock()) {
                    yield List.of("<LOCKED CONFIG>");
                }
                yield CommandUtil.getListMatchingLast(sender, args, verifiedConfig.verify().valueSuggest());
            }
            default -> List.of();
        };
    }
}
