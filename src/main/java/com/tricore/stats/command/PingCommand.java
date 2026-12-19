package com.tricore.stats.command;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /ping [player]} — shows connection latency. With no argument a player sees their own ping; {@code /ping
 * <player>} shows another <b>online</b> player's ping (console must name a target). Latency is {@link Player#getPing()}
 * (round-trip milliseconds) and is colour-graded so it reads at a glance. Read-only; no storage, no cooldown.
 */
public final class PingCommand implements CommandExecutor, TabCompleter {

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("tricore.ping")) {
            sender.sendMessage(Component.text("You don't have permission to do that.", NamedTextColor.RED));
            return true;
        }
        if (args.length == 0) {
            if (!(sender instanceof Player self)) {
                sender.sendMessage(Component.text("The console has no ping - use /ping <player>.", NamedTextColor.RED));
                return true;
            }
            sender.sendMessage(line(self.getName(), self.getPing(), true));
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            sender.sendMessage(Component.text("Player '" + args[0] + "' is not online.", NamedTextColor.RED));
            return true;
        }
        sender.sendMessage(line(target.getName(), target.getPing(), sender == target));
        return true;
    }

    /** A colour-graded "Your ping: Nms" / "<name>'s ping: Nms" line. */
    private static Component line(String name, int ping, boolean self) {
        String who = self ? "Your ping: " : name + "'s ping: ";
        return Component.text(who, NamedTextColor.GRAY)
                .append(Component.text(ping + "ms", gradeColor(ping)));
    }

    /** Green (great) to yellow to gold to red (poor), by round-trip latency; gray when unknown. */
    private static TextColor gradeColor(int ping) {
        if (ping < 0) return NamedTextColor.GRAY;
        if (ping < 100) return NamedTextColor.GREEN;
        if (ping < 200) return NamedTextColor.YELLOW;
        if (ping < 300) return NamedTextColor.GOLD;
        return NamedTextColor.RED;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) return List.of();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) out.add(p.getName());
        }
        return out;
    }
}
