package com.tricore.rpg.socket;

import com.tricore.item.CustomItemDef;
import com.tricore.item.CustomItemRegistry;
import com.tricore.item.ItemKeys;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /rune} (alias {@code /socket}) — the player-facing surface for the R8 Armor Rune / Stone system:
 * <ul>
 *   <li>{@code /rune} or {@code /rune info} — your worn runes with their live ◆ ACTIVE / ◇ LOCKED thresholds, plus
 *       the sockets on the piece in your hand.</li>
 *   <li>{@code /rune hud [on|off]} — toggle the ambient rune boss-bar HUD.</li>
 *   <li>{@code /rune list} — the full rune + stone catalogue.</li>
 *   <li>{@code /rune remove <rune|stone1|stone2|stones>} — controlled removal from the held armour piece (destroys
 *       the socketed item).</li>
 *   <li>{@code /rune give <id> [player]} — admin ({@code tricore.rune.admin}); hand out a rune/stone item for
 *       testing (dungeon loot wiring is a later wave).</li>
 * </ul>
 * Socketing itself happens at the ANVIL (armour + rune/stone), handled by {@code AnvilTomeListener}.
 */
public final class RuneCommand implements CommandExecutor, TabCompleter {

    private final CustomItemRegistry registry;
    private final ItemKeys keys;
    private final SocketService sockets;
    private final RuneHud hud;

    public RuneCommand(CustomItemRegistry registry, ItemKeys keys, SocketService sockets, RuneHud hud) {
        this.registry = registry;
        this.keys = keys;
        this.sockets = sockets;
        this.hud = hud;
    }

