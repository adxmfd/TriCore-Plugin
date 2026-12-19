package com.tricore.rpg.socket;

import com.tricore.item.ItemKeys;
import com.tricore.rpg.ability.AbilityCooldownService;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.combat.WatchdogBridge;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.projectiles.ProjectileSource;

import java.util.Map;
import java.util.UUID;

/**
 * The <b>Armor Rune</b> proc engine (R8). It detects worn-set thresholds (how many worn pieces carry the SAME rune)
 * and runs each threshold's effect on the matching real event: on-hit ({@link RuneThreshold.Trigger#MELEE_HIT}/
 * {@code PROJECTILE_HIT}/{@code ANY_HIT}), on-kill, when-struck-by-a-mob, and continuous passives (re-applied by the
 * {@link StoneEffectService} ticker via {@link #tickPassives}).
 *
 * <p><b>PvE-only, no recursion, no PvP leak</b> — the load-bearing guarantees:
 * <ul>
 *   <li>A hit only procs when the damager resolves to the <b>wielder</b> ({@link PvpPolicy#resolvePlayer}) and the
 *       victim is a living, hostile ({@link Enemy}) mob that is not a player nor a player's own summon
 *       ({@link PvpPolicy#eligibleTarget}) — so runes never fire from/against players or passive mobs.</li>
 *   <li>A when-struck proc only fires when the attacker is a hostile mob (never a player / player projectile).</li>
 *   <li>All rune-dealt damage runs inside {@link #sanctioned} which sets a re-entrancy flag (nested damage/death
 *       events return immediately → no proc loops) and opens the Watchdog sanctioned window + synthetic guard, so
 *       server-dealt AoE/execute damage never false-flags killaura/reach and is never re-normalised.</li>
 *   <li>Proc cooldowns are keyed per player + rune + threshold in RAM for the session — they <b>persist across
 *       armour swaps AND across a relog</b> (unequipping/re-equipping or quitting never refunds a cooldown; they are
 *       dropped only on module disable / server restart).</li>
 * </ul>
 */
public final class RuneEffectService implements Listener {

    /** Hard per-hit ceiling (spine §3) applied to every rune-dealt damage packet. */
    private static final double MAX_HIT = 18.0;
    /** Cap on a single lifesteal heal, so a big hit can't over-heal. */
    private static final double MAX_LIFESTEAL_HEAL = 6.0;
    /** Watchdog sanction window (ms) around a rune's synthetic burst. */
    private static final long WINDOW_MS = 300L;

    private final JavaPlugin plugin;
    private final ItemKeys keys;
    private final WatchdogBridge watchdog;
    /** Rune proc cooldowns — its OWN service (never the shared ability one); dropped only on module disable,
     *  never on quit/unequip (so a relog can't refund a proc). */
    private final AbilityCooldownService cooldowns = new AbilityCooldownService();

    /** Re-entrancy guard: true while we are dealing rune damage, so nested damage/death events don't re-proc. */
    private boolean processing;

    public RuneEffectService(JavaPlugin plugin, ItemKeys keys, WatchdogBridge watchdog) {
        this.plugin = plugin;
        this.keys = keys;
        this.watchdog = watchdog;
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("dungeon.rpg.socket.rune.enabled", true);
    }

    private double dmgMult() {
        return Math.max(0, plugin.getConfig().getDouble("dungeon.rpg.socket.rune.damage-mult", 1.0));
    }

    private double cdMult() {
        return Math.max(0, plugin.getConfig().getDouble("dungeon.rpg.socket.rune.cooldown-mult", 1.0));
    }

