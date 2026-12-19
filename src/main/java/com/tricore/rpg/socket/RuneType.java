package com.tricore.rpg.socket;

import org.bukkit.Material;
import org.bukkit.potion.PotionEffectType;

import java.util.List;

import com.tricore.rpg.socket.RuneThreshold.Trigger;

import static com.tricore.rpg.socket.RuneThreshold.bonus;
import static com.tricore.rpg.socket.RuneThreshold.chain;
import static com.tricore.rpg.socket.RuneThreshold.execute;
import static com.tricore.rpg.socket.RuneThreshold.healOnKill;
import static com.tricore.rpg.socket.RuneThreshold.lifesteal;
import static com.tricore.rpg.socket.RuneThreshold.nova;
import static com.tricore.rpg.socket.RuneThreshold.passivePotion;
import static com.tricore.rpg.socket.RuneThreshold.potionSelf;
import static com.tricore.rpg.socket.RuneThreshold.potionTarget;
import static com.tricore.rpg.socket.RuneThreshold.retaliate;

/**
 * The canon <b>Armor Rune</b> roster (R8): ~25 runes across the five dungeon families. A Rune occupies an armour
 * piece's single Rune slot; wearing the SAME rune on several pieces unlocks its {@link RuneThreshold}s (1/4 … 4/4).
 * Effects are executed by {@link RuneEffectService} (PvE-only, re-entrancy-guarded, cooldown-keyed) and NEVER
 * duplicate a Monument blessing or a native enchantment — they are on-hit / on-kill / when-struck procs and a few
 * ambient utilities (Night Vision, Slow Falling, Fire Resistance) that vanilla + the Monument do not grant.
 *
 * <p>Values are INITIAL PLAYTEST DEFAULTS. Runes render as their plain vanilla base {@link Material} (R8 asset rule);
 * identity is PDC ({@code item_id}). The lore/HUD threshold text comes straight from each {@link RuneThreshold#hint()}.
 */
public enum RuneType {

    // ============================================================ CRYPT (undeath / soul) ========================
    BLOODPACT(RuneFamily.CRYPT, "Bloodpact", Material.REDSTONE, List.of(
            lifesteal(2, 0.08, "heal 8% of melee damage dealt"),
            healOnKill(4, 3.0, 1000, "kills restore 1.5 hearts"))),
    REVENANT(RuneFamily.CRYPT, "Revenant", Material.BONE, List.of(
            potionSelf(2, Trigger.KILL, PotionEffectType.REGENERATION, 60, 0, 0, "kills grant Regeneration I (3s)"),
            potionSelf(4, Trigger.KILL, PotionEffectType.ABSORPTION, 100, 0, 0, "kills also grant Absorption (5s)"))),
    SOULBOUND(RuneFamily.CRYPT, "Soulbound", Material.SOUL_LANTERN, List.of(
            potionTarget(1, Trigger.ANY_HIT, PotionEffectType.GLOWING, 60, 0, 0, "strikes mark the soul (Glowing, 3s)"),
            potionSelf(3, Trigger.KILL, PotionEffectType.SPEED, 60, 0, 0, "a claimed soul quickens you (Speed I, 3s on kill)"))),
    GRAVEWARD(RuneFamily.CRYPT, "Graveward", Material.WITHER_ROSE, List.of(
            potionSelf(2, Trigger.TAKE_MOB_DAMAGE, PotionEffectType.RESISTANCE, 40, 0, 6000, "taking a hit grants Resistance I (2s)"),
            retaliate(4, 4.0, 4.0, null, 0, 0, 5000, "grave burst: retaliate 4 to nearby mobs when struck"))),
    LAST_RITES(RuneFamily.CRYPT, "Last Rites", Material.SKELETON_SKULL, List.of(
            execute(3, Trigger.ANY_HIT, 4.0, 0.30, 0, "execute: +4 damage vs mobs below 30% health"),
            healOnKill(4, 2.0, 1000, "last rites: kills restore 1 heart"))),

