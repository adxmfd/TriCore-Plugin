package com.tricore.grave.command;

import com.tricore.grave.Grave;
import com.tricore.grave.GraveManager;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code /graves} — lists the caller's own graves (world, coordinates, item/XP counts, time left) so they can find
 * where they died. {@code /graves reload} (admin) reloads the grave config.
 */
public final class GraveCommand implements CommandExecutor, TabCompleter {

    private final GraveManager graves;
    private final Runnable reloadAll;
    private final MiniMessage mm = MiniMessage.miniMessage();

    public GraveCommand(GraveManager graves, Runnable reloadAll) {
        this.graves = graves;
        this.reloadAll = reloadAll;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("tricore.graves.admin")) {
                sender.sendMessage(mm.deserialize("<red>No permission."));
                return true;
            }
            reloadAll.run();
            sender.sendMessage(mm.deserialize("<green>Reloaded TriCore (grave config applied)."));
            return true;
        }
        if (!(sender instanceof Player p)) {
            sender.sendMessage(mm.deserialize("<red>Players only."));
            return true;
        }
        List<Grave> mine = new ArrayList<>();
        for (Grave g : graves.store().all().values()) {
            if (g.owner().equals(p.getUniqueId())) mine.add(g);
        }
        mine.sort((a, b) -> Long.compare(b.createdAt(), a.createdAt())); // newest first
        if (mine.isEmpty()) {
            p.sendMessage(mm.deserialize("<gray>You have no graves."));
            return true;
        }
        p.sendMessage(mm.deserialize("<gold>Your graves <gray>(" + mine.size() + "):"));
        for (Grave g : mine) {
            String time = g.expiresAt() == Long.MAX_VALUE ? "never"
                    : GraveManager.formatDuration(Math.max(0, (g.expiresAt() - System.currentTimeMillis()) / 1000L));
            p.sendMessage(mm.deserialize("<gray>• <white>" + g.world() + " <gray>@ <white>" + g.x() + ", "
                    + g.y() + ", " + g.z() + " <dark_gray>| <yellow>" + g.itemCount() + " items, " + g.xp()
                    + " XP <dark_gray>| <gray>expires " + time));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1 && sender.hasPermission("tricore.graves.admin")
                && "reload".startsWith(args[0].toLowerCase())) {
            return List.of("reload");
        }
        return List.of();
    }
}
