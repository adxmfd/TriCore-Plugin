package com.tricore.rpg.feedback;

import com.tricore.item.ItemKeys;
import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityRegistry;
import com.tricore.rpg.combat.WatchdogBridge;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Spawns a floating damage number for hits, read at {@link EventPriority#MONITOR} so it reflects the <b>final</b>
 * damage after all modifiers (including a Dagger Backstab ×1.5) and never changes it (presentation.md §2). One
 * listener serves all weapons/abilities (reusable), rather than each handler drawing its own numbers.
 *
 * <p><b>Scope (config {@code dungeon.rpg.damage-indicators-all-hits}, default true):</b> by default a number shows for
 * <b>every</b> entity-vs-entity hit — any weapon, fist, projectile, or mob attacker (owner request). Set it false to
 * scope numbers to RPG gear only: a base swing with a <b>TriCore-managed weapon</b> (Weapon Style / Tome / tier), an
 * RPG ability projectile, or an ability-dealt hit; a plain vanilla weapon/fist/mob then stays silent.
 *
 * <p>Crit styling: an ability hit (synthetic-damage guard active) or a critical arrow or a vanilla melee crit.
 */
public final class DamageIndicatorListener implements Listener {

    private final JavaPlugin plugin;
    private final ItemKeys keys;
    private final WatchdogBridge watchdog;
    private final DamageIndicatorService indicators;
    private final AbilityRegistry abilities;

    // Melee-crit captured at an early priority (before other handlers can perturb player state), consumed at MONITOR
    // for the SAME event — Bukkit runs all priorities of one event before the next, so keying by attacker is safe.
    private final Map<UUID, Boolean> meleeCritMark = new ConcurrentHashMap<>();
    // De-dupe: the last server tick a number popped for a given (attacker, victim) pair, so ONE logical hit (e.g. a
    // mace smash whose base event AND ability burst both damage the same victim in one tick, both dealt by the same
    // player) shows a single indicator — while a DIFFERENT attacker hitting the same victim the same tick (party DPS
    // on a boss) still gets its own number. Key = (damagerEntityId << 32) | victimEntityId.
    private final Map<Long, Integer> lastShownTick = new ConcurrentHashMap<>();

    public DamageIndicatorListener(JavaPlugin plugin, ItemKeys keys, WatchdogBridge watchdog,
                                   DamageIndicatorService indicators, AbilityRegistry abilities) {
        this.plugin = plugin;
        this.keys = keys;
        this.watchdog = watchdog;
        this.indicators = indicators;
        this.abilities = abilities;
    }

    /** Capture a normal-melee vanilla crit at the earliest point, before HIGH/HIGHEST handlers run (reliability). */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamageEarly(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player p)) return;
        if (watchdog.isDealingSynthetic(p.getUniqueId())) return;
        // Only capture when the MONITOR handler would actually consume it — same gates — so we never strand a mark
        // (which, uncleaned, would slowly grow the map). Also cap the map as a backstop.
        if (!plugin.getConfig().getBoolean("dungeon.rpg.damage-indicators", true)) return;
        if (!(event.getEntity() instanceof LivingEntity victim) || !rpgActiveInWorld(victim.getWorld().getName())) return;
        if (meleeCritMark.size() > 512) meleeCritMark.clear();
        meleeCritMark.put(p.getUniqueId(), isVanillaCrit(p));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!plugin.getConfig().getBoolean("dungeon.rpg.damage-indicators", true)) return;
        if (!(event.getEntity() instanceof LivingEntity victim)) return;
        if (!rpgActiveInWorld(victim.getWorld().getName())) return;

        // Default (owner request): show a floating number for EVERY hit — any weapon, fist, projectile, or mob.
        // Set damage-indicators-all-hits:false to scope numbers to RPG gear only (managed weapon / ability projectile).
        boolean allHits = plugin.getConfig().getBoolean("dungeon.rpg.damage-indicators-all-hits", true);
        Entity damager = event.getDamager();
        boolean crit;
        TextColor color; // ability tint, or null for the default white/gold palette

        if (damager instanceof Projectile proj) {
            String abilityId = proj.getPersistentDataContainer().get(keys.abilityId, PersistentDataType.STRING);
            if (!allHits && abilityId == null) return; // scoped mode: only RPG ability projectiles
            crit = proj instanceof AbstractArrow arrow && arrow.isCritical(); // bow crits keep the ability colour
            color = colorOf(abilityId);
        } else if (damager instanceof Player p) {
            boolean synthetic = watchdog.isDealingSynthetic(p.getUniqueId());
            // In scoped mode, a melee number only shows for a TriCore-managed weapon (Style/Tome/tier) — a plain
            // vanilla weapon/fist stays silent. In all-hits mode (default) every swing reads out.
            boolean managedWeapon = isManagedWeapon(p.getInventory().getItemInMainHand());
            if (!allHits && !synthetic && !managedWeapon) {
                meleeCritMark.remove(p.getUniqueId());
                return;
            }
            if (synthetic) {
                // Ability-dealt melee/AoE: tint by the ability, no sparkles (unless an ability explicitly crits).
                color = colorOf(watchdog.currentSyntheticAbility(p.getUniqueId()));
                crit = false;
            } else {
                Boolean mark = meleeCritMark.remove(p.getUniqueId());
                crit = mark != null ? mark : isVanillaCrit(p); // reliable vanilla melee crit -> gold ✦ sparkles
                color = null;
            }
        } else {
            if (!allHits) return; // scoped mode: only player / ability-projectile hits show a number
            crit = false;         // a mob (or other) attacker — a plain damage-taken readout
            color = null;
        }

        // Nothing will render for a hit that rounds to 0 — return WITHOUT claiming the de-dupe slot, so a chip hit
        // can't suppress a real, larger same-tick hit on the same victim.
        if (Math.round(event.getFinalDamage()) <= 0) return;

        // One indicator per (attacker, victim) per tick: collapses one attacker's base+burst on a target, but lets
        // each distinct attacker (party DPS) show their own number.
        int tick = Bukkit.getCurrentTick();
        if (lastShownTick.size() > 4096) lastShownTick.clear(); // cheap bound — dedupe only needs same-tick accuracy
        long key = ((long) damager.getEntityId() << 32) | (victim.getEntityId() & 0xffffffffL);
        Integer prev = lastShownTick.put(key, tick);
        if (prev != null && prev == tick) return;

        Location at = victim.getLocation().add(0, victim.getHeight() * 0.9, 0);
        indicators.show(at, event.getFinalDamage(), crit, color);
    }

    /** The ability's floating-number tint for {@code abilityId}, or null (default palette) if none/unregistered. */
    private TextColor colorOf(String abilityId) {
        if (abilityId == null || abilities == null) return null;
        Ability a = abilities.get(abilityId);
        if (a == null) return null;
        org.bukkit.Color c = a.indicatorColor();
        return c == null ? null : TextColor.color(c.asRGB());
    }

    /**
     * Approximates a vanilla melee critical hit: falling, full attack cooldown, and none of vanilla's crit
     * suppressors (sprinting, in water, on a climbable, blind, or riding). Levitation/slow-fall aren't checked —
     * vanilla doesn't suppress crits for them and both zero the fall distance anyway.
     */
    private static boolean isVanillaCrit(Player p) {
        return p.getFallDistance() > 0.0f
                && !p.isOnGround()
                && !p.isSprinting()
                && !p.isInWater()
                && !p.isClimbing()
                && !p.hasPotionEffect(PotionEffectType.BLINDNESS)
                && p.getVehicle() == null
                && p.getAttackCooldown() > 0.9f;
    }

    /** True if the held item is a TriCore-managed weapon (style, either Tome slot, a baked mechanic, or a tier). */
    private boolean isManagedWeapon(ItemStack item) {
        if (item == null || item.getType().isAir()) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return false;
        // R8: one shared managed predicate (Slot II + baked + sockets included). A baked-only boss unique carries no
        // ability_id, so also accept the baked key so its hits still get indicators.
        return com.tricore.rpg.style.WeaponStyleService.isManagedMeta(meta, keys)
                || meta.getPersistentDataContainer().has(keys.bakedAbilityId, PersistentDataType.STRING);
    }

    private boolean rpgActiveInWorld(String worldName) {
        if (plugin.getConfig().getBoolean("dungeon.rpg.overworld-pve", true)) return true;
        return worldName.equalsIgnoreCase(plugin.getConfig().getString("dungeon.world", "dungeon"));
    }
}
