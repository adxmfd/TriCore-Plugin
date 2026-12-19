package com.tricore.dungeon.rng;

import com.tricore.dungeon.def.DifficultyDef;
import com.tricore.dungeon.rng.RngEligibleTargets.Target;
import com.tricore.item.CustomItemRegistry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Bad-luck protection ({@code canon/rng-meter.md}): per-player escalating chance + a hard guarantee at 100%, one
 * selected target per dungeon, committed <b>once</b> per COMPLETED run. The selected target accrues meter and rolls
 * the convex escalating chance; non-selected eligible items still roll their flat base chance (a lucky early drop).
 * Obtaining an item — by drop or guarantee — resets only that item's meter. Progress is DB-equivalent account
 * state (see {@link RngStore}), never an item.
 */
public final class RngMeterManager {

    private static final String PREFIX = "§b[Dungeon] §r";

    private final JavaPlugin plugin;
    private final CustomItemRegistry registry;
    private final RngStore store;

    private boolean enabled = true;
    private double exponent = 2.0;

    public RngMeterManager(JavaPlugin plugin, CustomItemRegistry registry, RngStore store) {
        this.plugin = plugin;
        this.registry = registry;
        this.store = store;
        reload();
    }

    public void reload() {
        var c = plugin.getConfig();
        this.enabled = c.getBoolean("dungeon.rng-meter.enabled", true);
        this.exponent = c.getDouble("dungeon.rng-meter.chance-exponent", 2.0);
    }

    public boolean enabled() {
        return enabled;
    }

    public RngStore store() {
        return store;
    }

    public List<Target> eligibleTargets(String dungeonId) {
        return RngEligibleTargets.forDungeon(dungeonId);
    }

    public double progress(UUID uuid, String dungeonId, String itemId) {
        return store.getProgress(uuid, dungeonId, itemId);
    }

    public String selected(UUID uuid, String dungeonId) {
        return store.getSelected(uuid, dungeonId);
    }

    /** Select {@code itemId} as the active target for {@code dungeonId}; validates it is an eligible target. */
    public boolean select(Player p, String dungeonId, String itemId) {
        boolean eligible = eligibleTargets(dungeonId).stream().anyMatch(t -> t.itemId().equals(itemId));
        if (!eligible) {
            p.sendMessage(PREFIX + "§c" + itemId + " is not an RNG-meter target for " + dungeonId + ".");
            return false;
        }
        store.setSelected(p.getUniqueId(), dungeonId, itemId);
        p.sendMessage(PREFIX + "§a▶ Selected §f" + displayName(itemId) + "§a as your " + dungeonId + " meter target.");
        return true;
    }

    // ------------------------------------------------------------------ commit (once per COMPLETED run)

    /**
     * Commit a completed run for {@code p}: advance the selected target's meter, roll every eligible item's chance
     * (escalating for the selected, flat base for the rest), grant + reset any that drop, and report the meter line.
     * Called once per finisher on {@code COMPLETED} (never on wipe/abandon).
     */
    public void commitRun(Player p, String dungeonId, DifficultyDef diff) {
        List<ItemStack> sink = new java.util.ArrayList<>();
        commitRun(p, dungeonId, diff, sink);
        for (ItemStack it : sink) deliver(p, it); // legacy path: hand rolled loot straight to the player
    }