    // ============================================================ MINES (spider / venom / hunt) =================
    HUNTER(RuneFamily.MINES, "Hunter", Material.SPIDER_EYE, List.of(
            potionTarget(1, Trigger.PROJECTILE_HIT, PotionEffectType.GLOWING, 80, 0, 0, "your shots mark prey (Glowing, 4s)"),
            bonus(4, Trigger.PROJECTILE_HIT, 2.0, 0, "steady aim: +2 projectile damage"))),
    VENOM_WARD(RuneFamily.MINES, "Venom Ward", Material.FERMENTED_SPIDER_EYE, List.of(
            potionTarget(1, Trigger.MELEE_HIT, PotionEffectType.POISON, 60, 0, 0, "strikes envenom mobs (Poison, 3s)"),
            potionTarget(4, Trigger.TAKE_MOB_DAMAGE, PotionEffectType.POISON, 60, 0, 3000, "venomous carapace: poison mobs that strike you"))),
    WEBRUNNER(RuneFamily.MINES, "Webrunner", Material.STRING, List.of(
            potionTarget(2, Trigger.ANY_HIT, PotionEffectType.SLOWNESS, 60, 0, 0, "webbed: strikes slow mobs (Slowness I, 3s)"),
            potionSelf(4, Trigger.KILL, PotionEffectType.SPEED, 60, 1, 0, "a kill lets you dart free (Speed II, 3s)"))),
    PREDATOR(RuneFamily.MINES, "Predator", Material.PHANTOM_MEMBRANE, List.of(
            bonus(2, Trigger.MELEE_HIT, 1.5, 0, "predator's bite: +1.5 melee damage"),
            potionSelf(4, Trigger.KILL, PotionEffectType.REGENERATION, 40, 1, 0, "feeding frenzy: Regeneration II (2s) on kill"))),
    CARAPACE(RuneFamily.MINES, "Carapace", Material.COBWEB, List.of(
            retaliate(2, 3.0, 3.5, null, 0, 0, 4000, "chitin spikes: retaliate 3 to nearby mobs when struck"),
            potionSelf(4, Trigger.TAKE_MOB_DAMAGE, PotionEffectType.RESISTANCE, 40, 0, 5000, "harden: Resistance I (2s) when struck"))),

    // ============================================================ BASTION (fire / forge / war) ==================
    EMBER(RuneFamily.BASTION, "Ember", Material.BLAZE_ROD, List.of(
            nova(2, Trigger.MELEE_HIT, 3.0, 3.0, 2500, "ember burst: 3 damage to nearby mobs on a hit"),
            nova(4, Trigger.KILL, 5.0, 4.0, 3000, "immolation: a fiery blast when a mob dies"))),
    FORGEHEART(RuneFamily.BASTION, "Forgeheart", Material.FIRE_CHARGE, List.of(
            passivePotion(2, PotionEffectType.FIRE_RESISTANCE, 0, "forge-tempered: Fire Resistance while worn"),
            potionSelf(4, Trigger.TAKE_MOB_DAMAGE, PotionEffectType.ABSORPTION, 60, 0, 6000, "molten skin: Absorption when struck"))),
    VANGUARD(RuneFamily.BASTION, "Vanguard", Material.GILDED_BLACKSTONE, List.of(
            potionSelf(2, Trigger.TAKE_MOB_DAMAGE, PotionEffectType.RESISTANCE, 40, 0, 5000, "hold the line: Resistance I (2s) when struck"),
            potionSelf(4, Trigger.KILL, PotionEffectType.ABSORPTION, 80, 0, 0, "war spoils: Absorption (4s) on kill"))),
    MOLTEN_RETALIATION(RuneFamily.BASTION, "Molten Retaliation", Material.MAGMA_BLOCK, List.of(
            retaliate(3, 4.0, 4.0, PotionEffectType.WEAKNESS, 60, 0, 3500, "molten backlash: retaliate 4 + Weakness to nearby mobs"))),
    WAR_FURNACE(RuneFamily.BASTION, "War Furnace", Material.FURNACE, List.of(
            potionSelf(3, Trigger.KILL, PotionEffectType.SPEED, 60, 0, 0, "stoked: Speed I (3s) on kill"),
            potionSelf(4, Trigger.KILL, PotionEffectType.HASTE, 100, 0, 0, "forge momentum: Haste I (5s) on kill"))),

