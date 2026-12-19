package com.tricore.dungeon.mob;

import org.bukkit.entity.EntityType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The authoritative dungeon-mob catalog ({@code dungeon-combat} spec Part 1/2/10) — one entry per authored enemy, each
 * a recognizable vanilla base entity given a distinct dungeon role via a fixed set of NORMAL-baseline stats. This is
 * the single source of a mob's identity; {@link DungeonMobFactory} resolves an entry into a live entity and
 * {@link MobScaling}/{@link EncounterPlanner} scale/compose them. Pure data — no Bukkit spawning here.
 *
 * <p>Base HP values are the Crypt roster from the spec (Walker 65 … Miniboss 520). Base damage is the mob's Normal
 * attack-damage attribute (harder-hitting than the vanilla base for the same entity — that is the whole point). All
 * numbers are Normal-baseline, difficulty-1.0, solo; {@link MobScaling} applies difficulty + party scaling on top.
 *
 * @param id          stable lowercase id (used in PDC tags + the {@code /tricore dungeon mobspawn|mobinfo} commands)
 * @param displayName thematic name shown above promoted mobs / in mobinfo
 * @param family      the roster this belongs to
 * @param entity      the vanilla base entity
 * @param mobClass    NORMAL / ELITE / MINIBOSS (presentation + reward eligibility)
 * @param baseHp      Normal-baseline max health
 * @param baseDamage  Normal-baseline attack-damage attribute (set absolutely, not multiplied off the vanilla base)
 * @param armor       ARMOR attribute value applied when {@code armorKit == NONE} (worn armour supplies it otherwise)
 * @param armorToughness ARMOR_TOUGHNESS attribute value (always applied on top; iron gear grants no toughness)
 * @param speedMult   MOVEMENT_SPEED multiplier on the entity's vanilla base speed (1.0 = vanilla; <1 slower)
 * @param knockbackResist KNOCKBACK_RESISTANCE (0..1; 1 = immovable)
 * @param sizeScale   SCALE attribute (1.0 = vanilla size; >1 for brutes/minibosses for battlefield presence)
 * @param armorKit    how armour is realised (visible worn plate vs. the attribute)
 * @param ability     the mob's authored special mechanic ({@link MobAbility#NONE} for pure stat mobs)
 */
