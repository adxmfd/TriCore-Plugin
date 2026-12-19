package com.tricore.afk.command;

import com.tricore.afk.AfkManager;
import com.tricore.config.Messages;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;

/** {@code /afk [message]} — toggles the sender's AFK state, with an optional away message. */
public final class AfkCommand implements CommandExecutor, TabCompleter {

    private final AfkManager afk;
    private final Messages messages;

    public AfkCommand(AfkManager afk, Messages messages) {
        this.afk = afk;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return true;
        }
        if (!player.hasPermission("tricore.afk.use")) {
            messages.send(player, "general.no-permission");
            return true;
        }
        String reason = args.length > 0 ? String.join(" ", args) : null;
        afk.toggle(player, reason);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of();
    }
}
