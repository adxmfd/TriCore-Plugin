package com.tricore.rpg.socket;

import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * The canon <b>Armor Stone</b> roster (R8). A Stone is a small, always-on, <b>capped</b> stat package socketed into
 * an armour piece's two Stone slots; its effect is summed across the (up to four) worn pieces by
 * {@link StoneEffectService} and then <b>hard-capped</b> to an explicit total — so armour-swapping can never stack a
 * value past its ceiling (the recompute fully clears and re-applies every keyed modifier on any change).
 *
 * <p>Each Stone declares how it is applied:
 * <ul>
 *   <li>{@link Kind#ATTRIBUTE} — a single keyed {@link AttributeModifier} of the capped sum (movement, health,
 *       knockback-resistance, attack-knockback, block-break, oxygen, water-movement, burning-time). {@link #sign}
 *       is {@code -1} for a Stone that <em>reduces</em> the attribute (Flame → shorter burning).</li>
 *   <li>{@link Kind#COMBAT} — read live from the worn-set snapshot by {@link StoneCombatListener} (defensive
 *       reductions {@code Guard/Feather/Ward/Fortitude} and the offensive {@code Precision}); never a per-item
 *       modifier, because those caps can't be expressed as a vanilla attribute.</li>
 *   <li>{@link Kind#REGEN} — read by {@link StoneCombatListener} on {@code EntityRegainHealthEvent} and applied
 *       ONLY to natural (food/peaceful) regen — never a blanket healing multiplier.</li>
 *   <li>{@link Kind#COOLDOWN} — read by {@link StoneEffectService}'s ticker to accelerate Tome-ability cooldown
 *       recovery, behind a STRICT global ceiling.</li>
 * </ul>
 *
 * <p>Values here are the INITIAL PLAYTEST DEFAULTS; each is config-tunable via
 * {@code dungeon.rpg.socket.stone.<id>.per-piece} / {@code .cap} (read with these as the in-code defaults). Materials
 * carry <b>no</b> custom model (R8 asset rule) — they render as their vanilla base; identity is PDC ({@code item_id}).
 */
public enum StoneStat {

    // ---- Attribute-backed Stones (capped keyed modifier applied by StoneEffectService) --------------------------
    SPEED("stone_speed", "Speed Stone", Material.SUGAR, EnumSet.of(ArmorPiece.BOOTS),
            Kind.ATTRIBUTE, Attribute.MOVEMENT_SPEED, AttributeModifier.Operation.MULTIPLY_SCALAR_1, 1,
            0.03, 0.03, Unit.PERCENT, "movement speed (boots only)"),
    SWIFTNESS("stone_swiftness", "Swiftness Stone", Material.RABBIT_FOOT, EnumSet.noneOf(ArmorPiece.class),
            Kind.ATTRIBUTE, Attribute.MOVEMENT_SPEED, AttributeModifier.Operation.MULTIPLY_SCALAR_1, 1,
            0.01, 0.04, Unit.PERCENT, "movement / sprint speed"),
    VITALITY("stone_vitality", "Vitality Stone", Material.GLISTERING_MELON_SLICE, EnumSet.noneOf(ArmorPiece.class),
            Kind.ATTRIBUTE, Attribute.MAX_HEALTH, AttributeModifier.Operation.ADD_NUMBER, 1,
            1.0, 6.0, Unit.HEALTH, "maximum health"),
    STEADFAST("stone_steadfast", "Steadfast Stone", Material.IRON_NUGGET, EnumSet.noneOf(ArmorPiece.class),
            Kind.ATTRIBUTE, Attribute.KNOCKBACK_RESISTANCE, AttributeModifier.Operation.ADD_NUMBER, 1,
            0.05, 0.20, Unit.PERCENT, "knockback resistance"),
    IMPACT("stone_impact", "Impact Stone", Material.COPPER_INGOT, EnumSet.noneOf(ArmorPiece.class),
            Kind.ATTRIBUTE, Attribute.ATTACK_KNOCKBACK, AttributeModifier.Operation.ADD_NUMBER, 1,
            0.15, 0.60, Unit.FLAT, "attack knockback"),
    HASTE("stone_haste", "Haste Stone", Material.PRISMARINE_SHARD, EnumSet.noneOf(ArmorPiece.class),
            Kind.ATTRIBUTE, Attribute.BLOCK_BREAK_SPEED, AttributeModifier.Operation.MULTIPLY_SCALAR_1, 1,
            0.04, 0.16, Unit.PERCENT, "mining speed"),
    AIR("stone_air", "Air Stone", Material.HEART_OF_THE_SEA, EnumSet.of(ArmorPiece.HELMET),
            Kind.ATTRIBUTE, Attribute.OXYGEN_BONUS, AttributeModifier.Operation.ADD_NUMBER, 1,
            2.0, 2.0, Unit.FLAT, "underwater breathing (helmet only)"),
    CURRENT("stone_current", "Current Stone", Material.PRISMARINE_CRYSTALS, EnumSet.of(ArmorPiece.LEGGINGS, ArmorPiece.BOOTS),
            Kind.ATTRIBUTE, Attribute.WATER_MOVEMENT_EFFICIENCY, AttributeModifier.Operation.ADD_NUMBER, 1,
            0.15, 0.30, Unit.PERCENT, "swim speed (legs / boots)"),
    FLAME("stone_flame", "Flame Stone", Material.MAGMA_CREAM, EnumSet.noneOf(ArmorPiece.class),
            Kind.ATTRIBUTE, Attribute.BURNING_TIME, AttributeModifier.Operation.MULTIPLY_SCALAR_1, -1,
            0.10, 0.40, Unit.PERCENT, "reduced fire duration"),

    // ---- Combat-listener Stones (defensive reductions + offensive Precision) ------------------------------------
    GUARD("stone_guard", "Guard Stone", Material.TURTLE_SCUTE, EnumSet.noneOf(ArmorPiece.class),
            Kind.COMBAT, null, null, 1, 0.02, 0.08, Unit.PERCENT, "reduced damage from hostile mobs"),
    FEATHER("stone_feather", "Feather Stone", Material.FEATHER, EnumSet.noneOf(ArmorPiece.class),
            Kind.COMBAT, null, null, 1, 0.08, 0.32, Unit.PERCENT, "reduced fall damage"),
    WARD("stone_ward", "Ward Stone", Material.SHULKER_SHELL, EnumSet.noneOf(ArmorPiece.class),
            Kind.COMBAT, null, null, 1, 0.04, 0.16, Unit.PERCENT, "reduced projectile damage"),
    FORTITUDE("stone_fortitude", "Fortitude Stone", Material.NETHERITE_INGOT, EnumSet.noneOf(ArmorPiece.class),
            Kind.COMBAT, null, null, 1, 0.05, 0.20, Unit.PERCENT, "reduced damage while low on health"),
    PRECISION("stone_precision", "Precision Stone", Material.ARROW, EnumSet.noneOf(ArmorPiece.class),
            Kind.COMBAT, null, null, 1, 0.04, 0.16, Unit.PERCENT, "bonus projectile damage vs mobs"),

    // ---- Natural-regen Stone (EntityRegainHealthEvent, natural regen ONLY) ---------------------------------------
    RECOVERY("stone_recovery", "Recovery Stone", Material.GLOW_BERRIES, EnumSet.noneOf(ArmorPiece.class),
            Kind.REGEN, null, null, 1, 0.10, 0.40, Unit.PERCENT, "faster natural regeneration"),

    // ---- Cooldown Stone (ticker-driven Tome cooldown recovery; STRICT global ceiling) ---------------------------
    ABILITY("stone_ability", "Ability Stone", Material.GLOWSTONE_DUST, EnumSet.noneOf(ArmorPiece.class),
            Kind.COOLDOWN, null, null, 1, 0.03, 0.12, Unit.PERCENT, "faster Tome ability cooldowns");

    /** How the Stone's summed value is applied to the wearer. */
    public enum Kind { ATTRIBUTE, COMBAT, REGEN, COOLDOWN }

    /** How the value renders in lore/descriptions. */
    public enum Unit { PERCENT, HEALTH, FLAT }

    /** A HARD ceiling on the Ability (cooldown-reduction) Stone total, enforced regardless of config (STRICT cap). */
    public static final double ABILITY_HARD_CAP = 0.20;

    private final String id;
    private final String display;
    private final Material material;
    private final Set<ArmorPiece> restriction; // empty = any piece
    private final Kind kind;
    private final Attribute attribute;
    private final AttributeModifier.Operation operation;
    private final double sign;
    private final double defPerPiece;
    private final double defCap;
    private final Unit unit;
    private final String desc;

    StoneStat(String id, String display, Material material, Set<ArmorPiece> restriction, Kind kind,
              Attribute attribute, AttributeModifier.Operation operation, double sign,
              double defPerPiece, double defCap, Unit unit, String desc) {
        this.id = id;
        this.display = display;
        this.material = material;
        this.restriction = restriction;
        this.kind = kind;
        this.attribute = attribute;
        this.operation = operation;
        this.sign = sign;
        this.defPerPiece = defPerPiece;
        this.defCap = defCap;
        this.unit = unit;
        this.desc = desc;
    }

    public String id() { return id; }
    public String display() { return display; }
    public Material material() { return material; }
    public Set<ArmorPiece> restriction() { return restriction; }
    public Kind kind() { return kind; }
    public Attribute attribute() { return attribute; }
    public AttributeModifier.Operation operation() { return operation; }
    public double sign() { return sign; }
    public double defPerPiece() { return defPerPiece; }
    public double defCap() { return defCap; }
    public Unit unit() { return unit; }
    public String desc() { return desc; }

    /** True if this Stone may be socketed into {@code piece} (no restriction = any piece). */
    public boolean allowsPiece(ArmorPiece piece) {
        return restriction.isEmpty() || (piece != null && restriction.contains(piece));
    }

    /** A short human restriction label ({@code "any piece"}, {@code "boots only"}, {@code "legs / boots"}). */
    public String restrictionLabel() {
        if (restriction.isEmpty()) return "any piece";
        StringBuilder sb = new StringBuilder();
        for (ArmorPiece p : restriction) {
            if (sb.length() > 0) sb.append(" / ");
            sb.append(p.label());
        }
        return sb + " only";
    }

    /** Render a value in this Stone's unit ({@code 0.08 → "8%"}, {@code 6.0 → "3 hearts"}, {@code 0.6 → "0.6"}). */
    public String format(double value) {
        return switch (unit) {
            case PERCENT -> Math.round(value * 100) + "%";
            case HEALTH -> trim(value / 2.0) + (value == 2.0 ? " heart" : " hearts");
            case FLAT -> trim(value);
        };
    }

    private static String trim(double v) {
        return v == Math.floor(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    /** Resolve a Stone by its {@code stone_<id>} registry id, or null. */
    public static StoneStat byId(String id) {
        if (id == null) return null;
        for (StoneStat s : values()) if (s.id.equals(id)) return s;
        return null;
    }

    /** True if {@code id} is a Stone id ({@code stone_*}). */
    public static boolean isStoneId(String id) {
        return id != null && id.startsWith("stone_");
    }
}