    // ============================================================ SCULK (echo / silence / warden) ==============
    ECHO(RuneFamily.SCULK, "Echo", Material.SCULK_SHRIEKER, List.of(
            chain(2, 3.0, 5.0, 800, "echo: strikes ripple 3 damage to a nearby mob"),
            nova(4, Trigger.ANY_HIT, 2.0, 4.0, 1500, "resounding echo: a faint pulse strikes all nearby mobs"))),
    SILENCE(RuneFamily.SCULK, "Silence", Material.SCULK_SENSOR, List.of(
            potionTarget(2, Trigger.ANY_HIT, PotionEffectType.BLINDNESS, 60, 0, 0, "silence: strikes blind mobs (3s)"),
            potionTarget(4, Trigger.ANY_HIT, PotionEffectType.SLOWNESS, 60, 0, 0, "smothering quiet: strikes also slow (3s)"))),
    RESONANCE(RuneFamily.SCULK, "Resonance", Material.CALIBRATED_SCULK_SENSOR, List.of(
            bonus(3, Trigger.ANY_HIT, 3.0, 0, "resonant strike: +3 sonic damage"))),
    WARDENS_PULSE(RuneFamily.SCULK, "Warden's Pulse", Material.SCULK_CATALYST, List.of(
            retaliate(4, 5.0, 5.0, PotionEffectType.DARKNESS, 80, 0, 6000, "warden's pulse: a sonic shockwave (5 + Darkness) when struck"))),
    DARKSTEP(RuneFamily.SCULK, "Darkstep", Material.SCULK_VEIN, List.of(
            passivePotion(2, PotionEffectType.NIGHT_VISION, 0, "darksight: Night Vision while worn"),
            potionSelf(4, Trigger.KILL, PotionEffectType.SPEED, 60, 0, 0, "shadowstep: Speed I (3s) on kill"))),

    // ============================================================ END VAULT (void / gravity / arcane) ==========
    VOIDSTEP(RuneFamily.END_VAULT, "Voidstep", Material.ENDER_PEARL, List.of(
            potionTarget(2, Trigger.ANY_HIT, PotionEffectType.LEVITATION, 40, 0, 4000, "void pull: strikes briefly levitate mobs (2s)"),
            passivePotion(4, PotionEffectType.SLOW_FALLING, 0, "voidwalk: Slow Falling while worn"))),
    GRAVITY(RuneFamily.END_VAULT, "Gravity", Material.HEAVY_CORE, List.of(
            potionTarget(2, Trigger.ANY_HIT, PotionEffectType.SLOWNESS, 80, 1, 0, "crushing weight: strikes heavily slow mobs (Slowness II, 4s)"),
            bonus(4, Trigger.ANY_HIT, 2.0, 0, "gravity well: +2 crushing damage"))),
    ARCANE(RuneFamily.END_VAULT, "Arcane", Material.ENDER_EYE, List.of(
            bonus(2, Trigger.ANY_HIT, 2.5, 0, "arcane bolt: +2.5 magic damage"),
            potionTarget(4, Trigger.ANY_HIT, PotionEffectType.WEAKNESS, 60, 0, 0, "hex: strikes weaken mobs (3s)"))),
    RIFTWALKER(RuneFamily.END_VAULT, "Riftwalker", Material.CHORUS_FRUIT, List.of(
            potionSelf(2, Trigger.KILL, PotionEffectType.SPEED, 60, 0, 0, "rift step: Speed I (3s) on kill"),
            potionSelf(4, Trigger.KILL, PotionEffectType.REGENERATION, 60, 0, 0, "mend the rift: Regeneration I (3s) on kill"))),
    SINGULARITY(RuneFamily.END_VAULT, "Singularity", Material.END_CRYSTAL, List.of(
            retaliate(4, 6.0, 5.0, PotionEffectType.LEVITATION, 30, 0, 7000, "singularity: collapse space, 6 damage + pull to nearby mobs when struck")));

    /** The number of armour slots — every rune threshold and the "Equipped X/4" readout use this denominator. */
    public static final int MAX_PIECES = 4;

    private final RuneFamily family;
    private final String display;
    private final Material material;
    private final List<RuneThreshold> thresholds;

    RuneType(RuneFamily family, String display, Material material, List<RuneThreshold> thresholds) {
        this.family = family;
        this.display = display;
        this.material = material;
        this.thresholds = thresholds;
    }

    /** The {@code rune_<name>} registry id (e.g. {@code "rune_bloodpact"}). */
    public String id() {
        return "rune_" + name().toLowerCase(java.util.Locale.ROOT);
    }

    public RuneFamily family() { return family; }
    public String display() { return display; }
    public Material material() { return material; }
    public List<RuneThreshold> thresholds() { return thresholds; }

    /** The highest {@code pieces} requirement among this rune's thresholds (for the HUD "X/4" ceiling; usually 4). */
    public int maxThreshold() {
        int max = 1;
        for (RuneThreshold t : thresholds) max = Math.max(max, t.pieces());
        return max;
    }

    /** Resolve a rune by its {@code rune_<id>} registry id, or null. */
    public static RuneType byId(String id) {
        if (id == null || !id.startsWith("rune_")) return null;
        String key = id.substring("rune_".length()).toUpperCase(java.util.Locale.ROOT);
        try {
            return valueOf(key);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** True if {@code id} is a Rune id ({@code rune_*}). */
    public static boolean isRuneId(String id) {
        return id != null && id.startsWith("rune_");
    }
}
