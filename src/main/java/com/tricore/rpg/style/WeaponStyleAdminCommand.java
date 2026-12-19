package com.tricore.rpg.style;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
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
 * {@code /wstyle <apply|remove|list|inspect>} — the R2.6 dev surface for the Weapon Style system. It applies a style
 * to the weapon in your main hand, removes it, or reports the style currently stamped there — so Style ↔ Tome
 * combinations can be feel-tested in-game before the deliberate survival application mechanic arrives later. Drives
 * {@link WeaponStyleService} (the same seam that mechanic will reuse).
 */
public final class WeaponStyleAdminCommand implements CommandExecutor, TabCompleter {

    private final WeaponStyleService styles;

    public WeaponStyleAdminCommand(WeaponStyleService styles) {
        this.styles = styles;
    }

    private static boolean allowed(CommandSender s) {
        return s.hasPermission("tricore.style.admin")
                || s.hasPermission("tricore.dungeon.admin")
                || s.hasPermission("tricore.item.admin")
                || s.hasPermission("tricore.admin")
                || s.isOp();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!allowed(sender)) {
            sender.sendMessage(Component.text("You don't have permission for /wstyle.", NamedTextColor.RED));
            return true;
        }
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "apply", "set" -> apply(sender, args);
            case "remove", "clear" -> remove(sender);
            case "list" -> list(sender);
            case "inspect" -> inspect(sender);
            default -> help(sender, label);
        }
        return true;
    }

    private void apply(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Players only — hold the weapon to style.", NamedTextColor.YELLOW));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(Component.text("Usage: /wstyle apply <style>  (hold the weapon in your main hand)",
                    NamedTextColor.YELLOW));
            return;
        }
        WeaponStyle style = WeaponStyle.fromId(args[1]);
        if (style == null) {
            sender.sendMessage(Component.text("Unknown style: " + args[1] + " (see /wstyle list).", NamedTextColor.RED));
            return;
        }
        WeaponStyleService.Result r = styles.apply(player, style);
        sender.sendMessage(Component.text(r.message(), r.ok() ? NamedTextColor.GREEN : NamedTextColor.RED));
    }

    private void remove(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Players only — hold the weapon.", NamedTextColor.YELLOW));
            return;
        }
        WeaponStyleService.Result r = styles.remove(player);
        sender.sendMessage(Component.text(r.message(), r.ok() ? NamedTextColor.GREEN : NamedTextColor.RED));
    }

    private void list(CommandSender sender) {
        sender.sendMessage(Component.text("Weapon Styles:", NamedTextColor.AQUA));
        for (WeaponStyle s : WeaponStyle.values()) {
            sender.sendMessage(Component.text("  " + s.id(), NamedTextColor.GRAY)
                    .append(Component.text("  " + s.displayName(), NamedTextColor.WHITE))
                    .append(Component.text("  (" + s.baseCategory().name().toLowerCase(Locale.ROOT)
                            + (s.isStandard() ? ", standard)" : ")"), NamedTextColor.DARK_GRAY)));
        }
    }

    private void inspect(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Players only — hold a weapon.", NamedTextColor.YELLOW));
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        WeaponStyle style = styles.styleOf(hand);
        if (style == null) {
            sender.sendMessage(Component.text("Held weapon has no Weapon Style (plain vanilla behaviour).",
                    NamedTextColor.DARK_GRAY));
            return;
        }
        sender.sendMessage(Component.text("Held weapon style: ", NamedTextColor.AQUA)
                .append(Component.text(style.displayName() + " (" + style.id() + ")", NamedTextColor.WHITE)));
    }

    private void help(CommandSender sender, String label) {
        sender.sendMessage(Component.text("/" + label + " — Weapon Style dev admin (R2.6):", NamedTextColor.AQUA));
        sender.sendMessage(Component.text("  apply <style>", NamedTextColor.GRAY)
                .append(Component.text("  — set the style of the weapon in your hand", NamedTextColor.DARK_GRAY)));
        sender.sendMessage(Component.text("  remove", NamedTextColor.GRAY)
                .append(Component.text("  — reset to standard", NamedTextColor.DARK_GRAY)));
        sender.sendMessage(Component.text("  list · inspect", NamedTextColor.GRAY));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!allowed(sender)) return List.of();
        if (args.length == 1) {
            return prefix(List.of("apply", "remove", "list", "inspect"), args[0]);
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("apply") || args[0].equalsIgnoreCase("set"))) {
            List<String> ids = new ArrayList<>();
            for (WeaponStyle s : WeaponStyle.values()) ids.add(s.id());
            return prefix(ids, args[1]);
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
