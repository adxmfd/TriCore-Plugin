package com.devnotice;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * {@code /devnotice} — view and edit the dev-server visitor messages live (writes back to config.yml).
 */
public final class DevNoticeCommand implements CommandExecutor, TabCompleter {

    private final DevWhitelistNoticePlugin plugin;

    public DevNoticeCommand(DevWhitelistNoticePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("devnotice.admin")) {
            sender.sendMessage(Component.text("You don't have permission to use this.", NamedTextColor.RED));
            return true;
        }
        if (args.length == 0) {
            usage(sender, label);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "show" -> {
                sender.sendMessage(Component.text("Whitelist kick message:", NamedTextColor.YELLOW));
                sender.sendMessage(plugin.whitelistMessage());
                sender.sendMessage(Component.text("MOTD override: " + (plugin.motdEnabled() ? "ON" : "OFF"),
                        plugin.motdEnabled() ? NamedTextColor.GREEN : NamedTextColor.GRAY));
                if (plugin.motdEnabled()) sender.sendMessage(plugin.motdMessage());
            }
            case "set" -> {
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Usage: /" + label + " set <message>", NamedTextColor.RED));
                    tip(sender);
                    return true;
                }
                plugin.setWhitelistMessage(join(args, 1));
                sender.sendMessage(Component.text("Whitelist message updated. Preview:", NamedTextColor.GREEN));
                sender.sendMessage(plugin.whitelistMessage());
            }
            case "motd" -> handleMotd(sender, label, args);
            case "reload" -> {
                plugin.reload();
                sender.sendMessage(Component.text("DevWhitelistNotice reloaded from config.yml.", NamedTextColor.GREEN));
            }
            default -> usage(sender, label);
        }
        return true;
    }

    private void handleMotd(CommandSender sender, String label, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(Component.text("Usage: /" + label + " motd <on|off|set <message>>", NamedTextColor.RED));
            return;
        }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "on" -> {
                plugin.setMotdEnabled(true);
                sender.sendMessage(Component.text("MOTD override ON.", NamedTextColor.GREEN));
                sender.sendMessage(plugin.motdMessage());
            }
            case "off" -> {
                plugin.setMotdEnabled(false);
                sender.sendMessage(Component.text("MOTD override OFF (server.properties MOTD will show instead).",
                        NamedTextColor.GRAY));
            }
            case "set" -> {
                if (args.length < 3) {
                    sender.sendMessage(Component.text("Usage: /" + label + " motd set <message>", NamedTextColor.RED));
                    tip(sender);
                    return;
                }
                plugin.setMotdMessage(join(args, 2));
                sender.sendMessage(Component.text("MOTD updated (and enabled). Preview:", NamedTextColor.GREEN));
                plugin.setMotdEnabled(true);
                sender.sendMessage(plugin.motdMessage());
            }
            default -> sender.sendMessage(Component.text("Usage: /" + label + " motd <on|off|set <message>>",
                    NamedTextColor.RED));
        }
    }

    private void usage(CommandSender sender, String label) {
        sender.sendMessage(Component.text("DevWhitelistNotice — dev-server visitor messages", NamedTextColor.GOLD));
        sender.sendMessage(Component.text("/" + label + " show", NamedTextColor.YELLOW)
                .append(Component.text("  — view the current messages", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text("/" + label + " set <message>", NamedTextColor.YELLOW)
                .append(Component.text("  — the not-whitelisted kick message", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text("/" + label + " motd <on|off|set <message>>", NamedTextColor.YELLOW)
                .append(Component.text("  — the server-list message", NamedTextColor.GRAY)));
        sender.sendMessage(Component.text("/" + label + " reload", NamedTextColor.YELLOW)
                .append(Component.text("  — re-read config.yml", NamedTextColor.GRAY)));
        tip(sender);
    }

    private void tip(CommandSender sender) {
        sender.sendMessage(Component.text("Tip: use \\n for a new line and MiniMessage tags for colour, "
                + "e.g. <red>, <bold>, <gradient:red:gold>text</gradient>.", NamedTextColor.DARK_GRAY));
    }

    private static String join(String[] args, int from) {
        return String.join(" ", Arrays.copyOfRange(args, from, args.length));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : List.of("show", "set", "motd", "reload")) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("motd")) {
            for (String s : List.of("on", "off", "set")) {
                if (s.startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(s);
            }
        }
        return out;
    }
}
