package com.tricore.vanish.command;

import com.tricore.config.Messages;
import com.tricore.vanish.VanishManager;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.tricore.config.Messages.ph;

/** {@code /vanish [player]} — toggle your own vanish, or (with permission) another player's. */
public final class VanishCommand implements CommandExecutor, TabCompleter {

    private final VanishManager vanish;
    private final Messages messages;

    public VanishCommand(VanishManager vanish, Messages messages) {
        this.vanish = vanish;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // /vanish <player> — toggle someone else (needs the 'others' permission).
        if (args.length >= 1) {
            if (!sender.hasPermission("tricore.vanish.others")) {
                messages.send(sender, "general.no-permission");
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
                messages.send(sender, "general.player-not-found", ph("player", args[0]));
                return true;
            }
            boolean now = vanish.toggle(target);
            messages.send(sender, now ? "vanish.enabled-other" : "vanish.disabled-other", ph("player", target.getName()));
            return true;
        }

        // /vanish — toggle self (the command's own permission gates access).
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return true;
        }
        vanish.toggle(player);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1 && sender.hasPermission("tricore.vanish.others")) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) names.add(p.getName());
            }
            return names;
        }
        return List.of();
    }
}
