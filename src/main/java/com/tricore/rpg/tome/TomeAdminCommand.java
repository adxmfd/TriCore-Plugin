package com.tricore.rpg.tome;

import com.tricore.item.CustomItemDef;
import com.tricore.item.CustomItemFactory;
import com.tricore.item.CustomItemRegistry;
import com.tricore.item.ItemColors;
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

/**
 * {@code /tome <give|apply|remove|list|inspect>} — the R2 dev surface for the Tome system. It lets an admin give a
 * physical Tome and (the checkpoint shortcut) attach/remove a Tome's ability directly on the held item, so the
 * redesigned dispatch can be feel-tested in-game before the Smithing-Table application UX arrives in R3. The
 * physical/craft application is deliberately NOT built here (that's R3); this drives {@link TomeService}, the same
 * seam R3 will reuse.
 */
public final class TomeAdminCommand implements CommandExecutor, TabCompleter {

    private static final int MAX_GIVE = 64;

    private final CustomItemRegistry registry;
    private final TomeService tomes;

    public TomeAdminCommand(CustomItemRegistry registry, TomeService tomes) {
        this.registry = registry;
        this.tomes = tomes;
    }

    private static boolean allowed(CommandSender s) {
        return s.hasPermission("tricore.tome.admin")
                || s.hasPermission("tricore.dungeon.admin")
                || s.hasPermission("tricore.item.admin")
                || s.hasPermission("tricore.admin")
                || s.isOp();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!allowed(sender)) {
            sender.sendMessage(Component.text("You don't have permission for /tome.", NamedTextColor.RED));
            return true;
        }
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "give" -> give(sender, args);
            case "apply" -> apply(sender, args);
            case "remove" -> remove(sender);
            case "list" -> list(sender);
            case "inspect" -> inspect(sender);
            default -> help(sender, label);
        }
        return true;
    }

    private void give(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(Component.text("Usage: /tome give <tome_id> [player]", NamedTextColor.YELLOW));
            return;
        }
        String id = args[1];
        CustomItemDef def = registry.get(id);
        if (def == null || !id.startsWith("tome_")) {
            sender.sendMessage(Component.text("Unknown tome: " + id + " (see /tome list).", NamedTextColor.RED));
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
        var leftover = target.getInventory().addItem(stack);
        leftover.values().forEach(s -> target.getWorld().dropItemNaturally(target.getLocation(), s));
        sender.sendMessage(Component.text("Gave ", NamedTextColor.GREEN)
                .append(Component.text(id, ItemColors.forId(id, null)))
                .append(Component.text(" to " + target.getName() + ".", NamedTextColor.GREEN)));
    }

    private void apply(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Players only — hold the weapon to enchant.", NamedTextColor.YELLOW));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(Component.text("Usage: /tome apply <tome_id>  (hold the weapon in your main hand)",
                    NamedTextColor.YELLOW));
            return;
        }
        TomeService.Result r = tomes.apply(player, args[1]);
        sender.sendMessage(Component.text(r.message(), r.ok() ? NamedTextColor.GREEN : NamedTextColor.RED));
    }

    private void remove(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Players only — hold the item.", NamedTextColor.YELLOW));
            return;
        }
        TomeService.Result r = tomes.remove(player);
        sender.sendMessage(Component.text(r.message(), r.ok() ? NamedTextColor.GREEN : NamedTextColor.RED));
    }

    private void list(CommandSender sender) {
        sender.sendMessage(Component.text("Tomes:", NamedTextColor.AQUA));
        boolean any = false;
        for (CustomItemDef def : registry.all()) {
            if (!def.id().startsWith("tome_")) continue;
            any = true;
            sender.sendMessage(Component.text("  " + def.id() + "  ", NamedTextColor.GRAY)
                    .append(Component.text(def.nameMini(), ItemColors.TOME))
                    .append(Component.text("  → ability=" + def.abilityId(), NamedTextColor.DARK_GRAY)));
        }
        if (!any) sender.sendMessage(Component.text("  (none registered)", NamedTextColor.DARK_GRAY));
    }

    private void inspect(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Players only — hold an item.", NamedTextColor.YELLOW));
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        CustomItemFactory f = registry.factory();
        String ability = f.abilityId(hand);
        String tome = f.tomeId(hand);
        if (ability == null && tome == null) {
            sender.sendMessage(Component.text("Held item has no Tome (no ability_id/tome_id).", NamedTextColor.DARK_GRAY));
            return;
        }
        sender.sendMessage(Component.text("Held item Tome:", NamedTextColor.AQUA));
        if (tome != null) sender.sendMessage(Component.text("  tome_id: " + tome, NamedTextColor.GRAY));
        if (ability != null) sender.sendMessage(Component.text("  ability_id: " + ability, NamedTextColor.GRAY));
    }

    private void help(CommandSender sender, String label) {
        sender.sendMessage(Component.text("/" + label + " — Tome dev admin (R2):", NamedTextColor.AQUA));
        sender.sendMessage(Component.text("  give <tome_id> [player]", NamedTextColor.GRAY));
        sender.sendMessage(Component.text("  apply <tome_id>", NamedTextColor.GRAY)
                .append(Component.text("  — attach to the weapon in your hand", NamedTextColor.DARK_GRAY)));
        sender.sendMessage(Component.text("  remove", NamedTextColor.GRAY)
                .append(Component.text("  — strip the Tome from your held item", NamedTextColor.DARK_GRAY)));
        sender.sendMessage(Component.text("  list · inspect", NamedTextColor.GRAY));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!allowed(sender)) return List.of();
        if (args.length == 1) {
            return prefix(List.of("give", "apply", "remove", "list", "inspect"), args[0]);
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("give") || args[0].equalsIgnoreCase("apply"))) {
            List<String> ids = new ArrayList<>();
            for (CustomItemDef def : registry.all()) if (def.id().startsWith("tome_")) ids.add(def.id());
            return prefix(ids, args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("give")) {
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
