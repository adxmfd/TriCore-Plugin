package com.tricore.dungeon.rng;

import com.tricore.dungeon.def.BossSpec;
import com.tricore.dungeon.def.DungeonDefinition;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The metered rare rewards per dungeon ({@code canon/rng-meter.md} §4). Categories 1–4 (vanilla/bulk/elite/utility)
 * are guaranteed-by-drop and never listed here; only categories 5–6 (progression, boss-material/tome/unique,
 * enchant-upgrade, cosmetic) are meter-protected. Built from each {@link DungeonDefinition} (featured class
 * template + boss heart + signature tome + boss-unique) plus per-dungeon extras (the Crypt adds the secret
 * Summoning Ring + an enchant upgrade) and the R8 socket-loot targets (a broadly-available Stone + the dungeon's
 * signature favoured-family Rune — see the socket-loot note in {@link #forDungeon}). Ids missing from the registry
 * are skipped at grant time.
 *
 * <p>{@code netherite_upgrade_template} is intentionally NOT listed — it stays gated to the Phase-7 migration flag.
 */
public final class RngEligibleTargets {

    /** A metered reward: the item id and which balance category governs its meter. */
    public record Target(String itemId, RngCategory category) {}

    /** Boss heart/core material id per dungeon (canon rng-meter §4). */
    private static final Map<String, String> HEART = Map.of(
            "crypt", "mat_gravekeeper_heart",
            "mines", "mat_broodmother_heart",
            "bastion", "mat_warlord_core",
            "catacombs", "mat_hollow_heart",
            "vault", "mat_voidkeeper_core");

    /**
     * The dungeon's <b>signature (favoured-family) Rune</b> — the metered rune target for that dungeon (R8). The full
     * rune variety comes from the weighted {@link com.tricore.dungeon.reward.LootTable} (favoured-family biased); this
     * is only the one rune each dungeon's meter can be pointed at as bad-luck protection.
     */
    private static final Map<String, String> SIGNATURE_RUNE = Map.of(
            "crypt", "rune_bloodpact",   // CRYPT — soul/lifesteal
            "mines", "rune_hunter",      // MINES — hunt/venom
            "bastion", "rune_ember",     // BASTION — fire/forge
            "catacombs", "rune_echo",    // SCULK — echo/darkness
            "vault", "rune_voidstep");   // END VAULT — void/arcane

    /** A broadly-useful metered <b>Stone</b> target (the same for every dungeon; Stones are broadly available). */
    private static final String SIGNATURE_STONE = "stone_vitality";

    private RngEligibleTargets() {}

    /** The eligible metered targets for {@code dungeonId} (empty if it is not a canon dungeon). */
    public static List<Target> forDungeon(String dungeonId) {
        DungeonDefinition def = DungeonDefinition.defaultFor(dungeonId);
        if (def == null) return List.of();
        List<Target> out = new ArrayList<>();
        // PROGRESSION — the featured class template (all templates drop everywhere; this is the dungeon's featured one).
        out.add(new Target("template_" + def.featuredClass(), RngCategory.PROGRESSION));
        // BOSS MATERIAL — the boss heart/core (crafts the Signature Tome / caster).
        String heart = HEART.get(def.id());
        if (heart != null) out.add(new Target(heart, RngCategory.BOSS_MATERIAL));
        BossSpec boss = def.boss();
        // UPGRADE TOME — the martial Signature Tome (null for the caster bosses).
        if (boss.signatureTomeId() != null) out.add(new Target(boss.signatureTomeId(), RngCategory.UPGRADE_TOME));
        // BOSS UNIQUE — the direct trophy drop (null for the not-yet-built caster uniques).
        if (boss.bossUniqueId() != null) out.add(new Target(boss.bossUniqueId(), RngCategory.BOSS_UNIQUE));
        // ENCHANT UPGRADE — one representative book per dungeon tier (nightmare+ content in-game).
        out.add(new Target("enchant_upgrade_sharpness_6", RngCategory.ENCHANT_UPGRADE));
        // ---- R8 socket-loot meter targets (ADDITIVE; existing targets/probabilities above are untouched) ----
        // Each gets its own independent meter + flat-base lucky-drop. Rarity ordering is enforced purely by reusing an
        // existing RngCategory (RngCategory itself is not modified): STONE (broadly available) rides the BOSS_MATERIAL
        // curve (base 5%), the significantly-rarer RUNE rides ENCHANT_UPGRADE (base 4%), and the BOSS UNIQUE below
        // stays the rarest (BOSS_UNIQUE, base 3%). CHANNELS (not a dedup): the Boss Unique is PRIMARILY this RNG-meter
        // target and appears in the LootTable only as a very-rare pool entry, so the meter is the deterministic
        // acquisition path. There is NO ownership dedup — obtaining a unique only resets its meter (RngStore tracks
        // progress + selection, never "owned"), so a duplicate can be re-awarded on a later run by either channel. A
        // true already-owned filter needs the deferred records/attunement DB (out of scope; would touch meter state).
        String stone = SIGNATURE_STONE; // broadly available
        out.add(new Target(stone, RngCategory.BOSS_MATERIAL));
        String rune = SIGNATURE_RUNE.get(def.id());
        if (rune != null) out.add(new Target(rune, RngCategory.ENCHANT_UPGRADE)); // significantly rarer than a Stone
        // Per-dungeon extras.
        if (def.id().equals("crypt")) {
            out.add(new Target("bossunique_summoning_ring", RngCategory.BOSS_UNIQUE)); // secret Summoner drop (rarest)
        }
        return out;
    }
}