public record DungeonMobType(
        String id,
        String displayName,
        MobFamily family,
        EntityType entity,
        MobClass mobClass,
        double baseHp,
        double baseDamage,
        double armor,
        double armorToughness,
        double speedMult,
        double knockbackResist,
        double sizeScale,
        MobArmorKit armorKit,
        MobAbility ability) {

    // ------------------------------------------------------------------ Crypt roster (spec Part 2)

    /** Basic durable melee — the most common Crypt enemy. */
    public static final DungeonMobType CRYPT_WALKER = new DungeonMobType(
            "crypt_walker", "Crypt Walker", MobFamily.CRYPT, EntityType.ZOMBIE, MobClass.NORMAL,
            65, 6.0, 0, 0, 1.00, 0.0, 1.00, MobArmorKit.NONE, MobAbility.NONE);

    /** Ranged pressure — occasional Slow/Weakness arrow. */
    public static final DungeonMobType BONE_ARCHER = new DungeonMobType(
            "bone_archer", "Bone Archer", MobFamily.CRYPT, EntityType.SKELETON, MobClass.NORMAL,
            55, 3.0, 0, 0, 1.00, 0.0, 1.00, MobArmorKit.NONE, MobAbility.CURSED_ARROW);

    /** Armored frontline — meaningful armour, high knockback resistance, slower, harder-hitting. */
    public static final DungeonMobType GRAVEGUARD = new DungeonMobType(
            "graveguard", "Graveguard", MobFamily.CRYPT, EntityType.ZOMBIE, MobClass.NORMAL,
            110, 9.0, 0, 2, 0.78, 0.6, 1.05, MobArmorKit.IRON_PARTIAL, MobAbility.NONE);

    /** Fast melee — periodic telegraphed lunge. */
    public static final DungeonMobType CRYPT_REAVER = new DungeonMobType(
            "crypt_reaver", "Crypt Reaver", MobFamily.CRYPT, EntityType.ZOMBIE, MobClass.NORMAL,
            85, 7.0, 0, 0, 1.32, 0.0, 0.95, MobArmorKit.NONE, MobAbility.LUNGE);

    /** Mobile disruptor — short reposition/blink; readable and fair. Vex policy 2026-09-26: a ground WITHER_SKELETON
     * (undead, fully room-containable) instead of a Vex, so it can't fly/phase out of an authored room; the BLINK gives
     * it the teleport identity while the room geofence keeps it home. */
    public static final DungeonMobType SOUL_WRAITH = new DungeonMobType(
            "soul_wraith", "Soul Wraith", MobFamily.CRYPT, EntityType.WITHER_SKELETON, MobClass.NORMAL,
            70, 6.0, 0, 0, 1.00, 0.0, 1.30, MobArmorKit.NONE, MobAbility.BLINK);

    /** Area denial — periodic small poison zone. */
    public static final DungeonMobType PLAGUEBEARER = new DungeonMobType(
            "plaguebearer", "Plaguebearer", MobFamily.CRYPT, EntityType.ZOMBIE, MobClass.NORMAL,
            90, 5.0, 2, 0, 0.80, 0.2, 1.10, MobArmorKit.NONE, MobAbility.PLAGUE_ZONE);

    /** Support / priority target — heals nearby dungeon undead on a slow, obvious cast. */
    public static final DungeonMobType CRYPT_PRIEST = new DungeonMobType(
            "crypt_priest", "Crypt Priest", MobFamily.CRYPT, EntityType.ZOMBIE_VILLAGER, MobClass.NORMAL,
            80, 3.0, 2, 0, 0.90, 0.1, 1.00, MobArmorKit.NONE, MobAbility.MEND);

    /** Heavy normal enemy — slow, high knockback resistance, telegraphed heavy slam, big presence. */
    public static final DungeonMobType BONE_BRUTE = new DungeonMobType(
            "bone_brute", "Bone Brute", MobFamily.CRYPT, EntityType.WITHER_SKELETON, MobClass.NORMAL,
            160, 10.0, 6, 2, 0.72, 0.85, 1.25, MobArmorKit.NONE, MobAbility.BRUTE_SLAM);

    /** Rare elite — a stronger Graveguard baseline with one enhanced mechanic + an elite marker/glow. */
    public static final DungeonMobType ELITE_GRAVEGUARD = new DungeonMobType(
            "elite_graveguard", "Graveguard Captain", MobFamily.CRYPT, EntityType.ZOMBIE, MobClass.ELITE,
            260, 12.0, 0, 4, 0.80, 0.7, 1.15, MobArmorKit.IRON_FULL, MobAbility.GUARD_SLAM);

    /** Rare room encounter — a small real moveset, NOT the Gravekeeper boss. */
    public static final DungeonMobType CRYPT_MINIBOSS = new DungeonMobType(
            "crypt_miniboss", "Tomb Herald", MobFamily.CRYPT, EntityType.WITHER_SKELETON, MobClass.MINIBOSS,
            520, 13.0, 8, 3, 0.90, 0.6, 1.40, MobArmorKit.NONE, MobAbility.MINIBOSS_KIT);

    // ------------------------------------------------------------------ Infested Mines roster (spec Phase 4)
    // Theme: spiders + venom + webs. Ranged pressure via a skeleton archer; control via a web snare; a leaping brood.

    public static final DungeonMobType INFESTED_MINER = new DungeonMobType(
            "mines_miner", "Infested Miner", MobFamily.MINES, EntityType.ZOMBIE, MobClass.NORMAL,
            70, 6.5, 0, 0, 1.00, 0.0, 1.00, MobArmorKit.NONE, MobAbility.NONE);
    public static final DungeonMobType WEB_ARCHER = new DungeonMobType(
            "mines_web_archer", "Web Archer", MobFamily.MINES, EntityType.SKELETON, MobClass.NORMAL,
            60, 3.0, 0, 0, 1.00, 0.0, 1.00, MobArmorKit.NONE, MobAbility.CURSED_ARROW);
    public static final DungeonMobType CAVE_STALKER = new DungeonMobType(
            "mines_cave_stalker", "Cave Stalker", MobFamily.MINES, EntityType.CAVE_SPIDER, MobClass.NORMAL,
            65, 6.0, 0, 0, 1.25, 0.0, 1.00, MobArmorKit.NONE, MobAbility.LUNGE);
    public static final DungeonMobType BROODLING = new DungeonMobType(
            "mines_broodling", "Broodling", MobFamily.MINES, EntityType.SPIDER, MobClass.NORMAL,
            75, 5.0, 0, 0, 1.20, 0.0, 0.85, MobArmorKit.NONE, MobAbility.NONE);
    public static final DungeonMobType CHITIN_GUARD = new DungeonMobType(
            "mines_chitin_guard", "Chitin Guard", MobFamily.MINES, EntityType.HUSK, MobClass.NORMAL,
            120, 9.0, 0, 2, 0.80, 0.6, 1.05, MobArmorKit.IRON_PARTIAL, MobAbility.NONE);
    public static final DungeonMobType VENOM_SPITTER = new DungeonMobType(
            "mines_venom_spitter", "Venom Spitter", MobFamily.MINES, EntityType.SPIDER, MobClass.NORMAL,
            85, 5.0, 2, 0, 0.85, 0.2, 1.10, MobArmorKit.NONE, MobAbility.PLAGUE_ZONE);
    public static final DungeonMobType WEBBINDER = new DungeonMobType(
            "mines_webbinder", "Webbinder", MobFamily.MINES, EntityType.CAVE_SPIDER, MobClass.NORMAL,
            90, 4.0, 2, 0, 0.90, 0.1, 1.05, MobArmorKit.NONE, MobAbility.WEB_SNARE);
    public static final DungeonMobType TUNNEL_BRUTE = new DungeonMobType(
            "mines_tunnel_brute", "Tunnel Brute", MobFamily.MINES, EntityType.ZOMBIE, MobClass.NORMAL,
            170, 10.0, 6, 2, 0.72, 0.85, 1.25, MobArmorKit.NONE, MobAbility.BRUTE_SLAM);
    public static final DungeonMobType ELITE_CHITIN_CAPTAIN = new DungeonMobType(
            "mines_elite_chitin", "Chitin Captain", MobFamily.MINES, EntityType.HUSK, MobClass.ELITE,
            270, 12.0, 0, 4, 0.80, 0.7, 1.15, MobArmorKit.IRON_FULL, MobAbility.GUARD_SLAM);
    public static final DungeonMobType BROOD_CHAMPION = new DungeonMobType(
            "mines_brood_champion", "Brood Champion", MobFamily.MINES, EntityType.SPIDER, MobClass.MINIBOSS,
            560, 13.0, 6, 3, 1.00, 0.5, 1.60, MobArmorKit.NONE, MobAbility.MINIBOSS_KIT);

    // ------------------------------------------------------------------ Bastion (Forge) roster (spec Phase 4)
    // Theme: forge soldiers + magma + heavy armour. Ranged fire via a Blaze; a flamecaller support that mends.

    public static final DungeonMobType FORGE_SOLDIER = new DungeonMobType(
            "bastion_soldier", "Forge Soldier", MobFamily.BASTION, EntityType.ZOMBIE, MobClass.NORMAL,
            80, 7.0, 0, 1, 0.95, 0.1, 1.00, MobArmorKit.IRON_PARTIAL, MobAbility.NONE);
    public static final DungeonMobType EMBER_ARCHER = new DungeonMobType(
            "bastion_ember_archer", "Ember Archer", MobFamily.BASTION, EntityType.SKELETON, MobClass.NORMAL,
            65, 3.0, 0, 0, 1.00, 0.0, 1.00, MobArmorKit.NONE, MobAbility.CURSED_ARROW);
    public static final DungeonMobType ASH_GUARD = new DungeonMobType(
            "bastion_ash_guard", "Ash Guard", MobFamily.BASTION, EntityType.HUSK, MobClass.NORMAL,
            125, 9.0, 0, 2, 0.80, 0.6, 1.05, MobArmorKit.IRON_PARTIAL, MobAbility.NONE);
    public static final DungeonMobType FORGE_REAVER = new DungeonMobType(
            "bastion_reaver", "Forge Reaver", MobFamily.BASTION, EntityType.ZOMBIE, MobClass.NORMAL,
            95, 8.0, 0, 0, 1.30, 0.0, 0.95, MobArmorKit.NONE, MobAbility.LUNGE);
    public static final DungeonMobType MAGMA_CASTER = new DungeonMobType(
            "bastion_magma_caster", "Magma Caster", MobFamily.BASTION, EntityType.BLAZE, MobClass.NORMAL,
            90, 5.0, 0, 0, 1.00, 0.2, 1.00, MobArmorKit.NONE, MobAbility.NONE);
    public static final DungeonMobType IRONBOUND_GUARD = new DungeonMobType(
            "bastion_ironbound", "Ironbound Guard", MobFamily.BASTION, EntityType.HUSK, MobClass.NORMAL,
            150, 9.0, 0, 4, 0.68, 0.9, 1.15, MobArmorKit.IRON_FULL, MobAbility.NONE);
    public static final DungeonMobType FLAMECALLER = new DungeonMobType(
            "bastion_flamecaller", "Flamecaller", MobFamily.BASTION, EntityType.ZOMBIE_VILLAGER, MobClass.NORMAL,
            90, 3.0, 2, 0, 0.90, 0.1, 1.00, MobArmorKit.NONE, MobAbility.MEND);
    public static final DungeonMobType MAGMA_BRUTE = new DungeonMobType(
            "bastion_magma_brute", "Magma Brute", MobFamily.BASTION, EntityType.WITHER_SKELETON, MobClass.NORMAL,
            180, 10.0, 6, 2, 0.72, 0.85, 1.25, MobArmorKit.NONE, MobAbility.BRUTE_SLAM);
    public static final DungeonMobType ELITE_FORGE_CAPTAIN = new DungeonMobType(
            "bastion_elite_captain", "Forge Captain", MobFamily.BASTION, EntityType.ZOMBIE, MobClass.ELITE,
            280, 12.0, 0, 4, 0.80, 0.7, 1.15, MobArmorKit.IRON_FULL, MobAbility.GUARD_SLAM);
    public static final DungeonMobType INFERNAL_CHAMPION = new DungeonMobType(
            "bastion_infernal_champion", "Infernal Champion", MobFamily.BASTION, EntityType.WITHER_SKELETON, MobClass.MINIBOSS,
            600, 14.0, 8, 3, 0.92, 0.6, 1.45, MobArmorKit.NONE, MobAbility.MINIBOSS_KIT);

    // ------------------------------------------------------------------ Sculk Catacombs roster (spec Phase 4)
    // Theme: sculk + echo + sonic. Control via a shrieker snare; a resonant caster's sonic burst; a blink ambusher.

    public static final DungeonMobType SCULK_THRALL = new DungeonMobType(
            "catacombs_thrall", "Sculk Thrall", MobFamily.CATACOMBS, EntityType.ZOMBIE, MobClass.NORMAL,
            75, 6.5, 0, 0, 1.00, 0.0, 1.00, MobArmorKit.NONE, MobAbility.NONE);
    public static final DungeonMobType ECHO_ARCHER = new DungeonMobType(
            "catacombs_echo_archer", "Echo Archer", MobFamily.CATACOMBS, EntityType.SKELETON, MobClass.NORMAL,
            60, 3.0, 0, 0, 1.00, 0.0, 1.00, MobArmorKit.NONE, MobAbility.CURSED_ARROW);
    public static final DungeonMobType SHRIEKER = new DungeonMobType(
            "catacombs_shrieker", "Shrieker", MobFamily.CATACOMBS, EntityType.ZOMBIE, MobClass.NORMAL,
            85, 4.0, 2, 0, 0.85, 0.2, 1.05, MobArmorKit.NONE, MobAbility.WEB_SNARE);
    public static final DungeonMobType ECHO_STALKER = new DungeonMobType(
            "catacombs_echo_stalker", "Echo Stalker", MobFamily.CATACOMBS, EntityType.ZOMBIE, MobClass.NORMAL,
            90, 7.0, 0, 0, 1.10, 0.0, 1.00, MobArmorKit.NONE, MobAbility.BLINK);
    public static final DungeonMobType SCULK_BRUTE = new DungeonMobType(
            "catacombs_brute", "Sculk Brute", MobFamily.CATACOMBS, EntityType.WITHER_SKELETON, MobClass.NORMAL,
            170, 10.0, 6, 2, 0.72, 0.85, 1.25, MobArmorKit.NONE, MobAbility.BRUTE_SLAM);
    public static final DungeonMobType RESONANT_CASTER = new DungeonMobType(
            "catacombs_resonant", "Resonant Caster", MobFamily.CATACOMBS, EntityType.ZOMBIE, MobClass.NORMAL,
            95, 5.0, 0, 0, 0.90, 0.1, 1.05, MobArmorKit.NONE, MobAbility.SONIC_BURST);
    public static final DungeonMobType DARKWARDEN = new DungeonMobType(
            "catacombs_darkwarden", "Darkwarden", MobFamily.CATACOMBS, EntityType.HUSK, MobClass.NORMAL,
            130, 9.0, 0, 3, 0.78, 0.7, 1.10, MobArmorKit.IRON_FULL, MobAbility.NONE);
    public static final DungeonMobType ECHO_PRIEST = new DungeonMobType(
            "catacombs_echo_priest", "Echo Priest", MobFamily.CATACOMBS, EntityType.ZOMBIE_VILLAGER, MobClass.NORMAL,
            90, 3.0, 2, 0, 0.90, 0.1, 1.00, MobArmorKit.NONE, MobAbility.MEND);
    public static final DungeonMobType ELITE_RESONANT_GUARD = new DungeonMobType(
            "catacombs_elite_resonant", "Resonant Guard", MobFamily.CATACOMBS, EntityType.ZOMBIE, MobClass.ELITE,
            280, 12.0, 0, 4, 0.80, 0.7, 1.15, MobArmorKit.IRON_FULL, MobAbility.GUARD_SLAM);
    public static final DungeonMobType DEEP_HERALD = new DungeonMobType(
            "catacombs_deep_herald", "Deep Herald", MobFamily.CATACOMBS, EntityType.WITHER_SKELETON, MobClass.MINIBOSS,
            600, 13.0, 8, 3, 0.90, 0.6, 1.45, MobArmorKit.NONE, MobAbility.MINIBOSS_KIT);

    // ------------------------------------------------------------------ End Vault roster (spec Phase 4)
    // Theme: void + astral + gravity. A blink rift-stalker; a Shulker turret (levitation bullets); a gravity well.

    public static final DungeonMobType VOID_WALKER = new DungeonMobType(
            "vault_walker", "Void Walker", MobFamily.VAULT, EntityType.ZOMBIE, MobClass.NORMAL,
            80, 7.0, 0, 0, 1.00, 0.0, 1.00, MobArmorKit.NONE, MobAbility.NONE);
    public static final DungeonMobType END_ARCHER = new DungeonMobType(
            "vault_end_archer", "End Archer", MobFamily.VAULT, EntityType.SKELETON, MobClass.NORMAL,
            65, 3.0, 0, 0, 1.00, 0.0, 1.00, MobArmorKit.NONE, MobAbility.CURSED_ARROW);
    // Vex policy 2026-09-26: a ground WITHER_SKELETON (naturally MELEE — a plain SKELETON/STRAY would spawn with a
    // default bow + ranged strafing AI that fights its own BLINK) instead of a Vex, fully room-containable; BLINK gives
    // the teleporting "rift" identity while the room geofence keeps it inside its room. Distinct from RIFT_BRUTE by
    // behaviour (blink vs slam) + HP (90 vs 180).
    public static final DungeonMobType RIFT_STALKER = new DungeonMobType(
            "vault_rift_stalker", "Rift Stalker", MobFamily.VAULT, EntityType.WITHER_SKELETON, MobClass.NORMAL,
            90, 6.0, 0, 0, 1.00, 0.0, 1.25, MobArmorKit.NONE, MobAbility.BLINK);
    public static final DungeonMobType VOID_SENTINEL = new DungeonMobType(
            "vault_sentinel", "Void Sentinel", MobFamily.VAULT, EntityType.HUSK, MobClass.NORMAL,
            130, 9.0, 0, 3, 0.80, 0.7, 1.10, MobArmorKit.IRON_PARTIAL, MobAbility.NONE);
    public static final DungeonMobType SHULKER_ADEPT = new DungeonMobType(
            "vault_shulker_adept", "Shulker Adept", MobFamily.VAULT, EntityType.SHULKER, MobClass.NORMAL,
            100, 4.0, 0, 0, 1.00, 0.9, 1.00, MobArmorKit.NONE, MobAbility.NONE);
    public static final DungeonMobType GRAVITY_CASTER = new DungeonMobType(
            "vault_gravity_caster", "Gravity Caster", MobFamily.VAULT, EntityType.ZOMBIE, MobClass.NORMAL,
            95, 5.0, 0, 0, 0.90, 0.1, 1.05, MobArmorKit.NONE, MobAbility.GRAVITY_LIFT);
    public static final DungeonMobType ASTRAL_GUARD = new DungeonMobType(
            "vault_astral_guard", "Astral Guard", MobFamily.VAULT, EntityType.HUSK, MobClass.NORMAL,
            160, 10.0, 0, 4, 0.70, 0.85, 1.15, MobArmorKit.IRON_FULL, MobAbility.NONE);
    public static final DungeonMobType RIFT_BRUTE = new DungeonMobType(
            "vault_rift_brute", "Rift Brute", MobFamily.VAULT, EntityType.WITHER_SKELETON, MobClass.NORMAL,
            180, 10.0, 6, 2, 0.72, 0.85, 1.25, MobArmorKit.NONE, MobAbility.BRUTE_SLAM);
    public static final DungeonMobType ELITE_VOID_SENTINEL = new DungeonMobType(
            "vault_elite_sentinel", "Astral Sentinel", MobFamily.VAULT, EntityType.ZOMBIE, MobClass.ELITE,
            290, 12.0, 0, 4, 0.80, 0.7, 1.15, MobArmorKit.IRON_FULL, MobAbility.GUARD_SLAM);
    public static final DungeonMobType ASTRAL_HERALD = new DungeonMobType(
            "vault_astral_herald", "Astral Herald", MobFamily.VAULT, EntityType.WITHER_SKELETON, MobClass.MINIBOSS,
            620, 14.0, 8, 3, 0.90, 0.6, 1.45, MobArmorKit.NONE, MobAbility.MINIBOSS_KIT);

    // ------------------------------------------------------------------ family rosters

    /** The full Crypt roster, in roster order. */
    private static final List<DungeonMobType> CRYPT = List.of(
            CRYPT_WALKER, BONE_ARCHER, GRAVEGUARD, CRYPT_REAVER, SOUL_WRAITH,
            PLAGUEBEARER, CRYPT_PRIEST, BONE_BRUTE, ELITE_GRAVEGUARD, CRYPT_MINIBOSS);

    /** The full Infested Mines roster, in roster order. */
    private static final List<DungeonMobType> MINES = List.of(
            INFESTED_MINER, WEB_ARCHER, CAVE_STALKER, BROODLING, CHITIN_GUARD,
            VENOM_SPITTER, WEBBINDER, TUNNEL_BRUTE, ELITE_CHITIN_CAPTAIN, BROOD_CHAMPION);

    /** The full Bastion (Forge) roster, in roster order. */
    private static final List<DungeonMobType> BASTION = List.of(
            FORGE_SOLDIER, EMBER_ARCHER, ASH_GUARD, FORGE_REAVER, MAGMA_CASTER,
            IRONBOUND_GUARD, FLAMECALLER, MAGMA_BRUTE, ELITE_FORGE_CAPTAIN, INFERNAL_CHAMPION);

    /** The full Sculk Catacombs roster, in roster order. */
    private static final List<DungeonMobType> CATACOMBS = List.of(
            SCULK_THRALL, ECHO_ARCHER, SHRIEKER, ECHO_STALKER, SCULK_BRUTE,
            RESONANT_CASTER, DARKWARDEN, ECHO_PRIEST, ELITE_RESONANT_GUARD, DEEP_HERALD);

    /** The full End Vault roster, in roster order. */
    private static final List<DungeonMobType> VAULT = List.of(
            VOID_WALKER, END_ARCHER, RIFT_STALKER, VOID_SENTINEL, SHULKER_ADEPT,
            GRAVITY_CASTER, ASTRAL_GUARD, RIFT_BRUTE, ELITE_VOID_SENTINEL, ASTRAL_HERALD);

    private static final List<DungeonMobType> ALL = concat(CRYPT, MINES, BASTION, CATACOMBS, VAULT);

    @SafeVarargs
    private static List<DungeonMobType> concat(List<DungeonMobType>... lists) {
        List<DungeonMobType> out = new ArrayList<>();
        for (List<DungeonMobType> l : lists) out.addAll(l);
        return List.copyOf(out);
    }

    // ------------------------------------------------------------------ lookups

    /** Every mob of {@code family}, in roster order (empty only for a family with no authored roster). */
    public static List<DungeonMobType> roster(MobFamily family) {
        if (family == null) return List.of();
        return switch (family) {
            case CRYPT -> CRYPT;
            case MINES -> MINES;
            case BASTION -> BASTION;
            case CATACOMBS -> CATACOMBS;
            case VAULT -> VAULT;
        };
    }

    /** Every authored mob across all five families. */
    public static List<DungeonMobType> all() {
        return new ArrayList<>(ALL);
    }

    /** Look a mob up by its stable id (case-insensitive), or null if it is not a known mob type. */
    public static DungeonMobType byId(String id) {
        if (id == null) return null;
        String k = id.trim().toLowerCase(Locale.ROOT);
        for (DungeonMobType t : all()) if (t.id().equals(k)) return t;
        return null;
    }

    public boolean isElite() {
        return mobClass == MobClass.ELITE;
    }

    public boolean isMiniboss() {
        return mobClass == MobClass.MINIBOSS;
    }
}
