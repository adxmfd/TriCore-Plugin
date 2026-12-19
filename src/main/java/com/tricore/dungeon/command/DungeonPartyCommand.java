package com.tricore.dungeon.command;

import com.tricore.dungeon.party.DungeonPartyManager;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /dparty} ({@code /dp}) — the standalone dungeon-party command ({@code dungeons-design.md} P4). Ephemeral
 * invite/accept/deny/kick/leave/disband/ready/list, all delegated to {@link DungeonPartyManager}. Gated by
 * {@code tricore.dungeon.use} (declared default-true in plugin.yml, enforced by Bukkit before dispatch).
 */
public final class DungeonPartyCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBS =
            List.of("invite", "accept", "deny", "kick", "leave", "disband", "ready", "list");

    private final DungeonPartyManager manager;

    public DungeonPartyCommand(DungeonPartyManager manager) {
        this.manager = manager;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Players only.");
            return true;
        }
        String sub = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "invite" -> {
                if (args.length < 2) {
                    player.sendMessage("§cUsage: /dparty invite <player>");
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    player.sendMessage("§cPlayer not found: " + args[1]);
                    return true;
                }
                manager.invite(player, target);
            }
            case "accept" -> manager.accept(player, args.length >= 2 ? args[1] : null);
            case "deny" -> manager.deny(player, args.length >= 2 ? args[1] : null);
            case "kick" -> {
                if (args.length < 2) {
                    player.sendMessage("§cUsage: /dparty kick <player>");
                    return true;
                }
                manager.kick(player, args[1]);
            }
            case "leave" -> manager.leave(player);
            case "disband" -> manager.disband(player);
            case "ready" -> manager.toggleReady(player);
            case "list" -> manager.list(player);
            default -> player.sendMessage("§7/dparty <" + String.join("|", SUBS) + ">");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : SUBS) if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("invite") || args[0].equalsIgnoreCase("kick")
                || args[0].equalsIgnoreCase("accept") || args[0].equalsIgnoreCase("deny"))) {
            String p = args[1].toLowerCase(Locale.ROOT);
            for (Player pl : Bukkit.getOnlinePlayers()) if (pl.getName().toLowerCase(Locale.ROOT).startsWith(p)) out.add(pl.getName());
        }
        return out;
    }
}
