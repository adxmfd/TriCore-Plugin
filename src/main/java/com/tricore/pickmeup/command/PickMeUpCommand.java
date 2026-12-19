package com.tricore.pickmeup.command;

import com.tricore.pickmeup.PickMeUpManager;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.stream.Stream;

/**
 * {@code /pickmeup} — {@code toggle} to allow/deny being picked up (per player), {@code reload} (admin), and a
 * default help/about line.
 */
public final class PickMeUpCommand implements CommandExecutor, TabCompleter {

    private final PickMeUpManager manager;
    private final Runnable reloadAll;

    public PickMeUpCommand(PickMeUpManager manager, Runnable reloadAll) {
        this.manager = manager;
        this.reloadAll = reloadAll;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "about" : args[0].toLowerCase();
        switch (sub) {
            case "reload" -> {
                if (!sender.hasPermission("tricore.pickmeup.admin")) {
                    sender.sendMessage(manager.msg("<red>No permission."));
                    return true;
                }
                reloadAll.run();
                sender.sendMessage(manager.msg("<green>PickMeUp config reloaded."));
            }
            case "toggle" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(manager.msg("<red>Players only."));
                    return true;
                }
                boolean carryable = manager.toggleCarryable(p);
                p.sendMessage(manager.msg(carryable
                        ? "<green>Others can now pick you up."
                        : "<yellow>Others can no longer pick you up."));
            }
            default -> sender.sendMessage(manager.msg(
                    "<gold>PickMeUp <gray>— sneak + right-click an entity (empty hand) to carry it; sneak again and"
                            + " hold to charge a throw, or tap to set it down.<newline><gray>/pickmeup toggle "
                            + "<dark_gray>— allow/deny others picking you up."));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) return List.of();
        Stream<String> opts = sender.hasPermission("tricore.pickmeup.admin")
                ? Stream.of("toggle", "about", "reload") : Stream.of("toggle", "about");
        String p = args[0].toLowerCase();
        return opts.filter(s -> s.startsWith(p)).toList();
    }
}