    /**
     * As {@link #commitRun(Player, String, DifficultyDef)} but STAGES every rolled reward into {@code lootSink}
     * instead of putting it in the player's inventory (the reward-chest path). The RNG decisions — advance / chance /
     * guarantee / meter reset — are byte-for-byte identical; only the delivery of a dropped item differs.
     */
    public void commitRun(Player p, String dungeonId, DifficultyDef diff, List<ItemStack> lootSink) {
        if (!enabled) return;
        UUID id = p.getUniqueId();
        String selected = store.getSelected(id, dungeonId);
        String selName = null;
        double selBefore = 0, selAfter = 0, selChance = 0;
        boolean haveSelected = false, selDropped = false, selGuaranteed = false;

        for (Target t : eligibleTargets(dungeonId)) {
            RngCategory cat = t.category();
            double x = store.getProgress(id, dungeonId, t.itemId());
            boolean isSel = t.itemId().equals(selected);
            double effX = isSel ? RngMeterMath.advance(x, cat.progressPerRun(diff.order())) : x;
            double chance = isSel
                    ? RngMeterMath.chance(effX, cat.baseChance(), cat.ceilingChance(), exponent)
                    : cat.baseChance();
            boolean guaranteed = isSel && RngMeterMath.guaranteed(effX);
            boolean drop = guaranteed || Math.random() < chance;

            if (isSel) {
                haveSelected = true;
                selName = displayName(t.itemId());
                selBefore = x;
                selAfter = effX;
                selChance = chance;
                selGuaranteed = guaranteed;
            }
            if (drop) {
                ItemStack it = registry.create(t.itemId());
                if (it != null) { // unregistered id (e.g. a not-yet-built caster) -> skip cleanly, don't reset the meter
                    lootSink.add(it);
                    store.setProgress(id, dungeonId, t.itemId(), 0.0); // obtaining resets only this meter
                    if (isSel) selDropped = true;
                    p.sendMessage(PREFIX + "§a✦ Reward: §f" + displayName(t.itemId())
                            + (guaranteed ? " §7(guaranteed)" : " §7(lucky drop)"));
                }
            } else if (isSel) {
                store.setProgress(id, dungeonId, t.itemId(), effX); // bank the advanced meter
            }
        }

        if (haveSelected) {
            if (selDropped) {
                p.sendActionBar(Component.text(cap(dungeonId) + " Meter · " + selName + " — OBTAINED!",
                        NamedTextColor.GOLD));
            } else if (selGuaranteed) {
                p.sendActionBar(Component.text(cap(dungeonId) + " Meter · GUARANTEED: " + selName + "!",
                        NamedTextColor.GOLD));
            } else {
                p.sendActionBar(Component.text(cap(dungeonId) + " Meter · " + selName + " " + pct(selBefore)
                        + " → " + pct(selAfter) + " (chance ~" + pct(selChance) + ")", NamedTextColor.AQUA));
            }
        }
    }

    // ------------------------------------------------------------------ admin

    public void adminSet(UUID uuid, String dungeon, String item, double progress01) {
        store.setProgress(uuid, dungeon, item, progress01);
    }

    public void adminReset(UUID uuid, String dungeon, String item) {
        store.setProgress(uuid, dungeon, item, 0.0);
    }

    public void adminClear(UUID uuid, String dungeon) {
        store.clear(uuid, dungeon);
    }

    // ------------------------------------------------------------------ helpers

    /** A display icon for {@code itemId} (the real item, or paper if unregistered) — used by the selection menu. */
    public ItemStack icon(String itemId) {
        ItemStack it = registry.create(itemId);
        return it != null ? it : new ItemStack(org.bukkit.Material.PAPER);
    }

    /** The escalating chance for a selected target at its current meter (for the menu display). */
    public double chanceFor(UUID uuid, String dungeonId, Target t) {
        double x = store.getProgress(uuid, dungeonId, t.itemId());
        return RngMeterMath.chance(x, t.category().baseChance(), t.category().ceilingChance(), exponent);
    }

    /** Hand a rolled item to the player's inventory (overflow drops at their feet) — the legacy non-chest path. */
    private void deliver(Player p, ItemStack it) {
        if (it == null) return;
        p.getInventory().addItem(it).values()
                .forEach(rem -> p.getWorld().dropItemNaturally(p.getLocation(), rem));
    }

    /** A readable name for {@code itemId} — the registry item's display name, else a prettified id. */
    public String displayName(String itemId) {
        ItemStack it = registry.create(itemId);
        if (it != null && it.hasItemMeta() && it.getItemMeta().hasDisplayName()) {
            return PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName());
        }
        String s = itemId;
        int us = s.indexOf('_');
        if (us >= 0) s = s.substring(us + 1);
        s = s.replace('_', ' ');
        return s.isEmpty() ? itemId : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String pct(double x) {
        return Math.round(x * 100) + "%";
    }

    private static String cap(String s) {
        return s == null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase(Locale.ROOT);
    }
}
