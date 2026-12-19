package com.tricore.rpg.testkit;

import com.tricore.gui.Menu;
import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.style.WeaponStyle;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;
import java.util.Locale;

/**
 * The weapon-test catalog GUI ({@code testkit}): browse every archetype, then its Weapon Styles, Tomes, tiers, and
 * boss uniques, and click any entry to receive that exact composed weapon. Purely an admin/inspection tool; the
 * items are built by {@link WeaponForge} through the real services so they behave identically to earned gear.
 */
public final class WeaponCatalogMenu {

    private WeaponCatalogMenu() {}

    private static final Material[] ICONS = {
            Material.NETHERITE_SWORD, Material.NETHERITE_AXE, Material.BOW, Material.CROSSBOW,
            Material.TRIDENT, Material.MACE, Material.SHIELD};

    public static void openRoot(Player p, WeaponForge forge) {
        Menu menu = new Menu(Component.text("Weapon Test — Archetypes", NamedTextColor.AQUA)
                .decoration(TextDecoration.ITALIC, false), 4);
        int slot = 10;
        for (VanillaWeaponCategory cat : VanillaWeaponCategory.values()) {
            ItemStack icon = label(forge.baseMaterial(cat), "§b" + cap(cat.name()),
                    List.of("§7" + forge.stylesFor(cat).size() + " styles · " + forge.tomesFor(cat).size() + " tomes",
                            "§eClick to browse this archetype"));
            menu.set(slot++, icon, e -> openFamily(p, forge, cat));
            if (slot == 17) slot = 19;
        }
        menu.set(31, label(Material.NETHER_STAR, "§d§lBoss Uniques", List.of("§7Give all boss-unique weapons")),
                e -> { for (String id : WeaponForge.BOSS_UNIQUES) give(p, forge.bossUnique(id)); p.closeInventory(); });
        menu.fillEmpty(filler());
        menu.open(p);
    }

    public static void openFamily(Player p, WeaponForge forge, VanillaWeaponCategory cat) {
        Menu menu = new Menu(Component.text("Weapon Test — " + cap(cat.name()), NamedTextColor.AQUA)
                .decoration(TextDecoration.ITALIC, false), 6);
        int slot = 0;

        // Base + styles
        menu.set(slot++, tagged(forge.build(cat, null, null, null), "§fStandard " + cap(cat.name()),
                List.of("§7Plain vanilla base weapon")), e -> give(p, forge.build(cat, null, null, null)));
        for (WeaponStyle style : forge.stylesFor(cat)) {
            ItemStack it = forge.build(cat, style, null, WeaponTier.NETHERITE);
            if (it == null) continue;
            menu.set(slot++, tagged(it, "§b" + style.displayName() + " §7(style)",
                    List.of("§7Weapon Style — fixed vanilla tradeoffs", "§eClick to receive")),
                    e -> give(p, forge.build(cat, style, null, WeaponTier.NETHERITE)));
        }

        // Dual-Tome combos (R8 two-slot) — representative pairs whose two abilities use DIFFERENT activations, so a
        // single weapon can legitimately hold both. Families whose tomes all share one trigger (bow/crossbow/trident/
        // shield) show none here — the pairing rule (no two tomes on one weapon may share an activation) forbids it.
        int dualSlot = 9;
        List<String[]> combos = representativeDualCombos(forge, cat, 8);
        if (combos.isEmpty()) {
            menu.set(dualSlot, label(Material.BOOK, "§8No dual-Tome combos",
                    List.of("§7This family's Tomes all use the same", "§7activation, so a weapon holds only one.")), e -> {});
        }
        for (String[] pair : combos) {
            ItemStack it = forge.build(cat, null, pair[0], pair[1], null);
            if (it == null) continue;
            Ability a1 = forge.abilityOf(pair[0]);
            Ability a2 = forge.abilityOf(pair[1]);
            String n1 = a1 != null ? a1.displayName() : pair[0];
            String n2 = a2 != null ? a2.displayName() : pair[1];
            final String pa = pair[0], pb = pair[1];
            menu.set(dualSlot++, tagged(it, "§d" + n1 + " §7+ §d" + n2,
                    List.of("§7Two-Tome combo — both slots", "§7" + pair[0] + " + " + pair[1], "§eClick to receive")),
                    e -> give(p, forge.build(cat, null, pa, pb, null)));
            if (dualSlot > 17) break;
        }

        // Tiers on the plain base
        slot = 18;
        for (WeaponTier tier : new WeaponTier[]{WeaponTier.FORGED, WeaponTier.TEMPERED, WeaponTier.MASTERWORK}) {
            ItemStack it = forge.build(cat, null, null, tier);
            if (it == null) continue;
            menu.set(slot++, tagged(it, "§6" + tier.displayName() + " §7(tier)",
                    List.of("§7Post-Netherite tier on the base weapon", "§eClick to receive")),
                    e -> give(p, forge.build(cat, null, null, tier)));
        }

        // Tomes (each on a base weapon)
        slot = 27;
        for (String tomeId : forge.tomesFor(cat)) {
            ItemStack it = forge.build(cat, null, tomeId, null);
            if (it == null) continue;
            Ability a = forge.abilityOf(tomeId);
            String aName = a != null ? a.displayName() : tomeId;
            menu.set(slot++, tagged(it, "§a" + aName + " §7(" + tomeId + ")",
                    List.of("§7Tome ability on a " + cap(cat.name()).toLowerCase(Locale.ROOT),
                            a != null ? "§7Indicator colour: " + colourNote(a) : "§7",
                            "§eClick to receive")),
                    e -> give(p, forge.build(cat, null, tomeId, null)));
            if (slot == 45) break;
        }

        // Boss uniques for this family
        for (String id : WeaponForge.BOSS_UNIQUES) {
            if (!forge.familiesOf(id).contains(cat)) continue;
            menu.set(slot++, label(Material.NETHER_STAR, "§d" + id, List.of("§7Boss-unique weapon", "§eClick to receive")),
                    e -> give(p, forge.bossUnique(id)));
            if (slot >= 53) break;
        }

        menu.set(45, label(Material.ARROW, "§7« Back", null), e -> openRoot(p, forge));
        menu.set(53, label(Material.HOPPER, "§e§lGive ALL " + cap(cat.name()),
                List.of("§7Every style, tome, tier + combos")), e -> { giveAll(p, forge, cat); p.closeInventory(); });
        menu.fillEmpty(filler());
        menu.open(p);
    }

