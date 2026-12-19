package com.tricore.rpg.combat;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.projectiles.ProjectileSource;

/**
 * The PvP-vs-PvE guard for the RPG combat layer — the load-bearing rule from {@code canon/spine.md} §5 /
 * {@code pvp-policy.md} (Lock #2): base swings/shots <b>work in PvP</b>, but on-hit riders, actives, custom CC,
 * and set/signature effects are <b>inert vs players</b> (PVE-ONLY = does nothing to a player, works vs mobs
 * anywhere including overworld PvE). It is <b>not</b> a world gate.
 *
 * <p>Mirrors the exact predicate already used by {@code BlessingEffectsListener} ({@link #resolvePlayer}) so a
 * projectile a player shot never counts as "a mob" and a player target is always recognised — the whole point
 * being that an ability can never touch a player, so it can never unbalance PvP.
 */
public final class PvpPolicy {

    private PvpPolicy() {}

    /**
     * The player responsible for {@code damager}: a direct hit or a projectile they shot. Returns null for a
     * mob (or a mob's projectile). Copy of the {@code BlessingEffectsListener} predicate.
     */
    public static Player resolvePlayer(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj) {
            ProjectileSource src = proj.getShooter();
            if (src instanceof Player p) return p;
        }
        return null;
    }

    /**
     * True if {@code target} is a player (or, defensively, tamed/owned — treated as PvP-protected). An ability
     * with a DISABLED-IN-PVP rider must {@link #eligibleTarget} check every victim and skip these.
     */
    public static boolean isPlayerTarget(Entity target) {
        return target instanceof Player;
    }

    /** The owner-bound PDC ({@code tricore:bound_owner}) — carried by summoned allies (Soul Guards). */
    private static final NamespacedKey BOUND_OWNER = NamespacedKey.fromString("tricore:bound_owner");

    /**
     * True if {@code target} is a legal victim for a PvE ability effect: a living, non-player entity that is
     * <b>not an owner-bound summon</b>. This is the single filter every AoE/active/aggro uses, so no ability ever
     * affects a player (spine §5) <b>nor a player's own summoned allies</b> — the latter (R5 Soul Guards) carry the
     * {@code bound_owner} PDC, so excluding them here stops both friendly-fire AoE on your own guards and the taunt/
     * stance aggro abilities from ever force-targeting a guard onto a player (a guard is a Mob, so it would otherwise
     * be an "eligible mob"). Guards remain enemies to hostile mobs (that path is the guards' own targeting, not this).
     */
    public static boolean eligibleTarget(Entity target) {
        return target instanceof LivingEntity && !(target instanceof Player) && !isOwnedSummon(target);
    }

    /** True if {@code e} is an owner-bound summoned ally (carries the {@code bound_owner} PDC) — never a valid victim. */
    private static boolean isOwnedSummon(Entity e) {
        if (BOUND_OWNER == null || e == null) return false;
        var pdc = e.getPersistentDataContainer();
        return pdc != null && pdc.has(BOUND_OWNER, PersistentDataType.STRING);
    }
}
