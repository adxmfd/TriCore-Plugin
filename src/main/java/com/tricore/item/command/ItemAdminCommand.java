package com.tricore.item.command;

import com.tricore.item.CanonItems;
import com.tricore.item.CustomItemDef;
import com.tricore.item.CustomItemFactory;
import com.tricore.item.CustomItemRegistry;
import com.tricore.item.ItemColors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /tricore item <give|list|inspect>} — the admin surface for the custom-item framework (Phase 1 /
 * Milestone A part 1). A nested delegate of {@link com.tricore.command.TriCoreCommand}, mirroring the Monument /
 * Faction sub-dispatch shape. Constructed only when {@code modules.dungeon} is enabled (else {@code /tricore
 * item} reports the module as disabled).
 *
 * <p>{@code /tricore} itself is gated on {@code tricore.admin} at the command level (like every other
 * {@code /tricore} subcommand), so a full TriCore admin reaches this surface. On top of that, access is granted
 * by {@code tricore.item.admin} <b>or</b> {@code tricore.dungeon.admin} (or op) — so a setup can hand item/dungeon
 * staff the dedicated grant. {@code tricore.admin} is accepted here too, for consistency with the rest of
 * {@code /tricore} (otherwise a full admin who can run every other subcommand would be denied this one).
 *
 * <ul>
 *   <li>{@code give <id> [amount] [player]} — mint a fresh, PDC-stamped canon item (or the real vanilla
 *       {@code netherite_upgrade_template}) into a player's inventory, dropping any overflow at their feet.</li>
 *   <li>{@code list [filter]} — list every registered canon id (optionally substring-filtered) with its
 *       rarity-coloured name and base material.</li>
 *   <li>{@code inspect} — dump the TriCore PDC identity of the held item (id / rarity / class / archetype),
 *       the pack-independent way to confirm an item round-trips (give → relog → inspect).</li>
 * </ul>
 */
public final class ItemAdminCommand {

    /** A sane upper bound on a single give so a typo can't flood a player with millions of items. */
    private static final int MAX_GIVE = 6400;

    private final CustomItemRegistry registry;

    public ItemAdminCommand(CustomItemRegistry registry) {
        this.registry = registry;
    }

    private static boolean allowed(CommandSender sender) {
        return sender.hasPermission("tricore.item.admin")
                || sender.hasPermission("tricore.dungeon.admin")
                || sender.hasPermission("tricore.admin")
                || sender.isOp();
    }

