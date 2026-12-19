package com.tricore.rpg.style;

import com.tricore.rpg.weapon.VanillaWeaponCategory;

import java.util.Locale;

/**
 * A <b>Weapon Style</b> (REDESIGN §R2.6 / §R2.7) — a permanent-ish specialization attached to the player's own
 * vanilla weapon that gives it a real combat identity: fixed vanilla-attribute tradeoffs (attack damage / attack
 * speed / reach), ability geometry, Tome compatibility, and VFX/audio. It is stored authoritatively in the
 * {@code weapon_style} PDC key by {@link WeaponStyleService}; it adds <b>no</b> rarity, RPG stats, gear-score,
 * random affixes, or independent levelling.
 *
 * <p><b>R2.7 — real archetype tradeoffs (not RPG stats):</b> a Style now carries {@link #damageMult}/{@link
 * #speedMult}/{@link #reachDelta}. These are <em>fixed multipliers on the underlying weapon's vanilla base</em>, so
 * a Diamond Greatsword and a Netherite/Masterwork Greatsword share the Greatsword identity while still respecting
 * material/tier progression: {@code material/tier base → Style multiplier → enchantments → final}. The service
 * reads the material's vanilla defaults at apply-time and re-derives the numbers, so they never bake in stale.
 *
 * <p><b>Visuals are vanilla (2026-09-19):</b> a styled weapon keeps its <b>real vanilla appearance</b> — there is
 * no custom resource-pack model. Identity is combat behaviour + lore + Tome compatibility + Tome-ability VFX. Each
 * style belongs to a vanilla {@link VanillaWeaponCategory} family (SWORD or BOW); {@code STANDARD_*} means "no
 * specialization applied" and carries no attribute changes and no style lore.
 */
