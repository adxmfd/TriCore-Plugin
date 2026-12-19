package com.tricore.dungeon.reward;

import com.tricore.dungeon.def.DifficultyDef;
import com.tricore.dungeon.def.DungeonDefinition;
import com.tricore.item.CustomItemDef;
import com.tricore.item.CustomItemRegistry;
import com.tricore.rpg.socket.RuneFamily;
import com.tricore.rpg.socket.RuneType;
import org.bukkit.Material;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The R8 <b>6–12 reward-roll</b> loot system ({@code dungeons-design.md} Milestone D / R8 Wave 2). A config-driven,
 * weighted, per-difficulty loot table that the reward chest rolls <b>on top of</b> the guaranteed base materials —
 * living entirely inside the material-staging path ({@link com.tricore.dungeon.mob.DungeonMobManager}
 * {@code stageMinimalReward}). It is <b>never</b> routed through {@code RngMeterManager.commitRun}; the RNG-meter math
 * (bad-luck protection for the metered prestige targets) is completely untouched. The meter and this table are two
 * independent reward channels that happen to share a chest.
 *
 * <p><b>How difficulty scales rewards.</b> Two levers, both independent of the meter:
 * <ol>
 *   <li><b>Quantity</b> — the number of rolls per finisher is {@link DifficultyDef#rolledRewardCount()} (Normal 6 …
 *       Mythic 12), and bulk categories additionally scale each pick's stack size by {@link DifficultyDef#rewardMult()}.</li>
 *   <li><b>Quality</b> — every category carries a weight at Normal ({@code low}) and at Mythic ({@code high}), linearly
 *       interpolated by {@link DifficultyDef#order()}; the defaults shift the mix toward the better categories as
 *       difficulty climbs. Some categories are also hard-gated to a minimum difficulty ({@code minOrder}) — e.g.
 *       Masterwork tier materials favour Torment/Mythic and never drop at Normal/Veteran.</li>
 * </ol>
 *
 * <p><b>Categories</b> (see {@link Cat}): common + elite dungeon materials; the three post-Netherite tier upgrade
 * bundles (Forged / Tempered / Masterwork material + template — {@code canon/tiers.md}); boss heart/core material;
 * Tomes; enhanced-enchant upgrade books; keys/utility; broadly-available Stones and significantly-rarer Runes (each
 * dungeon favours its thematic rune family — Crypt→soul/death, Mines→poison/hunt, Bastion→fire, Sculk→darkness/echo,
 * End Vault→void/arcane); and the very-rare Boss Unique (primarily an RNG-meter target — here only a tiny pool entry).
 * Ids missing from the registry (a not-yet-built id) are filtered out per-roll so a category never yields nothing —
 * mirroring the null-id skip guard in {@code RngMeterManager}.
 */
public final class LootTable {

    /** One rolled reward: an item id + a desired quantity (the caller splits it into ≤64 stacks). */
    public record Drop(String itemId, int amount) {}

    private final JavaPlugin plugin;
    private final CustomItemRegistry registry;

    public LootTable(JavaPlugin plugin, CustomItemRegistry registry) {
        this.plugin = plugin;
        this.registry = registry;
    }

    // ------------------------------------------------------------------ family / heart maps

    /** dungeonId → its thematic {@link RuneFamily} (the favoured rune pool for RUNE rolls). */
    private static final Map<String, RuneFamily> FAMILY = Map.of(
            "crypt", RuneFamily.CRYPT,
            "mines", RuneFamily.MINES,
            "bastion", RuneFamily.BASTION,
            "catacombs", RuneFamily.SCULK,
            "vault", RuneFamily.END_VAULT);

    /** dungeonId → boss heart/core material id (mirrors {@code RngEligibleTargets.HEART}). */
    private static final Map<String, String> HEART = Map.of(
            "crypt", "mat_gravekeeper_heart",
            "mines", "mat_broodmother_heart",
            "bastion", "mat_warlord_core",
            "catacombs", "mat_hollow_heart",
            "vault", "mat_voidkeeper_core");

    /** dungeonId → its Boss Unique ids (very-rare pool entries; the summoning ring is a Crypt secret). */
    private static final Map<String, List<String>> BOSS_UNIQUES = Map.of(
            "crypt", List.of("bossunique_gravekeeper", "bossunique_summoning_ring"),
            "mines", List.of("bossunique_broodmother"),
            "bastion", List.of("bossunique_emberwarden"),
            "catacombs", List.of("bossunique_hollow"),
            "vault", List.of("bossunique_voidkeeper"));
    // The two caster uniques (Reliquary of the Hollow / Astral Singularity) are filtered out until registered, so
    // listing their ids here is harmless before they exist and lights them up automatically once built.

    // ------------------------------------------------------------------ vanilla loot (loot-philosophy: Minecraft-first)

    /**
     * A vanilla reward entry: the item, its Normal-tier stack band {@code [min,max]}, and how many {@code copies} it
     * gets in the pool (pool bias only — the draw is still distinct). Humble bulk resources appear with more copies
     * and larger bands; precious items ({@code max <= 2}) appear once, in small quantities, and never difficulty-scale.
     */
    private record VanillaDrop(Material mat, int min, int max, int copies) {}

    /**
     * Per-family themed vanilla pools ({@code loot-philosophy}: dungeon rewards should feel like Minecraft loot FIRST).
     * The {@code VANILLA} category dominates the weighted mix (see {@link Cat}); these are the ids it draws from.
     */
    private static final Map<String, List<VanillaDrop>> VANILLA = Map.of(
            "crypt", List.of(
                    new VanillaDrop(Material.IRON_INGOT, 8, 18, 3),
                    new VanillaDrop(Material.GOLD_INGOT, 6, 14, 2),
                    new VanillaDrop(Material.COAL, 8, 20, 3),
                    new VanillaDrop(Material.BONE, 6, 16, 2),
                    new VanillaDrop(Material.GUNPOWDER, 4, 10, 2),
                    new VanillaDrop(Material.EXPERIENCE_BOTTLE, 4, 10, 2),
                    new VanillaDrop(Material.ARROW, 8, 24, 2),
                    new VanillaDrop(Material.COOKED_BEEF, 6, 14, 2),
                    new VanillaDrop(Material.BREAD, 4, 10, 1),
                    new VanillaDrop(Material.REDSTONE, 6, 16, 1),
                    new VanillaDrop(Material.LAPIS_LAZULI, 6, 16, 1),
                    new VanillaDrop(Material.EMERALD, 2, 6, 1),
                    new VanillaDrop(Material.DIAMOND, 1, 4, 1),
                    new VanillaDrop(Material.GOLDEN_CARROT, 3, 8, 1),
                    new VanillaDrop(Material.GOLDEN_APPLE, 1, 2, 1)),
            "mines", List.of(
                    new VanillaDrop(Material.COAL, 10, 24, 3),
                    new VanillaDrop(Material.IRON_INGOT, 8, 18, 3),
                    new VanillaDrop(Material.COPPER_INGOT, 8, 20, 2),
                    new VanillaDrop(Material.GOLD_INGOT, 6, 14, 2),
                    new VanillaDrop(Material.REDSTONE, 8, 20, 2),
                    new VanillaDrop(Material.LAPIS_LAZULI, 8, 20, 2),
                    new VanillaDrop(Material.RAW_IRON, 6, 14, 1),
                    new VanillaDrop(Material.RAW_GOLD, 4, 10, 1),
                    new VanillaDrop(Material.EXPERIENCE_BOTTLE, 4, 10, 2),
                    new VanillaDrop(Material.ARROW, 8, 20, 1),
                    new VanillaDrop(Material.BREAD, 4, 10, 1),
                    new VanillaDrop(Material.EMERALD, 2, 6, 1),
                    new VanillaDrop(Material.DIAMOND, 1, 4, 1),
                    new VanillaDrop(Material.GOLDEN_APPLE, 1, 2, 1)),
            "bastion", List.of(
                    new VanillaDrop(Material.GOLD_INGOT, 8, 20, 3),
                    new VanillaDrop(Material.GOLD_NUGGET, 8, 24, 2),
                    new VanillaDrop(Material.QUARTZ, 8, 20, 3),
                    new VanillaDrop(Material.GLOWSTONE_DUST, 6, 16, 2),
                    new VanillaDrop(Material.MAGMA_CREAM, 3, 8, 2),
                    new VanillaDrop(Material.BLAZE_POWDER, 3, 8, 2),
                    new VanillaDrop(Material.OBSIDIAN, 3, 8, 2),
                    new VanillaDrop(Material.CRYING_OBSIDIAN, 1, 4, 1),
                    new VanillaDrop(Material.IRON_INGOT, 6, 14, 2),
                    new VanillaDrop(Material.NETHER_BRICK, 8, 20, 1),
                    new VanillaDrop(Material.EXPERIENCE_BOTTLE, 4, 10, 2),
                    new VanillaDrop(Material.DIAMOND, 1, 4, 1),
                    new VanillaDrop(Material.GILDED_BLACKSTONE, 2, 6, 1),
                    new VanillaDrop(Material.ANCIENT_DEBRIS, 1, 1, 1)),   // VERY cautious: 1, once, never scales
            "catacombs", List.of(
                    new VanillaDrop(Material.AMETHYST_SHARD, 6, 14, 3),
                    new VanillaDrop(Material.EXPERIENCE_BOTTLE, 5, 12, 3),
                    new VanillaDrop(Material.REDSTONE, 8, 20, 2),
                    new VanillaDrop(Material.LAPIS_LAZULI, 8, 20, 2),
                    new VanillaDrop(Material.COAL, 8, 18, 2),
                    new VanillaDrop(Material.IRON_INGOT, 6, 14, 2),
                    new VanillaDrop(Material.GLOW_INK_SAC, 4, 10, 1),
                    new VanillaDrop(Material.SCULK, 6, 16, 1),
                    new VanillaDrop(Material.EMERALD, 2, 6, 1),
                    new VanillaDrop(Material.DIAMOND, 1, 4, 1),
                    new VanillaDrop(Material.ARROW, 8, 20, 1),
                    new VanillaDrop(Material.ECHO_SHARD, 1, 2, 1)),      // valuable: small, once
            "vault", List.of(
                    new VanillaDrop(Material.ENDER_PEARL, 3, 8, 3),
                    new VanillaDrop(Material.CHORUS_FRUIT, 6, 16, 2),
                    new VanillaDrop(Material.POPPED_CHORUS_FRUIT, 6, 16, 1),
                    new VanillaDrop(Material.PURPUR_BLOCK, 6, 16, 1),
                    new VanillaDrop(Material.END_STONE, 8, 20, 1),
                    new VanillaDrop(Material.AMETHYST_SHARD, 6, 14, 2),
                    new VanillaDrop(Material.EXPERIENCE_BOTTLE, 5, 12, 3),
                    new VanillaDrop(Material.IRON_INGOT, 6, 14, 2),
                    new VanillaDrop(Material.GOLD_INGOT, 6, 14, 1),
                    new VanillaDrop(Material.EMERALD, 2, 6, 1),
                    new VanillaDrop(Material.DIAMOND, 1, 4, 1),
                    new VanillaDrop(Material.ENDER_EYE, 1, 3, 1),
                    new VanillaDrop(Material.SHULKER_SHELL, 1, 1, 1)));  // rare: 1, once, never scales

    /** Fallback vanilla pool for an unrecognised dungeon id (defensive). */
    private static final List<VanillaDrop> VANILLA_DEFAULT = List.of(
            new VanillaDrop(Material.IRON_INGOT, 8, 18, 3),
            new VanillaDrop(Material.GOLD_INGOT, 6, 14, 2),
            new VanillaDrop(Material.COAL, 8, 20, 2),
            new VanillaDrop(Material.EXPERIENCE_BOTTLE, 4, 10, 2),
            new VanillaDrop(Material.ARROW, 8, 20, 1),
            new VanillaDrop(Material.DIAMOND, 1, 4, 1));

    /** The {@code vanilla:} id prefix distinguishing a plain-Material reward from a custom-registry id. */
    public static final String VANILLA_PREFIX = "vanilla:";

    // ------------------------------------------------------------------ categories

    /**
     * Weighted loot categories. {@code low}/{@code high} are the relative weights at Normal / Mythic (linearly
     * interpolated by difficulty order 0..4, config-overridable under {@code dungeon.loot.weights.<key>.low|.high});
     * {@code minOrder} hard-gates the category to a minimum difficulty; {@code qtyMin..qtyMax} is the per-pick base
     * quantity; {@code scaleQty} multiplies that by {@code rewardMult} (bulk materials only); {@code qtyCap} clamps the
     * scaled amount (0 = uncapped).
     */
    private enum Cat {
        // VANILLA dominates so ordinary runs feel like Minecraft loot first (loot-philosophy). Its weight decays
        // Normal→Mythic so prestige categories grow, but vanilla stays the single largest category at every tier.
        // Targets: ~69% of rolls vanilla at Normal → ~45% at Mythic (the rest split across the categories below).
        VANILLA         (260.0, 120.0, 0, 1, 1, false, 0),
        COMMON          (60.0, 28.0, 0, 4, 10, true,  0),
        ELITE           (26.0, 24.0, 0, 1, 4,  true,  0),
        PROG_FORGED     ( 8.0, 10.0, 0, 1, 3,  true,  6),
        PROG_TEMPERED   ( 0.0, 12.0, 2, 1, 2,  true,  4),
        PROG_MASTERWORK ( 0.0, 14.0, 3, 1, 2,  true,  4),
        BOSS_MATERIAL   ( 4.0, 10.0, 0, 1, 1,  false, 0),
        TOME            ( 4.0, 12.0, 0, 1, 1,  false, 0),
        ENCHANT_UPGRADE ( 3.0, 10.0, 1, 1, 1,  false, 0),
        KEY_UTILITY     ( 8.0,  6.0, 0, 1, 2,  false, 0),
        STONE           ( 6.0, 12.0, 0, 1, 2,  false, 0),
        RUNE            ( 1.0,  4.0, 1, 1, 1,  false, 0),
        BOSS_UNIQUE     ( 0.2,  1.5, 2, 1, 1,  false, 0);

        final double defLow;
        final double defHigh;
        final int minOrder;
        final int qtyMin;
        final int qtyMax;
        final boolean scaleQty;
        final int qtyCap;

        Cat(double defLow, double defHigh, int minOrder, int qtyMin, int qtyMax, boolean scaleQty, int qtyCap) {
            this.defLow = defLow;
            this.defHigh = defHigh;
            this.minOrder = minOrder;
            this.qtyMin = qtyMin;
            this.qtyMax = qtyMax;
            this.scaleQty = scaleQty;
            this.qtyCap = qtyCap;
        }

        /** The config key stem for this category ({@code BOSS_UNIQUE → "boss-unique"}). */
        String key() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    // ------------------------------------------------------------------ rolling

    /**
     * Roll {@code count} weighted rewards for one finisher of {@code def} at {@code diff}. The returned {@link Drop}s
     * are additive bonus loot (on top of the guaranteed base materials the caller stages) and are <b>not</b> routed
     * through the RNG meter. Categories with an empty (registered) pool or below their {@code minOrder} gate are
     * excluded; if nothing is eligible the list is empty.
     */
    public List<Drop> roll(DungeonDefinition def, DifficultyDef diff, int count) {
        return roll(def, diff, count, java.util.Set.of());
    }

    /**
     * Roll up to {@code count} weighted rewards for one finisher, drawing <b>without replacement</b> so every returned
     * {@link Drop} is a <b>distinct</b> item id (R8 fix: a run yields varied loot, not N stacks of the same material —
     * the dominant single-item COMMON/ELITE pools can each contribute at most one item, forcing variety into the other
     * categories). {@code exclude} ids are treated as already-drawn (e.g. the guaranteed base materials the caller
     * staged), so the rolls never duplicate them. Category weights still bias the mix by difficulty; a category is
     * dropped once its (registered, non-excluded) distinct pool is exhausted. When the distinct supply across all
     * eligible categories is smaller than {@code count}, fewer drops are returned (never a spin/duplicate).
     */
    public List<Drop> roll(DungeonDefinition def, DifficultyDef diff, int count, java.util.Set<String> exclude) {
        List<Drop> out = new ArrayList<>();
        if (def == null || diff == null || count <= 0) return out;

        // Resolve each eligible category's weight + registered pool once (pools keep their internal weighting duplicates
        // — e.g. a rune's favoured family added 4× — so the pick is still biased; distinctness is enforced by `chosen`).
        Map<Cat, List<String>> pools = new EnumMap<>(Cat.class);
        List<Cat> cats = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        for (Cat cat : Cat.values()) {
            if (diff.order() < cat.minOrder) continue;
            List<String> pool = poolFor(cat, def);
            if (pool.isEmpty()) continue;
            double w = weightOf(cat, diff.order());
            if (w <= 0) continue;
            pools.put(cat, new ArrayList<>(pool));
            cats.add(cat);
            weights.add(w);
        }

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        java.util.Set<String> chosen = new java.util.HashSet<>();
        if (exclude != null) chosen.addAll(exclude);
        while (out.size() < count && !cats.isEmpty()) {
            double total = 0;
            for (double w : weights) total += w;
            if (total <= 0) break;
            int idx = weightedPickIndex(weights, total, rng);
            Cat cat = cats.get(idx);
            String id = drawDistinct(pools.get(cat), chosen, rng);
            if (id == null) {                    // this category's distinct pool is exhausted → stop drawing from it
                cats.remove(idx);
                weights.remove(idx);
                pools.remove(cat);
                continue;
            }
            chosen.add(id);
            out.add(new Drop(id, quantity(cat, def, diff, id, rng)));
        }
        return out;
    }

    /** The interpolated weight for {@code cat} at difficulty {@code order} (config-overridable low/high endpoints). */
    private double weightOf(Cat cat, int order) {
        var cfg = plugin.getConfig();
        double low = cfg.getDouble("dungeon.loot.weights." + cat.key() + ".low", cat.defLow);
        double high = cfg.getDouble("dungeon.loot.weights." + cat.key() + ".high", cat.defHigh);
        double t = Math.max(0.0, Math.min(1.0, order / 4.0));
        return Math.max(0.0, low + (high - low) * t);
    }

    /** The per-pick quantity for {@code id} in {@code cat}: vanilla uses its own themed band, templates/singletons are 1, bulk scales by rewardMult. */
    private int quantity(Cat cat, DungeonDefinition def, DifficultyDef diff, String id, ThreadLocalRandom rng) {
        if (id != null && id.startsWith(VANILLA_PREFIX)) return vanillaQuantity(def, id, diff.order(), rng);
        if (id.startsWith("template_")) return 1; // a tier template is always a single item
        int base = cat.qtyMin >= cat.qtyMax ? cat.qtyMin : cat.qtyMin + rng.nextInt(cat.qtyMax - cat.qtyMin + 1);
        if (cat.scaleQty) base = (int) Math.round(base * Math.max(0.1, diff.rewardMult()));
        base = Math.max(1, base);
        if (cat.qtyCap > 0) base = Math.min(base, cat.qtyCap);
        return base;
    }

    // ------------------------------------------------------------------ pools

    /** The registered candidate ids for {@code cat} in {@code def} (empty → category excluded this run). */
    private List<String> poolFor(Cat cat, DungeonDefinition def) {
        return switch (cat) {
            case VANILLA -> vanillaPool(def.id());
            case COMMON -> registered(def.commonMaterials());
            case ELITE -> registered(def.eliteMaterials());
            // Tier bundles: the material is favoured 3:1 over the template (both single ids, weighted by duplication).
            case PROG_FORGED -> tierBundle("mat_infernal_steel", "template_forging");
            case PROG_TEMPERED -> tierBundle("mat_hollow_essence", "template_tempering");
            case PROG_MASTERWORK -> tierBundle("mat_astral_crystal", "template_masterwork");
            case BOSS_MATERIAL -> registered(single(HEART.get(def.id())));
            case TOME -> byPrefix("tome_");
            case ENCHANT_UPGRADE -> byPrefix("enchant_upgrade_");
            case KEY_UTILITY -> keyUtilityPool();
            case STONE -> byPrefix("stone_");
            case RUNE -> runePool(def.id());
            case BOSS_UNIQUE -> registered(BOSS_UNIQUES.getOrDefault(def.id(), List.of()));
        };
    }

    /**
     * The vanilla-material pool for {@code dungeonId} (themed) as {@code vanilla:<MATERIAL>} ids, each duplicated by its
     * {@code copies} for pool bias. These are ordinary Minecraft items minted directly (not custom-registry ids); the
     * staging path recognises the {@link #VANILLA_PREFIX} and builds a plain {@code ItemStack}.
     */
    private List<String> vanillaPool(String dungeonId) {
        List<VanillaDrop> drops = VANILLA.getOrDefault(dungeonId, VANILLA_DEFAULT);
        List<String> out = new ArrayList<>();
        for (VanillaDrop d : drops) {
            String id = VANILLA_PREFIX + d.mat().name();
            for (int i = 0; i < Math.max(1, d.copies()); i++) out.add(id);
        }
        return out;
    }

    /**
     * The stack size for a {@code vanilla:<MATERIAL>} drop: a random count in the item's themed band, gently scaled by
     * difficulty ({@code ×(1 + order·0.35)} → Normal 1.0 … Mythic ~2.4, NOT the aggressive bulk {@code rewardMult}).
     * Precious items ({@code max <= 2}, e.g. ancient debris / shulker shell / echo shard) never scale — they stay rare.
     */
    private int vanillaQuantity(DungeonDefinition def, String id, int order, ThreadLocalRandom rng) {
        Material mat = Material.matchMaterial(id.substring(VANILLA_PREFIX.length()));
        VanillaDrop d = null;
        for (VanillaDrop vd : VANILLA.getOrDefault(def.id(), VANILLA_DEFAULT)) {
            if (vd.mat() == mat) { d = vd; break; }
        }
        if (d == null) return 1;
        int base = d.min() >= d.max() ? d.min() : d.min() + rng.nextInt(d.max() - d.min() + 1);
        if (d.max() <= 2) return Math.max(1, base);                       // precious: never difficulty-scaled
        return Math.max(1, (int) Math.round(base * (1.0 + order * 0.35)));
    }

    /** A tier bundle pool: the tier material weighted 3× over its template (both filtered to registered ids). */
    private List<String> tierBundle(String materialId, String templateId) {
        List<String> out = new ArrayList<>();
        if (registry.contains(materialId)) {
            out.add(materialId);
            out.add(materialId);
            out.add(materialId);
        }
        if (registry.contains(templateId)) out.add(templateId);
        return out;
    }

    /**
     * The rune pool for {@code dungeonId}: heavily favours the dungeon's thematic {@link RuneFamily} (each family rune
     * added 4×) while still allowing any registered rune (added once) — so a Crypt run mostly yields soul/death runes
     * but can rarely drop an off-family rune. Runes are the significantly-rarer socket loot (low category weight);
     * Stones are broadly available (see the {@code STONE}/{@code RUNE} default weights).
     */
    private List<String> runePool(String dungeonId) {
        RuneFamily fam = FAMILY.get(dungeonId);
        List<String> out = new ArrayList<>();
        for (RuneType r : RuneType.values()) {
            if (!registry.contains(r.id())) continue;
            out.add(r.id());                                   // any rune, once
            if (fam != null && r.family() == fam) {            // favoured family, 3 extra copies (4× total)
                out.add(r.id());
                out.add(r.id());
                out.add(r.id());
            }
        }
        return out;
    }

    /** The keys/utility pool: a blank key + every registered {@code util_*} item. */
    private List<String> keyUtilityPool() {
        List<String> out = new ArrayList<>();
        if (registry.contains("key_blank")) out.add("key_blank");
        out.addAll(byPrefix("util_"));
        return out;
    }

    /** Every registered id whose id starts with {@code prefix}. */
    private List<String> byPrefix(String prefix) {
        List<String> out = new ArrayList<>();
        for (CustomItemDef d : registry.all()) {
            if (d.id() != null && d.id().startsWith(prefix)) out.add(d.id());
        }
        return out;
    }

    /** Filter {@code ids} to those actually registered (mirrors the null-id skip guard). */
    private List<String> registered(List<String> ids) {
        List<String> out = new ArrayList<>();
        for (String id : ids) if (id != null && registry.contains(id)) out.add(id);
        return out;
    }

    private static List<String> single(String id) {
        return id == null ? List.of() : List.of(id);
    }

    // ------------------------------------------------------------------ weighted pick

    /** Draw one category INDEX proportional to its weight (the last index is the FP safety net). */
    private static int weightedPickIndex(List<Double> weights, double total, ThreadLocalRandom rng) {
        double r = rng.nextDouble() * total;
        for (int i = 0; i < weights.size(); i++) {
            r -= weights.get(i);
            if (r < 0) return i;
        }
        return weights.size() - 1;
    }

    /**
     * Draw an id from {@code pool} that is not already in {@code chosen}. Weighted attempts first (so a pool's internal
     * duplication — e.g. a rune family added 4× — still biases the choice), then a deterministic linear scan that
     * guarantees an unchosen id is found if one exists. Returns null when every id in the pool is already chosen (the
     * category is exhausted). Never returns a duplicate.
     */
    private static String drawDistinct(List<String> pool, java.util.Set<String> chosen, ThreadLocalRandom rng) {
        if (pool == null || pool.isEmpty()) return null;
        for (int attempt = 0; attempt < 8; attempt++) {
            String id = pool.get(rng.nextInt(pool.size()));
            if (!chosen.contains(id)) return id;
        }
        for (String id : pool) if (!chosen.contains(id)) return id;
        return null;
    }
}