    /** Give every meaningful combination for a family (base, styles, tiers, tomes, and style×tier / tome×tier). */
    public static void giveAll(Player p, WeaponForge forge, VanillaWeaponCategory cat) {
        int n = 0;
        n += giveIf(p, forge.build(cat, null, null, null));
        for (WeaponStyle s : forge.stylesFor(cat)) {
            n += giveIf(p, forge.build(cat, s, null, WeaponTier.NETHERITE));
            n += giveIf(p, forge.build(cat, s, null, WeaponTier.MASTERWORK));
        }
        for (WeaponTier t : new WeaponTier[]{WeaponTier.FORGED, WeaponTier.TEMPERED, WeaponTier.MASTERWORK}) {
            n += giveIf(p, forge.build(cat, null, null, t));
        }
        for (String tome : forge.tomesFor(cat)) {
            n += giveIf(p, forge.build(cat, null, tome, null));
            n += giveIf(p, forge.build(cat, null, tome, WeaponTier.MASTERWORK));
        }
        // A few valid dual-Tome combos (R8 two-slot) — only where the family's activations allow it.
        for (String[] pair : representativeDualCombos(forge, cat, 4)) {
            n += giveIf(p, forge.build(cat, null, pair[0], pair[1], null));
        }
        for (String id : WeaponForge.BOSS_UNIQUES) if (forge.familiesOf(id).contains(cat)) n += giveIf(p, forge.bossUnique(id));
        p.sendMessage("§b[WeaponTest] §fGave " + n + " " + cap(cat.name()).toLowerCase(Locale.ROOT) + " variants.");
    }

    private static int giveIf(Player p, ItemStack it) {
        if (it == null) return 0;
        give(p, it);
        return 1;
    }

    /**
     * Up to {@code max} valid two-Tome pairs for {@code cat}: distinct tomes whose combined item actually builds
     * (so their activations differ and neither is a duplicate). Uses {@link WeaponForge#build} as the single source
     * of truth for validity, so the GUI can never offer a combo the Anvil would reject.
     */
    private static List<String[]> representativeDualCombos(WeaponForge forge, VanillaWeaponCategory cat, int max) {
        List<String> tomes = forge.tomesFor(cat);
        List<String[]> out = new java.util.ArrayList<>();
        for (int i = 0; i < tomes.size() && out.size() < max; i++) {
            for (int j = i + 1; j < tomes.size() && out.size() < max; j++) {
                if (forge.build(cat, null, tomes.get(i), tomes.get(j), null) != null) {
                    out.add(new String[]{tomes.get(i), tomes.get(j)});
                }
            }
        }
        return out;
    }

    private static void give(Player p, ItemStack it) {
        if (it == null) return;
        p.getInventory().addItem(it).values().forEach(rem -> p.getWorld().dropItemNaturally(p.getLocation(), rem));
    }

    private static String colourNote(Ability a) {
        org.bukkit.Color c = a.indicatorColor();
        return c == null ? "default" : String.format("#%06X", c.asRGB());
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : s.charAt(0) + s.substring(1).toLowerCase(Locale.ROOT);
    }

    /** Use the built weapon itself as the clickable icon, but rename/lore it for the catalog. */
    private static ItemStack tagged(ItemStack src, String name, List<String> lore) {
        if (src == null) return label(Material.BARRIER, name, lore);
        ItemStack it = src.clone();
        ItemMeta m = it.getItemMeta();
        if (m != null) {
            m.displayName(Component.text(name).decoration(TextDecoration.ITALIC, false));
            it.setItemMeta(m);
        }
        return it;
    }

    private static ItemStack label(Material mat, String name, List<String> lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta m = it.getItemMeta();
        if (m != null) {
            m.displayName(Component.text(name).decoration(TextDecoration.ITALIC, false));
            if (lore != null) {
                List<Component> l = new java.util.ArrayList<>();
                for (String s : lore) l.add(Component.text(s).decoration(TextDecoration.ITALIC, false));
                m.lore(l);
            }
            it.setItemMeta(m);
        }
        return it;
    }

    private static ItemStack filler() {
        return label(Material.GRAY_STAINED_GLASS_PANE, " ", null);
    }
}