public enum WeaponStyle {
    // ---- SWORD family (attribute cadence applies) — multipliers are the R2.7 initial balance targets ----
    STANDARD_SWORD("standard_sword", "Standard Sword", VanillaWeaponCategory.SWORD, true,
            1.00, 1.00, 0.0, null, null),
    LONGSWORD("longsword", "Longsword", VanillaWeaponCategory.SWORD, false,
            1.10, 0.85, 0.6, "Reach Weapon", "Measured attacks • Extended reach"),
    GREATSWORD("greatsword", "Greatsword", VanillaWeaponCategory.SWORD, false,
            1.40, 0.65, 0.0, "Heavy Weapon", "Slow attacks • Devastating blows"),
    DAGGER("dagger", "Dagger", VanillaWeaponCategory.SWORD, false,
            0.65, 1.70, -0.5, "Light Weapon", "Rapid attacks • Reduced reach"),
    KATANA("katana", "Katana", VanillaWeaponCategory.SWORD, false,
            0.90, 1.25, 0.0, "Precision Weapon", "Swift attacks • Timing focused"),
    // R8 BOSS UNIQUE — Gravekeeper's Greatslab (bossunique_gravekeeper): the heaviest sword archetype, strictly beyond
    // the ordinary Greatsword (more damage, slower, longer reach). The displayed attack damage is still clamped ≤18 by
    // WeaponStyleService (spine §3): on a NETHERITE_SWORD base (+7) this lands ~12.8 displayed — high but balanced.
    GRAVEKEEPER_GREATSLAB("gravekeeper_greatslab", "Gravekeeper's Greatslab", VanillaWeaponCategory.SWORD, false,
            1.60, 0.60, 0.4, "Colossal Weapon", "Devastating soul-cleaves • Very slow"),
    // Phase-10 CASTER BOSS UNIQUES (SWORD) — Reliquary of the Hollow (bossunique_hollow, DIAMOND_SWORD) and Astral
    // Singularity (bossunique_voidkeeper, NETHERITE_SWORD). Unlike the martial Greatslab these are CASTERS: their
    // boss-tier power is the baked SPELL (Echo Nova / Gravity Well), so the sword itself trades a little base melee for
    // caster tempo — a real, modest attribute tradeoff (a non-standard sword style MUST modify attributes; the displayed
    // attack damage is still re-derived per material by WeaponStyleService and clamped ≤18 per spine §3).
    HOLLOW_RELIQUARY("hollow_reliquary", "Reliquary of the Hollow", VanillaWeaponCategory.SWORD, false,
            0.90, 1.15, 0.0, "Caster Relic", "Sonic nova • Hollow echo"),
    ASTRAL_SINGULARITY("astral_singularity", "Astral Singularity", VanillaWeaponCategory.SWORD, false,
            0.90, 1.10, 0.6, "Caster Relic", "Gravity well • Astral reach"),
    // ---- BOW family (identity is draw/projectile behaviour — bows have no melee attack attributes) ----
    STANDARD_BOW("standard_bow", "Standard Bow", VanillaWeaponCategory.BOW, true,
            1.00, 1.00, 0.0, null, null),
    SHORTBOW("shortbow", "Shortbow", VanillaWeaponCategory.BOW, false,
            1.00, 1.00, 0.0, "Light Bow", "Rapid draw • Mobile"),
    LONGBOW("longbow", "Longbow", VanillaWeaponCategory.BOW, false,
            1.00, 1.00, 0.0, "Heavy Bow", "Full draw • Long range"),
    GREATBOW("greatbow", "Greatbow", VanillaWeaponCategory.BOW, false,
            1.00, 1.00, 0.0, "Siege Bow", "Heavy shot • Piercing"),
    // R8 BOSS UNIQUE — Broodmother's Sting (bossunique_broodmother): bows carry no melee attributes (every bow style is
    // 1.0/1.0/0.0), so this is a pure IDENTITY style — the boss-tier power is the baked Homing Venom swarm, not stats.
    BROODMOTHER_STING("broodmother_sting", "Broodmother's Sting", VanillaWeaponCategory.BOW, false,
            1.00, 1.00, 0.0, "Venom Bow", "Homing swarm • Poison"),
    // ---- AXE family (melee attribute cadence applies) ----
    STANDARD_AXE("standard_axe", "Standard Axe", VanillaWeaponCategory.AXE, true,
            1.00, 1.00, 0.0, null, null),
    BATTLEAXE("battleaxe", "Battleaxe", VanillaWeaponCategory.AXE, false,
            1.15, 0.85, 0.0, "Heavy Weapon", "Crushing swings • Slower recovery"),
    HATCHET("hatchet", "Hatchet", VanillaWeaponCategory.AXE, false,
            0.80, 1.35, -0.2, "Light Weapon", "Fast chops • Shorter reach"),
    // ---- SPEAR family (melee; reach is the identity) ----
    STANDARD_SPEAR("standard_spear", "Standard Spear", VanillaWeaponCategory.SPEAR, true,
            1.00, 1.00, 0.0, null, null),
    PIKE("pike", "Pike", VanillaWeaponCategory.SPEAR, false,
            1.05, 0.90, 0.7, "Reach Weapon", "Long thrusts • Keeps foes at bay"),
    HALBERD("halberd", "Halberd", VanillaWeaponCategory.SPEAR, false,
            1.20, 0.75, 0.4, "Heavy Polearm", "Devastating sweeps • Slow"),
    // ---- MACE family (melee; the smash is the identity) ----
    STANDARD_MACE("standard_mace", "Standard Mace", VanillaWeaponCategory.MACE, true,
            1.00, 1.00, 0.0, null, null),
    WARHAMMER("warhammer", "Warhammer", VanillaWeaponCategory.MACE, false,
            1.20, 0.80, 0.0, "Heavy Weapon", "Bone-breaking blows • Slow"),
    FLANGED_MACE("flanged_mace", "Flanged Mace", VanillaWeaponCategory.MACE, false,
            1.05, 1.10, 0.0, "Balanced Weapon", "Quicker recovery • Reliable"),
    // ---- TRIDENT family (melee-capable; throw stays vanilla) ----
    STANDARD_TRIDENT("standard_trident", "Standard Trident", VanillaWeaponCategory.TRIDENT, true,
            1.00, 1.00, 0.0, null, null),
    WARGLAIVE("warglaive", "Warglaive", VanillaWeaponCategory.TRIDENT, false,
            0.90, 1.25, 0.2, "Light Polearm", "Swift jabs • Extra reach"),
    TIDEBREAKER("tidebreaker", "Tidebreaker", VanillaWeaponCategory.TRIDENT, false,
            1.15, 0.85, 0.0, "Heavy Polearm", "Sweeping tides • Slower"),
    // ---- CROSSBOW family (identity/behaviour only — no melee attributes, like bows) ----
    STANDARD_CROSSBOW("standard_crossbow", "Standard Crossbow", VanillaWeaponCategory.CROSSBOW, true,
            1.00, 1.00, 0.0, null, null),
    HEAVY_CROSSBOW("heavy_crossbow", "Heavy Crossbow", VanillaWeaponCategory.CROSSBOW, false,
            1.00, 1.00, 0.0, "Siege Crossbow", "Punishing bolts • Slow reload"),
    REPEATING_CROSSBOW("repeating_crossbow", "Repeating Crossbow", VanillaWeaponCategory.CROSSBOW, false,
            1.00, 1.00, 0.0, "Light Crossbow", "Rapid bolts • Mobile"),
    // ---- SHIELD family (defensive identity only — no attack attributes) ----
    STANDARD_SHIELD("standard_shield", "Standard Shield", VanillaWeaponCategory.SHIELD, true,
            1.00, 1.00, 0.0, null, null),
    TOWER_SHIELD("tower_shield", "Tower Shield", VanillaWeaponCategory.SHIELD, false,
            1.00, 1.00, 0.0, "Heavy Shield", "Greater guard • Steadfast"),
    BUCKLER("buckler", "Buckler", VanillaWeaponCategory.SHIELD, false,
            1.00, 1.00, 0.0, "Light Shield", "Nimble parries • Mobile"),
    // R8 BOSS UNIQUE — Emberwarden's Bulwark (bossunique_emberwarden): a shield carries no attack attributes, so this
    // is a defensive IDENTITY style — the boss-tier power is the baked Forge Ward stance (Resistance/Absorption + ember
    // retaliation), not stats.
    EMBERWARDEN_BULWARK("emberwarden_bulwark", "Emberwarden's Bulwark", VanillaWeaponCategory.SHIELD, false,
            1.00, 1.00, 0.0, "Forge Shield", "Ember aegis • Steadfast");

