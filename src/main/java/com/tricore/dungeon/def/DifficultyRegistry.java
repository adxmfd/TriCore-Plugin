package com.tricore.dungeon.def;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The five-tier difficulty ladder ({@code canon/dungeons.md} §3), in fixed order
 * {@code normal → veteran → nightmare → torment → mythic}. {@link #defaults()} is the pure canon table (no Bukkit,
 * unit-testable); {@link #load(ConfigurationSection)} overlays {@code dungeon.difficulty.<name>.*} on top of those
 * defaults so a live config keeps working and any value can be tuned in one place.
 *
 * <p>Difficulty is selected per dungeon per run and unlocked per dungeon (an account attunement earned by
 * completing the tier below it — the DB flag lands in P6; this registry only knows the ladder order).
 */
public final class DifficultyRegistry {

    /** The fixed difficulty ladder, lowest → highest. */
    public static final List<String> ORDER = List.of("normal", "veteran", "nightmare", "torment", "mythic");

    private final Map<String, DifficultyDef> byId;

    private DifficultyRegistry(Map<String, DifficultyDef> byId) {
        this.byId = byId;
    }

    /**
     * The canon default table (INITIAL PLAYTEST VALUES from dungeons.md §3 / roadmap P13). Pure — no config, no
     * Bukkit — so it is the source of truth a unit test asserts against and the fallback every config read uses.
     */
    public static DifficultyRegistry defaults() {
        Map<String, DifficultyDef> m = new LinkedHashMap<>();
        // HP/damage multipliers are the dungeon-combat spec Part 4 shipped defaults (mob-scaling envelope). The boss
        // uses its OWN per-participant curve (BossSpec) on top of hpMult, so these are not the boss party curve.
        //                       id           ord  hp    dmg   eMin eMax rare  affix reward rest lives rollsMin rollsMax
        m.put("normal",    new DifficultyDef("normal",    0, 1.00, 1.00, 1, 2, 0.10, 0, 1.00, 1, 5,  6,  6));
        m.put("veteran",   new DifficultyDef("veteran",   1, 1.25, 1.15, 2, 3, 0.15, 1, 1.50, 1, 4,  7,  8));
        m.put("nightmare", new DifficultyDef("nightmare", 2, 1.55, 1.30, 3, 4, 0.25, 2, 2.25, 1, 3,  8,  9));
        m.put("torment",   new DifficultyDef("torment",   3, 1.90, 1.50, 4, 5, 0.35, 3, 3.25, 0, 2, 10, 11));
        m.put("mythic",    new DifficultyDef("mythic",    4, 2.30, 1.70, 5, 8, 0.50, 4, 4.50, 0, 1, 12, 12));
        return new DifficultyRegistry(m);
    }

    /**
     * Overlay {@code dungeon.difficulty.<name>.*} onto {@link #defaults()}; a null/absent block keeps that tier's
     * defaults, and a per-difficulty override wins over the default whenever it is present.
     *
     * <p>Independently overlays the R8 reward-roll counts from {@code dungeon.reward.rolls.<name>} (accepts a plain
     * integer, e.g. {@code 6}, or a {@code "min-max"} range, e.g. {@code "7-8"}). Both blocks are read from the config
     * {@code root} handed in, so the reward-roll dial applies <b>even when the {@code dungeon.difficulty} section is
     * entirely absent</b>. A null root, or a config carrying neither block, keeps the in-code {@link #defaults()}.
     * The reward-roll count is a pure loot-quantity dial and never touches RNG-meter math.
     */
    public static DifficultyRegistry load(ConfigurationSection root) {
        DifficultyRegistry base = defaults();
        if (root == null) return base;
        ConfigurationSection difficultySection = root.getConfigurationSection("dungeon.difficulty");
        ConfigurationSection rollsSection = root.getConfigurationSection("dungeon.reward.rolls");
        if (difficultySection == null && rollsSection == null) return base;
        Map<String, DifficultyDef> m = new LinkedHashMap<>();
        for (String id : ORDER) {
            DifficultyDef d = base.byId.get(id);
            int[] rolls = parseRolls(rollsSection, id, d.rewardRollsMin(), d.rewardRollsMax());
            ConfigurationSection s = difficultySection == null ? null : difficultySection.getConfigurationSection(id);
            if (s == null) {
                // No per-difficulty tuning block, but the reward-roll overlay may still apply.
                m.put(id, new DifficultyDef(
                        id, d.order(), d.hpMult(), d.damageMult(), d.eliteMin(), d.eliteMax(),
                        d.rareRoomChance(), d.affixCount(), d.rewardMult(), d.restRooms(), d.lives(),
                        rolls[0], rolls[1]));
                continue;
            }
            m.put(id, new DifficultyDef(
                    id, d.order(),
                    s.getDouble("hp-mult", d.hpMult()),
                    s.getDouble("damage-mult", d.damageMult()),
                    s.getInt("elite-min", d.eliteMin()),
                    s.getInt("elite-max", d.eliteMax()),
                    s.getDouble("rare-room-chance", d.rareRoomChance()),
                    s.getInt("affix-count", d.affixCount()),
                    s.getDouble("reward-mult", d.rewardMult()),
                    s.getInt("rest-rooms", d.restRooms()),
                    d.lives(), // shared lives live under dungeon.death.lives.<difficulty> (read by the P5 death-core)
                    rolls[0], rolls[1]));
        }
        return new DifficultyRegistry(m);
    }

    /**
     * Parse {@code dungeon.reward.rolls.<id>} into a {@code [min, max]} pair. Accepts a plain integer (fixed count)
     * or a {@code "min-max"} string; falls back to the given defaults when absent or unparseable. Values are floored
     * at 0 and the pair is normalised so {@code min ≤ max}.
     */
    private static int[] parseRolls(ConfigurationSection rollsSection, String id, int defMin, int defMax) {
        if (rollsSection == null || !rollsSection.contains(id)) return new int[]{defMin, defMax};
        Object v = rollsSection.get(id);
        if (v instanceof Number n) {
            int val = Math.max(0, n.intValue());
            return new int[]{val, val};
        }
        String str = String.valueOf(v).trim();
        try {
            int dash = str.indexOf('-');
            if (dash > 0) {
                int lo = Math.max(0, Integer.parseInt(str.substring(0, dash).trim()));
                int hi = Math.max(0, Integer.parseInt(str.substring(dash + 1).trim()));
                return lo <= hi ? new int[]{lo, hi} : new int[]{hi, lo};
            }
            int val = Math.max(0, Integer.parseInt(str));
            return new int[]{val, val};
        } catch (NumberFormatException e) {
            return new int[]{defMin, defMax};
        }
    }

    /** The tier by id (case-insensitive), or null if it is not one of the five canon tiers. */
    public DifficultyDef get(String id) {
        return id == null ? null : byId.get(id.trim().toLowerCase(Locale.ROOT));
    }

    /** True if {@code id} is a valid difficulty id. */
    public boolean isValid(String id) {
        return get(id) != null;
    }

    /** All tiers in ladder order. */
    public List<DifficultyDef> ordered() {
        return new ArrayList<>(byId.values());
    }

    /** The next-harder tier after {@code id} (the one this completion attunes into), or empty if {@code id} is mythic. */
    public Optional<DifficultyDef> next(String id) {
        DifficultyDef d = get(id);
        if (d == null || d.isHardest()) return Optional.empty();
        return Optional.ofNullable(byId.get(ORDER.get(d.order() + 1)));
    }

    /** The easiest tier — the always-available entry difficulty. */
    public DifficultyDef base() {
        return byId.get("normal");
    }
}