    /** Dispatch {@code /tricore item <args…>} (args already stripped of the leading {@code item}). */
    public void handle(CommandSender sender, String[] args) {
        if (!allowed(sender)) {
            sender.sendMessage(Component.text("You don't have permission for /tricore item.", NamedTextColor.RED));
            return;
        }
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "give" -> give(sender, args);
            case "list" -> list(sender, args);
            case "inspect" -> inspect(sender);
            default -> help(sender);
        }
    }

    // ------------------------------------------------------------------ give

    private void give(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(Component.text("Usage: /tricore item give <id> [amount] [player]", NamedTextColor.YELLOW));
            return;
        }
        String id = args[1];

        // [amount] and [player] are both optional and order-fixed (amount before player). A numeric third arg
        // is the amount; a non-numeric third arg is the player (amount defaults to 1).
        int amount = 1;
        String targetName = null;
        if (args.length >= 3) {
            if (args[2].matches("\\d+")) {
                // A numeric third token is always the amount — clamp it. Parse as long and cap on overflow so a
                // huge typo (beyond int/long range) can never fall through and be misread as a player name.
                long v;
                try {
                    v = Long.parseLong(args[2]);
                } catch (NumberFormatException overflow) {
                    v = MAX_GIVE;
                }
                amount = (int) Math.max(1L, Math.min(v, MAX_GIVE));
                if (args.length >= 4) targetName = args[3];
            } else {
                targetName = args[2];
            }
        }

        Player target;
        if (targetName != null) {
            target = Bukkit.getPlayerExact(targetName);
            if (target == null) {
                sender.sendMessage(Component.text("Player not found: " + targetName, NamedTextColor.RED));
                return;
            }
        } else if (sender instanceof Player self) {
            target = self;
        } else {
            sender.sendMessage(Component.text("Console must specify a player: /tricore item give <id> [amount] <player>",
                    NamedTextColor.YELLOW));
            return;
        }

        ItemStack stack;
        Component label;
        if (id.equalsIgnoreCase(CanonItems.NETHERITE_TEMPLATE_ID)) {
            // The REAL vanilla template — never minted/stamped (items.md §B.4; only its acquisition moves later).
            stack = new ItemStack(CanonItems.NETHERITE_TEMPLATE_MATERIAL, amount);
            label = Component.text(CanonItems.NETHERITE_TEMPLATE_ID + " (vanilla)", NamedTextColor.GRAY);
        } else {
            CustomItemDef def = registry.get(id);
            if (def == null) {
                sender.sendMessage(Component.text("Unknown item id: " + id, NamedTextColor.RED));
                sender.sendMessage(Component.text("  See /tricore item list [filter].", NamedTextColor.DARK_GRAY));
                return;
            }
            stack = registry.create(def.id(), amount);
            label = Component.text(def.id(), ItemColors.forId(def.id(), null));
        }

        var leftover = target.getInventory().addItem(stack);
        // Full inventory → drop the overflow at the target's feet so nothing is silently lost.
        leftover.values().forEach(s -> target.getWorld().dropItemNaturally(target.getLocation(), s));

        sender.sendMessage(Component.text("Gave ", NamedTextColor.GREEN)
                .append(Component.text(amount + "× ", NamedTextColor.WHITE))
                .append(label)
                .append(Component.text(" to " + target.getName() + ".", NamedTextColor.GREEN)));
        if (target != sender) {
            target.sendMessage(Component.text("You received " + amount + "× ", NamedTextColor.GRAY)
                    .append(label).append(Component.text(".", NamedTextColor.GRAY)));
        }
    }

    // ------------------------------------------------------------------ list

    private void list(CommandSender sender, String[] args) {
        String filter = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : null;
        List<CustomItemDef> defs = new ArrayList<>(registry.all());
        int shown = 0;
        sender.sendMessage(Component.text("Canon items" + (filter != null ? " matching \"" + filter + "\"" : "")
                + " (" + registry.size() + " registered):", NamedTextColor.AQUA));
        for (CustomItemDef def : defs) {
            if (filter != null && !def.id().toLowerCase(Locale.ROOT).contains(filter)
                    && !def.nameMini().toLowerCase(Locale.ROOT).contains(filter)) {
                continue;
            }
            sender.sendMessage(Component.text("  " + def.id() + "  ", NamedTextColor.GRAY)
                    .append(Component.text(def.nameMini(), ItemColors.forId(def.id(), null)))
                    .append(Component.text("  ["
                            + (def.abilityId() != null ? "ability=" + def.abilityId() + ", " : "")
                            + (def.itemClass() != null ? def.itemClass() + ", " : "")
                            + def.material().name().toLowerCase(Locale.ROOT) + "]", NamedTextColor.DARK_GRAY)));
            shown++;
        }
        // The real vanilla netherite template is a known give id but not a minted registry def.
        if (filter == null || CanonItems.NETHERITE_TEMPLATE_ID.contains(filter)) {
            sender.sendMessage(Component.text("  " + CanonItems.NETHERITE_TEMPLATE_ID + "  ", NamedTextColor.GRAY)
                    .append(Component.text("Netherite Upgrade Smithing Template", NamedTextColor.WHITE))
                    .append(Component.text("  [vanilla real item — not minted]", NamedTextColor.DARK_GRAY)));
            shown++;
        }
        if (shown == 0) {
            sender.sendMessage(Component.text("  (no items match)", NamedTextColor.DARK_GRAY));
        }
    }

    // ------------------------------------------------------------------ inspect

    private void inspect(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Hold an item to inspect — players only.", NamedTextColor.YELLOW));
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand.getType().isAir()) {
            sender.sendMessage(Component.text("Hold an item in your main hand to inspect it.", NamedTextColor.YELLOW));
            return;
        }
        CustomItemFactory f = registry.factory();
        String itemId = f.itemId(hand);
        String ability = f.abilityId(hand);
        String tome = f.tomeId(hand);
        String tier = f.itemTier(hand);
        String cls = f.itemClass(hand);
        String arch = f.weaponArchetype(hand);

        sender.sendMessage(Component.text("Item inspect:", NamedTextColor.AQUA));
        sender.sendMessage(row("material", hand.getType().name().toLowerCase(Locale.ROOT)));
        // A tome'd vanilla item has NO item_id but DOES have ability_id — so we report on any TriCore PDC, not
        // just item_id (redesign: identity keys off ability_id/tome_id for tome-carrying vanilla gear).
        if (itemId == null && ability == null && tome == null && tier == null && cls == null && arch == null) {
            sender.sendMessage(Component.text("  no TriCore PDC — not a TriCore/tome'd item.",
                    NamedTextColor.DARK_GRAY));
            return;
        }
        if (itemId != null) sender.sendMessage(row("item_id", itemId));
        if (ability != null) sender.sendMessage(row("ability_id", ability));
        if (tome != null) sender.sendMessage(row("tome_id", tome));
        if (tier != null) sender.sendMessage(row("item_tier", tier));
        if (cls != null) sender.sendMessage(row("class", cls));
        if (arch != null) sender.sendMessage(row("archetype", arch));
        if (itemId != null) {
            boolean known = registry.contains(itemId);
            sender.sendMessage(Component.text("  registry: ", NamedTextColor.GRAY)
                    .append(known
                            ? Component.text("known canon id ✔", NamedTextColor.GREEN)
                            : Component.text("unrecognised id (foreign/legacy)", NamedTextColor.YELLOW)));
        }
    }

    private static Component row(String key, String value) {
        return Component.text("  " + key + ": ", NamedTextColor.GRAY)
                .append(Component.text(value, NamedTextColor.WHITE));
    }

    // ------------------------------------------------------------------ help + tab

    private void help(CommandSender sender) {
        sender.sendMessage(Component.text("/tricore item — custom-item admin:", NamedTextColor.AQUA));
        sender.sendMessage(Component.text("  give <id> [amount] [player]", NamedTextColor.GRAY)
                .append(Component.text(" — mint a canon item", NamedTextColor.DARK_GRAY)));
        sender.sendMessage(Component.text("  list [filter]", NamedTextColor.GRAY)
                .append(Component.text(" — list registered canon ids", NamedTextColor.DARK_GRAY)));
        sender.sendMessage(Component.text("  inspect", NamedTextColor.GRAY)
                .append(Component.text(" — dump the held item's PDC identity", NamedTextColor.DARK_GRAY)));
    }

    /** Tab completion for {@code /tricore item …} (args already stripped of the leading {@code item}). */
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (!allowed(sender)) return List.of();
        if (args.length == 1) {
            return prefixFilter(List.of("give", "list", "inspect"), args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
            List<String> ids = new ArrayList<>();
            for (CustomItemDef def : registry.all()) ids.add(def.id());
            ids.add(CanonItems.NETHERITE_TEMPLATE_ID);
            return prefixFilter(ids, args[1]);
        }
        // A player name is valid as the 3rd token (give <id> <player>) or the 4th (give <id> <amount> <player>).
        if (args[0].equalsIgnoreCase("give") && (args.length == 3 || args.length == 4)) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) names.add(p.getName());
            return prefixFilter(names, args[args.length - 1]);
        }
        return List.of();
    }

    private static List<String> prefixFilter(List<String> options, String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String o : options) {
            if (o.toLowerCase(Locale.ROOT).startsWith(p)) out.add(o);
        }
        return out;
    }
}
