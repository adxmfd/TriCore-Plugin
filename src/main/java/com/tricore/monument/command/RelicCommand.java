package com.tricore.monument.command;

import com.tricore.config.Messages;
import com.tricore.monument.MonumentManager;
import com.tricore.monument.config.RelicDefinition;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * {@code /relic give <player> <relic> [amount]}, {@code /relic giveall <player>}, {@code /relic list} —
 * admin tools to hand out relic items. The Monument itself is agnostic about how relics are earned; future
 * modules (bosses, quests, events) can grant them via {@link com.tricore.monument.api.MonumentService}.
 */
public final class RelicCommand implements CommandExecutor, TabCompleter {

    public static final String PERMISSION = "tricore.monument.admin";

    private final MonumentManager manager;
    private final Messages messages;

    public RelicCommand(MonumentManager manager, Messages messages) {
        this.manager = manager;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            messages.send(sender, "general.no-permission");
            return true;
        }
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "list";
        switch (sub) {
            case "list" -> {
                sender.sendMessage(messages.prefix().append(Component.text("Relics ("
                        + manager.getRelicIds().size() + "):", NamedTextColor.AQUA)));
                for (RelicDefinition def : manager.config().relics().values()) {
                    sender.sendMessage(Component.text("  #" + def.slot() + " ", NamedTextColor.DARK_GRAY)
                            .append(Component.text(def.id(), NamedTextColor.GRAY))
                            .append(Component.text(manager.isRelicActivated(def.id()) ? "  (placed)" : "",
                                    NamedTextColor.GREEN)));
                }
            }
            case "give" -> {
                if (args.length < 3) {
                    err(sender, "Usage: /relic give <player> <relic> [amount]");
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    messages.send(sender, "general.player-not-found", Messages.ph("player", args[1]));
                    return true;
                }
                String relic = args[2].toLowerCase(Locale.ROOT);
                ItemStack item = manager.createRelic(relic);
                if (item == null) {
                    err(sender, "Unknown relic: " + relic);
                    return true;
                }
                int amount = 1;
                if (args.length >= 4) {
                    try {
                        amount = Math.max(1, Math.min(64, Integer.parseInt(args[3])));
                    } catch (NumberFormatException ignored) {
                    }
                }
                item.setAmount(amount);
                give(target, item);
                ok(sender, "Gave " + amount + "x " + relic + " to " + target.getName() + ".");
            }
            case "giveall" -> {
                if (args.length < 2) {
                    err(sender, "Usage: /relic giveall <player>");
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    messages.send(sender, "general.player-not-found", Messages.ph("player", args[1]));
                    return true;
                }
                int n = 0;
                for (String id : manager.getRelicIds()) {
                    ItemStack item = manager.createRelic(id);
                    if (item != null) {
                        give(target, item);
                        n++;
                    }
                }
                ok(sender, "Gave all " + n + " relics to " + target.getName() + ".");
            }
            default -> err(sender, "Usage: /relic <give|giveall|list>");
        }
        return true;
    }

    private void give(Player target, ItemStack item) {
        var leftover = target.getInventory().addItem(item);
        leftover.values().forEach(rest -> target.getWorld().dropItemNaturally(target.getLocation(), rest));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission(PERMISSION)) return List.of();
        if (args.length == 1) {
            return filter(args[0], Stream.of("give", "giveall", "list"));
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("give") || args[0].equalsIgnoreCase("giveall"))) {
            List<String> names = new ArrayList<>();
            String p = args[1].toLowerCase(Locale.ROOT);
            for (Player pl : Bukkit.getOnlinePlayers()) {
                if (pl.getName().toLowerCase(Locale.ROOT).startsWith(p)) names.add(pl.getName());
            }
            return names;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("give")) {
            return filter(args[2], manager.getRelicIds().stream());
        }
        return List.of();
    }

    private static List<String> filter(String prefix, Stream<String> options) {
        String p = prefix.toLowerCase(Locale.ROOT);
        return options.filter(s -> s.toLowerCase(Locale.ROOT).startsWith(p)).sorted().toList();
    }

    private void ok(CommandSender sender, String msg) {
        sender.sendMessage(messages.prefix().append(Component.text(msg, NamedTextColor.GREEN)));
    }

    private void err(CommandSender sender, String msg) {
        sender.sendMessage(messages.prefix().append(Component.text(msg, NamedTextColor.YELLOW)));
    }
}