    private static boolean admin(CommandSender s) {
        return s.hasPermission("tricore.rune.admin") || s.hasPermission("tricore.item.admin")
                || s.hasPermission("tricore.admin") || s.isOp();
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String[] args) {
        String sub = args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "info" -> info(sender);
            case "hud" -> hud(sender, args);
            case "list" -> list(sender);
            case "remove" -> remove(sender, args);
            case "give" -> give(sender, args);
            default -> help(sender, label);
        }
        return true;
    }

    private void info(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Players only.", NamedTextColor.YELLOW));
            return;
        }
        Map<String, Integer> runes = SocketItems.wornRuneCounts(player, keys);
        sender.sendMessage(Component.text("Worn Runes", NamedTextColor.LIGHT_PURPLE));
        if (runes.isEmpty()) {
            sender.sendMessage(Component.text("  (none worn)", NamedTextColor.DARK_GRAY));
        } else {
            for (Map.Entry<String, Integer> e : runes.entrySet()) {
                RuneType rune = RuneType.byId(e.getKey());
                if (rune == null) continue;
                int count = e.getValue();
                sender.sendMessage(Component.text("  " + rune.display() + " ", rune.family().color())
                        .append(Component.text("Equipped " + count + "/" + RuneType.MAX_PIECES, NamedTextColor.WHITE)));
                for (Component c : RuneHud.thresholdPips(rune, count)) sender.sendMessage(c);
            }
        }
        // The piece in hand.
        ItemStack held = player.getInventory().getItemInMainHand();
        String rune = SocketItems.runeId(held, keys);
        String s1 = SocketItems.stone1(held, keys);
        String s2 = SocketItems.stone2(held, keys);
        if (rune != null || s1 != null || s2 != null) {
            sender.sendMessage(Component.text("Held piece sockets", NamedTextColor.AQUA));
            if (rune != null) sender.sendMessage(socketLine("Rune", RuneType.byId(rune) != null ? RuneType.byId(rune).display() : rune));
            if (s1 != null) sender.sendMessage(socketLine("Stone I", stoneName(s1)));
            if (s2 != null) sender.sendMessage(socketLine("Stone II", stoneName(s2)));
        }
    }

    private static Component socketLine(String slot, String name) {
        return Component.text("  " + slot + ": ", NamedTextColor.GRAY).append(Component.text(name, NamedTextColor.WHITE));
    }

    private static String stoneName(String id) {
        StoneStat s = StoneStat.byId(id);
        return s != null ? s.display() : id;
    }

    private void hud(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Players only.", NamedTextColor.YELLOW));
            return;
        }
        boolean nowOn;
        if (args.length >= 2) {
            nowOn = args[1].equalsIgnoreCase("on");
            if (hud.isEnabled(player.getUniqueId()) != nowOn) hud.toggle(player);
        } else {
            nowOn = hud.toggle(player);
        }
        sender.sendMessage(Component.text("Rune HUD " + (nowOn ? "enabled." : "disabled."),
                nowOn ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
        if (nowOn) hud.update(player);
    }

    private void list(CommandSender sender) {
        sender.sendMessage(Component.text("Armor Runes (by family):", NamedTextColor.LIGHT_PURPLE));
        for (RuneFamily fam : RuneFamily.values()) {
            StringBuilder sb = new StringBuilder();
            for (RuneType r : RuneType.values()) {
                if (r.family() != fam) continue;
                if (sb.length() > 0) sb.append(", ");
                sb.append(r.id());
            }
            sender.sendMessage(Component.text("  " + fam.display() + ": ", fam.color())
                    .append(Component.text(sb.toString(), NamedTextColor.GRAY)));
        }
        sender.sendMessage(Component.text("Armor Stones:", NamedTextColor.AQUA));
        for (StoneStat s : StoneStat.values()) {
            sender.sendMessage(Component.text("  " + s.id() + " ", NamedTextColor.GRAY)
                    .append(Component.text(s.display(), NamedTextColor.WHITE))
                    .append(Component.text(" — " + s.desc() + " (max " + s.format(s.defCap()) + ", " + s.restrictionLabel() + ")",
                            NamedTextColor.DARK_GRAY)));
        }
    }

    private void remove(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Players only — hold the armour piece.", NamedTextColor.YELLOW));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(Component.text("Usage: /rune remove <rune|stone1|stone2|stones>", NamedTextColor.YELLOW));
            return;
        }
        SocketService.RemoveTarget target = switch (args[1].toLowerCase(Locale.ROOT)) {
            case "rune" -> SocketService.RemoveTarget.RUNE;
            case "stone1" -> SocketService.RemoveTarget.STONE1;
            case "stone2" -> SocketService.RemoveTarget.STONE2;
            case "stones" -> SocketService.RemoveTarget.ALL_STONES;
            default -> null;
        };
        if (target == null) {
            sender.sendMessage(Component.text("Unknown target — use rune, stone1, stone2, or stones.", NamedTextColor.RED));
            return;
        }
        SocketService.Result r = sockets.remove(player, target);
        sender.sendMessage(Component.text(r.message(), r.ok() ? NamedTextColor.GREEN : NamedTextColor.RED));
    }

    private void give(CommandSender sender, String[] args) {
        if (!admin(sender)) {
            sender.sendMessage(Component.text("You don't have permission for /rune give.", NamedTextColor.RED));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(Component.text("Usage: /rune give <rune_id|stone_id> [player]", NamedTextColor.YELLOW));
            return;
        }
        String id = args[1].toLowerCase(Locale.ROOT);
        CustomItemDef def = registry.get(id);
        if (def == null || !(RuneType.isRuneId(id) || StoneStat.isStoneId(id))) {
            sender.sendMessage(Component.text("Unknown rune/stone: " + id + " (see /rune list).", NamedTextColor.RED));
            return;
        }
        Player target;
        if (args.length >= 3) {
            target = Bukkit.getPlayerExact(args[2]);
            if (target == null) {
                sender.sendMessage(Component.text("Player not found: " + args[2], NamedTextColor.RED));
                return;
            }
        } else if (sender instanceof Player self) {
            target = self;
        } else {
            sender.sendMessage(Component.text("Console must specify a player.", NamedTextColor.YELLOW));
            return;
        }
        ItemStack stack = registry.create(id, 1);
        if (stack == null) {
            sender.sendMessage(Component.text("Could not build " + id + ".", NamedTextColor.RED));
            return;
        }
        target.getInventory().addItem(stack).values()
                .forEach(s -> target.getWorld().dropItemNaturally(target.getLocation(), s));
        sender.sendMessage(Component.text("Gave " + id + " to " + target.getName() + ".", NamedTextColor.GREEN));
    }

    private void help(CommandSender sender, String label) {
        sender.sendMessage(Component.text("/" + label + " — Armor Runes & Stones:", NamedTextColor.LIGHT_PURPLE));
        sender.sendMessage(Component.text("  info · hud [on|off] · list", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("  remove <rune|stone1|stone2|stones>", NamedTextColor.GRAY));
        if (admin(sender)) sender.sendMessage(Component.text("  give <id> [player]  (admin)", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("Socket at an anvil: armour + a rune/stone.", NamedTextColor.DARK_GRAY));
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String[] args) {
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(List.of("info", "hud", "list", "remove"));
            if (admin(sender)) subs.add("give");
            return prefix(subs, args[0]);
        }
        if (args.length == 2) {
            if (args[0].equalsIgnoreCase("hud")) return prefix(List.of("on", "off"), args[1]);
            if (args[0].equalsIgnoreCase("remove")) return prefix(List.of("rune", "stone1", "stone2", "stones"), args[1]);
            if (args[0].equalsIgnoreCase("give") && admin(sender)) {
                List<String> ids = new ArrayList<>();
                for (RuneType r : RuneType.values()) ids.add(r.id());
                for (StoneStat s : StoneStat.values()) ids.add(s.id());
                return prefix(ids, args[1]);
            }
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("give") && admin(sender)) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) names.add(p.getName());
            return prefix(names, args[2]);
        }
        return List.of();
    }

    private static List<String> prefix(List<String> options, String p) {
        String lp = p.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String o : options) if (o.toLowerCase(Locale.ROOT).startsWith(lp)) out.add(o);
        return out;
    }
}
