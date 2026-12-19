package com.tricore.rpg.testkit;

import com.tricore.rpg.style.WeaponStyle;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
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

/**
 * {@code /weapontest} ({@code /wtest}) — admin tool to inspect + obtain every weapon archetype with every Weapon
 * Style, Tome, and tier. Opens the {@link WeaponCatalogMenu} with no args, or gives an exact combo / a full dump on
 * demand. Gated by {@code tricore.weapontest}. Builds through {@link WeaponForge} (the real services).
 */
public final class WeaponTestCommand implements CommandExecutor, TabCompleter {

    private static final String PERM = "tricore.weapontest";
    private final WeaponForge forge;

    public WeaponTestCommand(WeaponForge forge) {
        this.forge = forge;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Players only.");
            return true;
        }
        if (!p.hasPermission(PERM)) {
            p.sendMessage("§cYou don't have permission.");
            return true;
        }
        String sub = args.length == 0 ? "gui" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "gui", "catalog" -> WeaponCatalogMenu.openRoot(p, forge);
            case "uniques" -> {
                for (String id : WeaponForge.BOSS_UNIQUES) giveOne(p, forge.bossUnique(id));
                p.sendMessage("§b[WeaponTest] §fGave all boss-unique weapons.");
            }
            case "all" -> {
                if (args.length >= 2) {
                    VanillaWeaponCategory cat = family(args[1]);
                    if (cat == null) { p.sendMessage("§cUnknown archetype '" + args[1] + "'."); return true; }
                    WeaponCatalogMenu.giveAll(p, forge, cat);
                } else {
                    for (VanillaWeaponCategory cat : VanillaWeaponCategory.values()) WeaponCatalogMenu.giveAll(p, forge, cat);
                }
            }
            case "give" -> doGive(p, args);
            default -> help(p);
        }
        return true;
    }

    private void doGive(Player p, String[] args) {
        if (args.length < 2) { help(p); return; }
        VanillaWeaponCategory cat = family(args[1]);
        if (cat == null) { p.sendMessage("§cUnknown archetype '" + args[1] + "'. Try: §f" + families()); return; }
        WeaponStyle style = null;
        WeaponTier tier = null;
        String tome = null;
        String tome2 = null;
        for (int i = 2; i < args.length; i++) {
            String[] kv = args[i].split("=", 2);
            if (kv.length != 2) continue;
            String k = kv[0].toLowerCase(Locale.ROOT), v = kv[1].toLowerCase(Locale.ROOT);
            switch (k) {
                case "style" -> style = styleById(v);
                case "tier" -> tier = tierById(v);
                case "tome" -> tome = normalizeTome(v);
                case "tome2" -> tome2 = normalizeTome(v);
            }
        }
        ItemStack it = forge.build(cat, style, tome, tome2, tier);
        if (it == null) {
            p.sendMessage("§c[WeaponTest] That combination is invalid — e.g. a style-restricted Tome on the wrong "
                    + "style, a duplicate Tome, or two Tomes sharing the same activation (a weapon can't hold both).");
            return;
        }
        giveOne(p, it);
        p.sendMessage("§b[WeaponTest] §fGave a " + cat.name().toLowerCase(Locale.ROOT)
                + (style != null ? " · " + style.id() : "") + (tome != null ? " · " + tome : "")
                + (tome2 != null ? " + " + tome2 : "") + (tier != null ? " · " + tier.id() : "") + ".");
    }

    private void giveOne(Player p, ItemStack it) {
        if (it == null) return;
        p.getInventory().addItem(it).values().forEach(rem -> p.getWorld().dropItemNaturally(p.getLocation(), rem));
    }

    private void help(Player p) {
        p.sendMessage("§b/weapontest §7— open the catalog GUI");
        p.sendMessage("§b/weapontest give <archetype> [style=..] [tome=..] [tome2=..] [tier=forged|tempered|masterwork]");
        p.sendMessage("§7  tome + tome2 = the two slots (must use different activations — SWORD/AXE/SPEAR/MACE only)");
        p.sendMessage("§b/weapontest all [archetype] §7· §b/weapontest uniques");
        p.sendMessage("§7archetypes: §f" + families());
    }

    private static VanillaWeaponCategory family(String s) {
        try {
            return VanillaWeaponCategory.valueOf(s.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static WeaponStyle styleById(String id) {
        for (WeaponStyle s : WeaponStyle.values()) if (s.id().equalsIgnoreCase(id)) return s;
        return null;
    }

    private static WeaponTier tierById(String id) {
        for (WeaponTier t : WeaponTier.values()) if (t.id().equalsIgnoreCase(id)) return t;
        return null;
    }

    /** Accept a bare ability name or a full {@code tome_*}/{@code bossunique_*} id (case-insensitive). */
    private static String normalizeTome(String v) {
        return v.startsWith("tome_") || v.startsWith("bossunique_") ? v : "tome_" + v;
    }

    private static String families() {
        List<String> out = new ArrayList<>();
        for (VanillaWeaponCategory c : VanillaWeaponCategory.values()) out.add(c.name().toLowerCase(Locale.ROOT));
        return String.join(", ", out);
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : new String[]{"gui", "give", "all", "uniques"}) if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("give") || args[0].equalsIgnoreCase("all"))) {
            for (VanillaWeaponCategory c : VanillaWeaponCategory.values()) {
                String n = c.name().toLowerCase(Locale.ROOT);
                if (n.startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(n);
            }
        } else if (args.length >= 3 && args[0].equalsIgnoreCase("give")) {
            String cur = args[args.length - 1].toLowerCase(Locale.ROOT);
            for (String pfx : new String[]{"style=", "tome=", "tome2=", "tier="}) if (pfx.startsWith(cur) || cur.isEmpty()) out.add(pfx);
            if (cur.startsWith("tier=")) for (WeaponTier t : WeaponTier.values()) out.add("tier=" + t.id());
            if (cur.startsWith("tome2=")) for (String t : WeaponForge.TOMES) out.add("tome2=" + t);
            else if (cur.startsWith("tome=")) for (String t : WeaponForge.TOMES) out.add("tome=" + t);
            if (cur.startsWith("style=")) for (WeaponStyle s : WeaponStyle.values()) if (!s.isStandard()) out.add("style=" + s.id());
        }
        return out;
    }
}