    // ================================================================ on-hit + when-struck

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent e) {
        if (processing || !enabled()) return;             // suppress our own synthetic damage → no proc loops
        Entity victimEnt = e.getEntity();
        Entity damager = e.getDamager();

        Player attacker = PvpPolicy.resolvePlayer(damager);
        if (attacker != null) {
            // The wielder is dealing damage → on-hit procs (hostile mobs only; never players/summons/passives).
            if (!(victimEnt instanceof LivingEntity target)) return;
            if (!PvpPolicy.eligibleTarget(victimEnt) || !(victimEnt instanceof Enemy)) return;
            Map<String, Integer> runes = SocketItems.wornRuneCounts(attacker, keys);
            if (runes.isEmpty()) return;
            boolean projectile = damager instanceof Projectile;
            double dealt = e.getFinalDamage();
            sanctioned(attacker, () -> runHitProcs(attacker, target, runes, projectile, dealt));
            return;
        }

        if (victimEnt instanceof Player victim) {
            // The wielder is being struck by a hostile mob → when-struck procs (retaliate / venom carapace).
            LivingEntity mob = hostileMobDamager(damager);
            if (mob == null) return;
            Map<String, Integer> runes = SocketItems.wornRuneCounts(victim, keys);
            if (runes.isEmpty()) return;
            sanctioned(victim, () -> runTakenProcs(victim, mob, runes));
        }
    }

    private void runHitProcs(Player attacker, LivingEntity target, Map<String, Integer> runes,
                             boolean projectile, double dealt) {
        for (Map.Entry<String, Integer> entry : runes.entrySet()) {
            RuneType rune = RuneType.byId(entry.getKey());
            if (rune == null) continue;
            int count = entry.getValue();
            for (RuneThreshold t : rune.thresholds()) {
                if (count < t.pieces()) continue;
                if (!hitTriggerMatches(t.trigger(), projectile)) continue;
                if (!offCooldown(attacker, rune, t)) continue;
                applyHitEffect(attacker, target, t, dealt);
            }
        }
    }

    private void runTakenProcs(Player victim, LivingEntity mob, Map<String, Integer> runes) {
        for (Map.Entry<String, Integer> entry : runes.entrySet()) {
            RuneType rune = RuneType.byId(entry.getKey());
            if (rune == null) continue;
            int count = entry.getValue();
            for (RuneThreshold t : rune.thresholds()) {
                if (count < t.pieces() || t.trigger() != RuneThreshold.Trigger.TAKE_MOB_DAMAGE) continue;
                if (!offCooldown(victim, rune, t)) continue;
                applyTakenEffect(victim, mob, t);
            }
        }
    }

    private static boolean hitTriggerMatches(RuneThreshold.Trigger trg, boolean projectile) {
        return switch (trg) {
            case ANY_HIT -> true;
            case MELEE_HIT -> !projectile;
            case PROJECTILE_HIT -> projectile;
            default -> false;
        };
    }

    private void applyHitEffect(Player attacker, LivingEntity target, RuneThreshold t, double dealt) {
        switch (t.effect()) {
            case LIFESTEAL -> heal(attacker, Math.min(MAX_LIFESTEAL_HEAL, dealt * t.magnitude()));
            case HEAL_SELF -> heal(attacker, t.magnitude());
            case BONUS_DAMAGE -> dealDamage(target, t.magnitude(), attacker);
            case EXECUTE -> {
                double frac = healthFraction(target);
                if (frac >= 0 && frac <= t.hpFraction()) dealDamage(target, t.magnitude(), attacker);
            }
            case NOVA_DAMAGE -> nova(target.getLocation(), t.radius(), t.magnitude(), attacker, target, null, 0, 0);
            case CHAIN_DAMAGE -> chain(attacker, target, t.radius(), t.magnitude());
            case POTION_TARGET -> applyPotion(target, t);
            case POTION_SELF -> applyPotion(attacker, t);
            case PASSIVE_POTION, RETALIATE_NOVA -> { /* not hit-triggered */ }
        }
    }

    private void applyTakenEffect(Player victim, LivingEntity mob, RuneThreshold t) {
        switch (t.effect()) {
            case RETALIATE_NOVA -> nova(victim.getLocation(), t.radius(), t.magnitude(), victim, null,
                    t.potion(), t.potionDuration(), t.potionAmplifier());
            case POTION_TARGET -> applyPotion(mob, t);   // venomous carapace: poison the attacker
            case POTION_SELF -> applyPotion(victim, t);
            case HEAL_SELF -> heal(victim, t.magnitude());
            default -> { /* other effects aren't when-struck */ }
        }
    }

    // ================================================================ on-kill

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        if (processing || !enabled()) return;              // a rune-nova kill must not chain into more kill procs
        LivingEntity victim = e.getEntity();
        Player killer = victim.getKiller();
        if (killer == null || !(victim instanceof Enemy)) return; // hostile-mob kills only
        Map<String, Integer> runes = SocketItems.wornRuneCounts(killer, keys);
        if (runes.isEmpty()) return;
        Location loc = victim.getLocation();
        sanctioned(killer, () -> {
            for (Map.Entry<String, Integer> entry : runes.entrySet()) {
                RuneType rune = RuneType.byId(entry.getKey());
                if (rune == null) continue;
                int count = entry.getValue();
                for (RuneThreshold t : rune.thresholds()) {
                    if (count < t.pieces() || t.trigger() != RuneThreshold.Trigger.KILL) continue;
                    if (!offCooldown(killer, rune, t)) continue;
                    switch (t.effect()) {
                        case HEAL_SELF -> heal(killer, t.magnitude());
                        case POTION_SELF -> applyPotion(killer, t);
                        case NOVA_DAMAGE -> nova(loc, t.radius(), t.magnitude(), killer, victim, null, 0, 0);
                        default -> { /* other effects aren't kill-triggered */ }
                    }
                }
            }
        });
    }

    // ================================================================ passives (ticker-driven)

    /** Re-apply the ambient PASSIVE_POTION effects for {@code player}'s met thresholds (called by the shared ticker). */
    public void tickPassives(Player player, int durationTicks) {
        if (!enabled()) return;
        Map<String, Integer> runes = SocketItems.wornRuneCounts(player, keys);
        if (runes.isEmpty()) return;
        for (Map.Entry<String, Integer> entry : runes.entrySet()) {
            RuneType rune = RuneType.byId(entry.getKey());
            if (rune == null) continue;
            int count = entry.getValue();
            for (RuneThreshold t : rune.thresholds()) {
                if (t.trigger() != RuneThreshold.Trigger.PASSIVE || count < t.pieces() || t.potion() == null) continue;
                // Ambient (no particles/icon); a stronger existing effect is left to win (addPotionEffect keeps higher).
                player.addPotionEffect(new PotionEffect(t.potion(), durationTicks, t.potionAmplifier(), true, false, false));
            }
        }
    }

    // ================================================================ effect primitives

    /** Damage all eligible hostile mobs within {@code radius} of {@code center} (excluding {@code exclude}). */
    private void nova(Location center, double radius, double damage, Player source, LivingEntity exclude,
                      PotionEffectType potion, int potionDur, int potionAmp) {
        double r2 = radius * radius;
        for (Entity ent : center.getWorld().getNearbyEntities(center, radius, radius, radius)) {
            if (ent == exclude) continue;
            if (!(ent instanceof LivingEntity le) || !(ent instanceof Enemy) || !PvpPolicy.eligibleTarget(ent)) continue;
            if (le.isDead() || !le.isValid()) continue;
            if (le.getLocation().distanceSquared(center) > r2) continue;
            dealDamage(le, damage, source);
            if (potion != null && le.isValid() && !le.isDead()) {
                le.addPotionEffect(new PotionEffect(potion, potionDur, potionAmp, false, true));
            }
        }
    }

    /** Deal {@code damage} to one OTHER eligible hostile mob nearest to {@code target}. */
    private void chain(Player source, LivingEntity target, double radius, double damage) {
        double r2 = radius * radius;
        Location at = target.getLocation();
        LivingEntity best = null;
        double bd = Double.MAX_VALUE;
        for (Entity ent : at.getWorld().getNearbyEntities(at, radius, radius, radius)) {
            if (ent == target) continue;
            if (!(ent instanceof LivingEntity le) || !(ent instanceof Enemy) || !PvpPolicy.eligibleTarget(ent)) continue;
            if (le.isDead() || !le.isValid()) continue;
            double d = ent.getLocation().distanceSquared(at);
            if (d <= r2 && d < bd) {
                bd = d;
                best = le;
            }
        }
        if (best != null) dealDamage(best, damage, source);
    }

    /** Deal a clamped, config-scaled damage packet as {@code source} (only ever called inside {@link #sanctioned}). */
    private void dealDamage(LivingEntity target, double amount, Player source) {
        if (target == null || target.isDead() || !target.isValid()) return;
        double dmg = Math.min(MAX_HIT, amount * dmgMult());
        if (dmg <= 0) return;
        target.damage(dmg, source);
    }

    private void applyPotion(LivingEntity target, RuneThreshold t) {
        if (target == null || target.isDead() || !target.isValid() || t.potion() == null) return;
        target.addPotionEffect(new PotionEffect(t.potion(), t.potionDuration(), t.potionAmplifier(), false, true));
    }

    private void heal(Player p, double amount) {
        if (amount <= 0 || p.isDead()) return;
        AttributeInstance hp = p.getAttribute(Attribute.MAX_HEALTH);
        double max = hp != null ? hp.getValue() : 20.0;
        p.setHealth(Math.min(max, p.getHealth() + amount));
    }

    private static double healthFraction(LivingEntity le) {
        AttributeInstance hp = le.getAttribute(Attribute.MAX_HEALTH);
        double max = hp != null ? hp.getValue() : le.getHealth();
        return max > 0 ? le.getHealth() / max : -1;
    }

    /** The living hostile mob responsible for {@code damager} (direct or its projectile), or null for a player/other. */
    private static LivingEntity hostileMobDamager(Entity damager) {
        if (damager instanceof Player) return null;
        if (damager instanceof Projectile proj) {
            ProjectileSource src = proj.getShooter();
            if (src instanceof Player) return null;
            if (src instanceof LivingEntity le && le instanceof Enemy) return le;
            return null;
        }
        return (damager instanceof LivingEntity le && le instanceof Enemy) ? le : null;
    }

    /** True if {@code (player, rune, threshold)} is off cooldown (and starts it) — cd persists across armour swaps + relog. */
    private boolean offCooldown(Player player, RuneType rune, RuneThreshold t) {
        long cd = Math.round(t.cooldownMs() * cdMult());
        String key = rune.id() + ":" + t.pieces() + ":" + t.trigger().name() + ":" + t.effect().name();
        return cooldowns.tryUse(player.getUniqueId(), key, cd);
    }

    /**
     * Run {@code body} as a sanctioned, re-entrancy-guarded synthetic burst: sets the proc guard (nested damage/death
     * events no-op), opens the Watchdog window + synthetic guard, runs, then clears everything immediately.
     */
    private void sanctioned(Player player, Runnable body) {
        if (processing) return;
        processing = true;
        UUID id = player.getUniqueId();
        watchdog.openWindow(player, WINDOW_MS);
        watchdog.beginSynthetic(id);
        try {
            body.run();
        } finally {
            watchdog.endSynthetic(id);
            watchdog.closeWindow(player);
            processing = false;
        }
    }

    /** Drop all rune proc cooldowns (module disable). */
    public void disable() {
        cooldowns.clearAll();
    }
}