    private final String id;
    private final String displayName;
    private final VanillaWeaponCategory baseCategory;
    private final boolean standard;
    private final double damageMult;
    private final double speedMult;
    private final double reachDelta;
    private final String headline;
    private final String subline;

    WeaponStyle(String id, String displayName, VanillaWeaponCategory baseCategory, boolean standard,
                double damageMult, double speedMult, double reachDelta, String headline, String subline) {
        this.id = id;
        this.displayName = displayName;
        this.baseCategory = baseCategory;
        this.standard = standard;
        this.damageMult = damageMult;
        this.speedMult = speedMult;
        this.reachDelta = reachDelta;
        this.headline = headline;
        this.subline = subline;
    }

    /** The PDC value (e.g. {@code "greatsword"}). */
    public String id() { return id; }

    /** Human display name (e.g. {@code "Greatsword"}). */
    public String displayName() { return displayName; }

    /** The vanilla category (SWORD/BOW) this style specializes. */
    public VanillaWeaponCategory baseCategory() { return baseCategory; }

    /** True for the two "no specialization" styles. */
    public boolean isStandard() { return standard; }

    /** Multiplier on the weapon's vanilla base <b>attack damage</b> (1.0 = unchanged). */
    public double damageMult() { return damageMult; }

    /** Multiplier on the weapon's vanilla base <b>attack speed</b> (1.0 = unchanged; &gt;1 = faster). */
    public double speedMult() { return speedMult; }

    /** Additive change to the weapon's <b>entity interaction range</b> in blocks (0 = unchanged; clamped ≤4.2). */
    public double reachDelta() { return reachDelta; }

    /** True if this style changes any vanilla attribute (so the service should write an attribute modifier set). */
    public boolean modifiesAttributes() {
        return damageMult != 1.0 || speedMult != 1.0 || reachDelta != 0.0;
    }

    /** The bold identity line ("Heavy Weapon"), or null for the standard styles (which show no style lore). */
    public String headline() { return headline; }

    /** The descriptive sub-line ("Slow attacks • Devastating blows"), or null for the standard styles. */
    public String subline() { return subline; }

    /** Resolve a style from its stored id (case-insensitive), or null if unknown. */
    public static WeaponStyle fromId(String id) {
        if (id == null) return null;
        String norm = id.trim().toLowerCase(Locale.ROOT);
        for (WeaponStyle s : values()) {
            if (s.id.equals(norm)) return s;
        }
        return null;
    }

    /** The standard (unspecialized) style for a vanilla category (every family now has styles, R8). */
    public static WeaponStyle standardFor(VanillaWeaponCategory cat) {
        return switch (cat) {
            case SWORD -> STANDARD_SWORD;
            case BOW -> STANDARD_BOW;
            case AXE -> STANDARD_AXE;
            case SPEAR -> STANDARD_SPEAR;
            case MACE -> STANDARD_MACE;
            case CROSSBOW -> STANDARD_CROSSBOW;
            case TRIDENT -> STANDARD_TRIDENT;
            case SHIELD -> STANDARD_SHIELD;
        };
    }

    /** True if this style can be applied to a vanilla item of {@code category}. */
    public boolean appliesTo(VanillaWeaponCategory category) {
        return baseCategory == category;
    }
}
