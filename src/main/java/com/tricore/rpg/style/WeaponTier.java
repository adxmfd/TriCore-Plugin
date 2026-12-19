package com.tricore.rpg.style;

import java.util.Locale;

/**
 * A post-Netherite <b>equipment tier</b> (REDESIGN §R3 / {@code canon/tiers.md}) — the growth axis the Smithing Table
 * applies on top of vanilla material: {@code Diamond → Netherite → Forged → Tempered → Masterwork}. A tier is stored
 * authoritatively in the {@code item_tier} PDC key; it adds <b>no</b> rarity, RPG stats, gear-score, or random rolls —
 * only a modest, capped, Minecraft-scale bump to the weapon's real attributes plus (later) a raised enhanced-enchant
 * ceiling and its Tome's individual improvement.
 *
 * <p><b>Scale-safe, exactly like {@link WeaponStyle}:</b> a tier carries fixed <em>multipliers on the weapon's own
 * vanilla base</em> ({@link #damageMult}/{@link #speedMult}), which {@link WeaponStyleService} composes with the Style
 * multipliers on the material's default attributes — never a baked number. So a Forged, a Tempered, and a Masterwork
 * Greatsword all read the material's current base and re-derive their numbers, and an R3 tier upgrade recalculates
 * (via {@link WeaponStyleService#refresh}) rather than leaving anything stale. Bonuses are deliberately small — tiers
 * add capability + identity, not raw-number inflation, and the final attack damage is clamped to the spine §3 band.
 *
 * <p>{@link #NETHERITE} is the baseline (identity multipliers of 1.0) — a weapon with no {@code item_tier} stamp, or a
 * stamp of {@code netherite}, behaves as pure vanilla material. Tiering is <b>sequential</b>: the Smithing flow only
 * upgrades a weapon to its immediate {@link #next()} tier.
 */
public enum WeaponTier {
    // Weapon axis: damageMult, speedMult. Armor axis (R8): armorMult, toughnessMult, knockbackResistAdd — modest,
    // capped bumps to REAL vanilla armor attributes (no fake defense stat); Masterwork is best-legit, not invincible.
    NETHERITE("netherite", "Netherite", 1.00, 1.00, 1.00, 1.00, 0.00),
    FORGED("forged", "Forged", 1.06, 1.00, 1.05, 1.00, 0.00),
    TEMPERED("tempered", "Tempered", 1.13, 1.00, 1.10, 1.05, 0.00),
    MASTERWORK("masterwork", "Masterwork", 1.20, 1.00, 1.15, 1.10, 0.05);

    private final String id;
    private final String displayName;
    private final double damageMult;
    private final double speedMult;
    private final double armorMult;
    private final double toughnessMult;
    private final double knockbackResistAdd;

    WeaponTier(String id, String displayName, double damageMult, double speedMult,
               double armorMult, double toughnessMult, double knockbackResistAdd) {
        this.id = id;
        this.displayName = displayName;
        this.damageMult = damageMult;
        this.speedMult = speedMult;
        this.armorMult = armorMult;
        this.toughnessMult = toughnessMult;
        this.knockbackResistAdd = knockbackResistAdd;
    }

    /** The {@code item_tier} PDC value (e.g. {@code "forged"}). */
    public String id() { return id; }

    /** Human display name (e.g. {@code "Forged"}) — also the footer word (upper-cased by the renderer). */
    public String displayName() { return displayName; }

    /** Multiplier on the weapon's vanilla base <b>attack damage</b> (1.0 = unchanged) — composes with the Style. */
    public double damageMult() { return damageMult; }

    /** Multiplier on the weapon's vanilla base <b>attack speed</b> (1.0 = unchanged) — composes with the Style. */
    public double speedMult() { return speedMult; }

    /** True if this tier changes any vanilla weapon attribute (Netherite/baseline does not). */
    public boolean modifiesAttributes() {
        return damageMult != 1.0 || speedMult != 1.0;
    }

    /** Multiplier on a piece's vanilla base <b>armor</b> (R8; 1.0 = unchanged). */
    public double armorMult() { return armorMult; }

    /** Multiplier on a piece's vanilla base <b>armor toughness</b> (R8; 1.0 = unchanged). */
    public double toughnessMult() { return toughnessMult; }

    /** Additive <b>knockback resistance</b> this tier grants per armour piece (R8; 0.0 = none). */
    public double knockbackResistAdd() { return knockbackResistAdd; }

    /** True if this tier changes any vanilla armor attribute (Netherite/baseline does not). */
    public boolean modifiesArmor() {
        return armorMult != 1.0 || toughnessMult != 1.0 || knockbackResistAdd != 0.0;
    }

    /** The next tier up in the sequential ladder, or null if this is the top (Masterwork). */
    public WeaponTier next() {
        return switch (this) {
            case NETHERITE -> FORGED;
            case FORGED -> TEMPERED;
            case TEMPERED -> MASTERWORK;
            case MASTERWORK -> null;
        };
    }

    /**
     * Resolve a tier from its stored {@code item_tier} PDC (case-insensitive). A null/blank/absent stamp is
     * {@link #NETHERITE} (baseline) — a plain Netherite weapon reads as the base tier, not "unknown".
     */
    public static WeaponTier fromPdc(String id) {
        if (id == null || id.isBlank()) return NETHERITE;
        String norm = id.trim().toLowerCase(Locale.ROOT);
        for (WeaponTier t : values()) {
            if (t.id.equals(norm)) return t;
        }
        return NETHERITE;
    }
}
