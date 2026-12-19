package com.tricore.dungeon.boss;

import com.tricore.dungeon.def.DifficultyDef;
import com.tricore.dungeon.mob.DungeonMobType;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.List;

/**
 * The shared boss toolbox a {@link BossBehavior} composes its family-specific fight from ({@code same-day} Phase 6).
 * {@link DungeonBoss} implements this and passes itself to the behavior each tick, so the five bosses share one proven
 * controller (spawn / HP + effective-HP / boss bar / arena leash / threat retarget / one-time award / central-ticker
 * pending + zone resolution / add tracking + cleanup) while differing only in the mechanic set they schedule here.
 *
 * <p>Every offensive helper is telegraphed and/or capped: heavy hits go through {@link #heavyDamage} (≤18, spine §3.8),
 * ground effects resolve on a delay so players can walk out, and all damage is ordinary PvE routed through the death
 * core. Nothing here can one-shot or track undodgeably.
 */
public interface BossContext {

    /** Difficulty order 0..4 (Normal..Mythic) — behaviors tighten cadence / add phases with this. */
    int order();

    /** Ticks since the boss spawned (the mechanic clock). */
    int ticks();

    /** Current HP fraction 0..1 (for phase gating). */
    double frac();

    /** The live boss entity (may be used for location/target reads; never null while the behavior ticks). */
    Mob boss();

    DifficultyDef difficulty();

    /** Present (online, not downed/out, same world, in range) run members within {@code radius} of the boss. */
    List<Player> membersNear(double radius);

    /** The nearest present member within {@code radius}, or null. */
    Player nearestMember(double radius);

    /** A heavy hit scaled by difficulty damage-mult but hard-capped at 18 (never a one-shot). */
    double heavyDamage(double base);

    /** A telegraphed slam centred on the boss: flame tell now, AoE {@code baseDamage} (capped) after {@code telegraphTicks}. */
    void telegraphedSlam(double radius, double baseDamage, int telegraphTicks, boolean knockup);

    /**
     * A telegraphed ground AoE at {@code center} (snapshot now, a ring tell drawn immediately, resolves after
     * {@code telegraphTicks}): capped {@code baseDamage} (0 = pure control) + {@code effects} to members still inside.
     */
    void telegraphedAoeAt(Location center, double radius, double baseDamage, List<PotionEffect> effects,
                          boolean knockback, int telegraphTicks);

    /**
     * "Ranged" pressure without homing: a telegraphed ground AoE under each of up to {@code count} nearest members'
     * current positions (each dodgeable). Used for venom spit / void bolts.
     */
    void groundBoltsAtMembers(int count, double radius, double baseDamage, List<PotionEffect> effects, int telegraphTicks);

    /**
     * A persistent zone at {@code center}: particles + (each second) applies {@code effect} and up to {@code dps}
     * capped damage to members inside, until {@code durationTicks} elapse. No blocks. Used for web / molten / resonance
     * / levitation fields.
     */
    void zone(Location center, double radius, int durationTicks, PotionEffectType effect, int amp, double dps);

    /** Summon {@code count} family-themed adds (spawned through the mob factory, tracked + cleaned up, capped). */
    void summonAdds(int count, DungeonMobType type);

    /** Briefly buff the boss itself (e.g. a Forge Ward RESISTANCE stance). */
    void selfBuff(PotionEffectType type, int amp, int durationTicks);

    /** Pull present members within {@code radius} toward the boss (gravity), capped so it never flings into the void. */
    void pullMembers(double radius, double strength);

    /** Reposition the boss adjacent to a random present member (bounded to the arena — never into the void). */
    void blinkNearMember();

    void say(Sound sound, float volume, float pitch);

    void particle(Particle particle, Location at, int count, double spread);

    /** Fire a one-time-per-fight event: returns true only the first time {@code key} is seen (phase gating). */
    boolean once(String key);
}
