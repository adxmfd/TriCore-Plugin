package com.tricore.watchdog.command;

import com.tricore.config.Messages;
import com.tricore.watchdog.WatchdogManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/** {@code /watchdog <status|check|reload>} — inspect and control the Watchdog anti-cheat. */
public final class WatchdogCommand implements CommandExecutor, TabCompleter {

    private static final String PERMISSION = "tricore.watchdog.admin";

    private final WatchdogManager watchdog;
    private final Messages messages;
    private final Runnable reloadAll;

    public WatchdogCommand(WatchdogManager watchdog, Messages messages, Runnable reloadAll) {
        this.watchdog = watchdog;
        this.messages = messages;
        this.reloadAll = reloadAll;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            messages.send(sender, "general.no-permission");
            return true;
        }
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "status";
        switch (sub) {
            case "reload" -> {
                reloadAll.run();
                messages.send(sender, "general.reloaded");
            }
            case "check" -> {
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Usage: /watchdog check <player>", NamedTextColor.YELLOW));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    messages.send(sender, "general.player-not-found", Messages.ph("player", args[1]));
                    return true;
                }
                sender.sendMessage(messages.prefix().append(Component.text(
                        "Violation levels for " + target.getName() + ":", NamedTextColor.AQUA)));
                Map<String, Integer> vls = watchdog.violationSummary(target.getUniqueId());
                for (Map.Entry<String, Integer> e : vls.entrySet()) {
                    int vl = e.getValue();
                    sender.sendMessage(Component.text("  " + e.getKey() + ": ", NamedTextColor.GRAY)
                            .append(Component.text(Integer.toString(vl),
                                    vl > 0 ? NamedTextColor.RED : NamedTextColor.DARK_GRAY)));
                }
            }
            default -> { // status
                sender.sendMessage(messages.prefix().append(Component.text("Watchdog anti-cheat", NamedTextColor.AQUA)));
                sender.sendMessage(Component.text("  Enabled: ", NamedTextColor.GRAY)
                        .append(onOff(watchdog.isEnabled())));
                sender.sendMessage(Component.text("  Auto-ban: ", NamedTextColor.GRAY)
                        .append(onOff(watchdog.autoBanEnabled()))
                        .append(watchdog.autoBanEnabled() ? Component.empty()
                                : Component.text("  (alerts + kicks only)", NamedTextColor.DARK_GRAY)));
                sender.sendMessage(Component.text("  Removed in the last " + watchdog.statsWindowHours()
                        + "h: ", NamedTextColor.GRAY)
                        .append(Component.text(Integer.toString(watchdog.recentRemovals()), NamedTextColor.YELLOW)));
                sender.sendMessage(Component.text("  /watchdog check <player> · reload", NamedTextColor.DARK_GRAY));
            }
        }
        return true;
    }

    private static Component onOff(boolean on) {
        return on ? Component.text("on", NamedTextColor.GREEN) : Component.text("off", NamedTextColor.RED);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission(PERMISSION)) return List.of();
        if (args.length == 1) {
            return Stream.of("status", "check", "reload")
                    .filter(s -> s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("check")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) names.add(p.getName());
            }
            return names;
        }
        return List.of();
    }
}
