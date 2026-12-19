package com.tricore.item;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Phase-15 visual-collision audit for <b>non-equipment dungeon loot</b>. These items carry <b>no custom model</b>
 * (they render as their plain vanilla base — only Keys + Crowns are textured), so the vanilla {@link Material} is the
 * player's <em>only</em> visual cue for what an item is. Two different loot ids that share a Material are therefore
 * indistinguishable on the ground / in a chest. This locks in that each such id has a distinct, thematically-sensible
 * Material — most importantly the five boss hearts/cores and the {@code util_*} carriers, which were all PAPER before
 * this pass.
 *
 * <p>Pure-JVM (no server): it runs the real {@link CanonItems#registerAll} — a plain enum/data table that class-loads
 * without a Bukkit runtime (same bootstrap as {@link CanonItemsTest} / {@link ResourcePackValidationTest}). Identity
 * is PDC ({@code item_id}), so re-pointing an id's {@code Material} is safe and does not touch recipes/dispatch/loot
 * (those all key off {@code item_id}, never the Material).
 *
 * <p><b>Covered set:</b> the {@code mat_* / util_* / template_*} non-equipment loot from {@link CanonItems}. Explicitly
 * <b>excluded</b> and why:
 * <ul>
 *   <li>{@code key_*} (all TRIPWIRE_HOOK by design) and {@code reward_chest_*} (all CHEST by design) — category-uniform;</li>
 *   <li>{@code enchant_upgrade_*} (all ENCHANTED_BOOK by design, like Tomes) — category-uniform;</li>
 *   <li>the three tier templates ({@code template_forging/tempering/masterwork}, all
 *       {@link Material#NETHERITE_UPGRADE_SMITHING_TEMPLATE}) — a by-design vanilla-appearance progression group,
 *       allowed to share via {@link #ALLOWED_SHARED};</li>
 *   <li>{@code rune_*} / {@code stone_*} (registered by {@link CanonItems#registerSockets}) — their {@code RuneType}/
 *       {@code StoneStat} enums reference registry-backed {@code Attribute}/{@code PotionEffectType} constants and so
 *       <b>cannot be class-loaded without a live server</b> (documented on {@code ArmorPieceTest}); their material
 *       roster is internally distinct and is an in-game check. NOTE: two <em>pre-existing</em> mats share a vanilla
 *       Material with a rune and this test can't see it — {@code mat_brood_venom}=SPIDER_EYE (rune HUNTER) and
 *       {@code mat_chitin_fragment}=PHANTOM_MEMBRANE (rune PREDATOR). Both are inert dungeon loot rendered identically
 *       to those runes; it is a cosmetic in-hand ambiguity only (identity is PDC, not Material) and predates the
 *       vanilla-appearance pass. Every material reassigned in that pass WAS chosen clear of rune/stone materials.</li>
 * </ul>
 */
class DungeonItemVisualCollisionTest {

    /** The five RNG-meter boss trophies (were all PAPER pre-Phase-15) — the headline distinctness requirement. */
    private static final Set<String> BOSS_TROPHIES = Set.of(
            "mat_gravekeeper_heart", "mat_broodmother_heart", "mat_warlord_core",
            "mat_hollow_heart", "mat_voidkeeper_core");

    /** Materials a group of ids is allowed to share by design (documented, category-uniform vanilla-appearance). */
    private static final Set<Material> ALLOWED_SHARED = Set.of(
            Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE); // template_forging/tempering/masterwork (tiers.md)

    /** id → vanilla Material for the covered non-equipment loot set (mat_/util_/template_), in registration order. */
    private static Map<String, Material> coveredLoot() {
        CustomItemRegistry reg = new CustomItemRegistry(null); // registry map ops never touch the factory
        CanonItems.registerAll(reg);
        Map<String, Material> loot = new LinkedHashMap<>();
        for (CustomItemDef def : reg.all()) {
            String id = def.id();
            if (id.startsWith("mat_") || id.startsWith("util_") || id.startsWith("template_")) {
                loot.put(id, def.material());
            }
        }
        return loot;
    }

    @Test
    void bossTrophiesAndUtilitiesEachHaveADistinctVanillaMaterial() {
        Map<String, Material> loot = coveredLoot();
        // The hard requirement: the five boss hearts/cores + every util_* carrier must not share a Material with ANY
        // other covered id (nor each other).
        Set<String> mustBeDistinct = new HashSet<>(BOSS_TROPHIES);
        for (String id : loot.keySet()) {
            if (id.startsWith("util_")) mustBeDistinct.add(id);
        }
        for (String id : mustBeDistinct) {
            Material mat = loot.get(id);
            assertNotNull(mat, id + " must be a registered non-equipment loot id");
            for (Map.Entry<String, Material> other : loot.entrySet()) {
                if (other.getKey().equals(id)) continue;
                assertNotEquals(mat, other.getValue(),
                        id + " (" + mat + ") must not share its vanilla Material with " + other.getKey());
            }
        }
    }

    @Test
    void noTwoNonEquipmentLootIdsShareAMaterialExceptByDesign() {
        Map<Material, List<String>> byMaterial = new HashMap<>();
        coveredLoot().forEach((id, mat) -> byMaterial.computeIfAbsent(mat, k -> new ArrayList<>()).add(id));
        for (Map.Entry<Material, List<String>> e : byMaterial.entrySet()) {
            if (ALLOWED_SHARED.contains(e.getKey())) continue; // documented by-design shared group (tier templates)
            assertEquals(1, e.getValue().size(),
                    "Material " + e.getKey() + " is shared by " + e.getValue()
                            + " — each non-equipment loot id needs a distinct vanilla appearance (no custom model)");
        }
    }

    @Test
    void thePaperPrismarineAndAmethystCollisionsAreResolved() {
        Map<String, Material> loot = coveredLoot();
        // PAPER×7 (five boss trophies + two util) is fully broken up — nothing in the covered set renders as PAPER now.
        assertFalse(loot.containsValue(Material.PAPER), "no non-equipment loot id may still render as PAPER");
        // PRISMARINE_CRYSTALS×3: mat_void_fragment + util_recall_crystal moved off it (stone_current keeps it, in-game).
        assertEquals(0, loot.values().stream().filter(m -> m == Material.PRISMARINE_CRYSTALS).count(),
                "mat_void_fragment and util_recall_crystal must move off PRISMARINE_CRYSTALS");
        // AMETHYST_SHARD×2: only mat_astral_crystal (a tier material) keeps it; mat_resonant_shard moved off.
        assertEquals(1, loot.values().stream().filter(m -> m == Material.AMETHYST_SHARD).count(),
                "only mat_astral_crystal may keep AMETHYST_SHARD");
        assertEquals(Material.AMETHYST_SHARD, loot.get("mat_astral_crystal"),
                "mat_astral_crystal (Masterwork tier material) keeps its AMETHYST_SHARD appearance");
    }
}
