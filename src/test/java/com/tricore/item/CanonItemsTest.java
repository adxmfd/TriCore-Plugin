package com.tricore.item;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for the Phase-1 inert canon item table ({@link CanonItems}). Exercises the pure data/registry
 * layer only (no {@link org.bukkit.inventory.ItemStack} minting or PDC — those need a server impl and are
 * verified in-game via {@code /tricore item give|inspect}). The registry's map operations don't touch the
 * factory, so a null factory is fine here.
 */
class CanonItemsTest {

    /** The complete set of inert ids the Phase-1 roadmap requires (items.md §B; netherite template excluded). */
    private static final Set<String> EXPECTED = Set.of(
            // materials — bulk
            "mat_grave_dust", "mat_chitin_fragment", "mat_ember_core", "mat_resonant_shard", "mat_void_fragment",
            // materials — elite
            "mat_soul_fragment", "mat_brood_venom", "mat_infernal_steel", "mat_hollow_essence", "mat_astral_crystal",
            // materials — boss hearts/cores
            "mat_gravekeeper_heart", "mat_broodmother_heart", "mat_warlord_core", "mat_hollow_heart", "mat_voidkeeper_core",
            // keys
            "key_blank", "key_crypt", "key_infested", "key_ember", "key_sculk", "key_void",
            // reward chests (one per difficulty tier; floating chest shown at a boss kill)
            "reward_chest_gold", "reward_chest_diamond", "reward_chest_netherite",
            "reward_chest_bedrock", "reward_chest_crystal",
            // class templates (netherite_upgrade_template is a vanilla passthrough, NOT registered)
            "template_warrior", "template_archer", "template_tank", "template_healer", "template_mage",
            // R3 post-Netherite tier templates (Smithing Table; no class tag — tiers.md)
            "template_forging", "template_tempering", "template_masterwork",
            // R4 enhanced-enchant upgrade books (anvil; enchantments.md §2/§5)
            "enchant_upgrade_sharpness_6", "enchant_upgrade_sharpness_7", "enchant_upgrade_power_6",
            "enchant_upgrade_smite_6", "enchant_upgrade_bane_of_arthropods_6", "enchant_upgrade_efficiency_6",
            "enchant_upgrade_efficiency_7", "enchant_upgrade_unbreaking_4", "enchant_upgrade_unbreaking_5",
            "enchant_upgrade_looting_4", "enchant_upgrade_protection_5",
            // utility
            "util_recall_crystal", "util_soulbound_scroll", "util_xp_vessel", "util_repair_kit",
            "util_reroll_token", "util_treasure_map");

    /** The R3 tier templates (Smithing) — {@code template_*} ids that intentionally carry NO class tag. */
    private static final Set<String> TIER_TEMPLATES =
            Set.of("template_forging", "template_tempering", "template_masterwork");

    /**
     * The vanilla-appearance items — the 3 tier templates + 3 tier materials (R4) plus the 5 reward chests (owner
     * 2026-09-21: only the keys are textured). They carry <b>no</b> custom item-model (render as their vanilla base,
     * no resource-pack dependency); identity stays PDC.
     */
    private static final Set<String> VANILLA_APPEARANCE = Set.of(
            "template_forging", "template_tempering", "template_masterwork",
            "mat_infernal_steel", "mat_hollow_essence", "mat_astral_crystal",
            "reward_chest_gold", "reward_chest_diamond", "reward_chest_netherite",
            "reward_chest_bedrock", "reward_chest_crystal");

    private CustomItemRegistry registered() {
        CustomItemRegistry reg = new CustomItemRegistry(null); // register/get/all/size never touch the factory
        CanonItems.registerAll(reg);
        return reg;
    }

    @Test
    void registersExactlyTheExpectedInertCatalog() {
        CustomItemRegistry reg = registered();
        assertEquals(EXPECTED.size(), reg.size(), "registered count must equal the expected inert catalog");
        Set<String> ids = reg.all().stream().map(CustomItemDef::id).collect(Collectors.toSet());
        assertEquals(EXPECTED, ids, "registered ids must match the canon inert catalog exactly");
    }

    @Test
    void categoryCountsMatchTheCanon() {
        CustomItemRegistry reg = registered();
        List<CustomItemDef> defs = List.copyOf(reg.all());
        assertEquals(15, defs.stream().filter(d -> d.id().startsWith("mat_")).count(), "15 materials");
        assertEquals(6, defs.stream().filter(d -> d.id().startsWith("key_")).count(), "6 keys");
        assertEquals(8, defs.stream().filter(d -> d.id().startsWith("template_")).count(), "5 class + 3 tier templates");
        assertEquals(3, defs.stream().filter(d -> TIER_TEMPLATES.contains(d.id())).count(), "3 R3 tier templates");
        assertEquals(11, defs.stream().filter(d -> d.id().startsWith("enchant_upgrade_")).count(), "11 R4 upgrade books");
        assertEquals(6, defs.stream().filter(d -> d.id().startsWith("util_")).count(), "6 utilities");
    }

    @Test
    void everyIdFollowsTheNamingConvention() {
        for (CustomItemDef def : registered().all()) {
            String id = def.id();
            assertTrue(id.startsWith("mat_") || id.startsWith("key_") || id.startsWith("reward_chest_")
                            || id.startsWith("template_") || id.startsWith("util_")
                            || id.startsWith("enchant_upgrade_"),
                    "unexpected id prefix: " + id);
        }
    }

    @Test
    void noDuplicateIds() {
        CustomItemRegistry reg = registered();
        Set<String> seen = new HashSet<>();
        for (CustomItemDef def : reg.all()) {
            assertTrue(seen.add(def.id()), "duplicate id: " + def.id());
        }
        assertEquals(reg.size(), seen.size());
    }

    @Test
    void netheriteUpgradeTemplateIsAVanillaPassthroughNotRegistered() {
        CustomItemRegistry reg = registered();
        assertEquals("netherite_upgrade_template", CanonItems.NETHERITE_TEMPLATE_ID);
        assertFalse(reg.contains(CanonItems.NETHERITE_TEMPLATE_ID),
                "the real vanilla netherite template must never be minted into the registry");
        assertNull(reg.get(CanonItems.NETHERITE_TEMPLATE_ID));
        assertNotNull(CanonItems.NETHERITE_TEMPLATE_MATERIAL, "the vanilla give material must be defined");
    }

    @Test
    void onlyTemplatesCarryAClassTagAndItIsAKnownClass() {
        Set<String> classes = Set.of("warrior", "archer", "tank", "healer", "mage");
        for (CustomItemDef def : registered().all()) {
            if (def.id().startsWith("template_") && !TIER_TEMPLATES.contains(def.id())) {
                // CLASS templates carry a class tag; the R3 tier templates deliberately do not.
                assertNotNull(def.itemClass(), def.id() + " must carry a class tag");
                assertTrue(classes.contains(def.itemClass()), def.id() + " has unknown class " + def.itemClass());
            } else {
                assertNull(def.itemClass(), def.id() + " (inert / tier template) must not carry a class tag");
            }
        }
    }

    @Test
    void everyDefHasInertPresentationAndTheCorrectModelKey() {
        for (CustomItemDef def : registered().all()) {
            // Owner rule (2026-09-26): except dungeon Keys (+ Crowns, a separate module), ALL dungeon loot renders as
            // its plain vanilla base with NO custom item-model and NO pack dependency. So ONLY key_* defs carry a model.
            if (def.id().startsWith("key_")) {
                assertEquals("tricore:" + def.id(), def.model(), def.id() + " (key) must carry its tricore:<id> model key");
            } else {
                assertNull(def.model(), def.id() + " must render vanilla — NO custom item-model (no pack dependency)");
            }
            assertNull(def.customModelData(), def.id() + " uses the item-model key, not a legacy CMD");
            assertNull(def.weaponArchetype(), def.id() + " inert items have no weapon archetype");
            assertNull(def.glint(), def.id() + " leaves glint opt-in (default off, no rarity)");
            // Inert items carry an inert presentation: a type-label footer only, no stats or abilities.
            assertNotNull(def.presentation(), def.id() + " must carry a presentation (for the rendered footer)");
            assertTrue(def.presentation().stats().isEmpty(), def.id() + " inert items have no stat block");
            assertTrue(def.presentation().abilities().isEmpty(), def.id() + " inert items have no abilities");
            assertNotNull(def.presentation().typeLabel(), def.id() + " must have a footer type label");
        }
    }

    @Test
    void r4ProgressionItemsUseVanillaAppearancesWithNoModel() {
        CustomItemRegistry reg = registered();
        // Templates share the vanilla Netherite Upgrade Smithing Template look; the three tier materials use themed
        // vanilla items (forge/sculk/astral). Names/lore + PDC distinguish them; a plain vanilla item is never valid.
        assertEquals(Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, reg.get("template_forging").material());
        assertEquals(Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, reg.get("template_tempering").material());
        assertEquals(Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, reg.get("template_masterwork").material());
        assertEquals(Material.NETHERITE_SCRAP, reg.get("mat_infernal_steel").material());   // Forged  — forge/Nether
        assertEquals(Material.ECHO_SHARD, reg.get("mat_hollow_essence").material());        // Tempered — sculk
        assertEquals(Material.AMETHYST_SHARD, reg.get("mat_astral_crystal").material());    // Masterwork — astral
        for (String id : VANILLA_APPEARANCE) {
            assertNull(reg.get(id).model(), id + " must have no custom item-model (renders vanilla, no pack dependency)");
        }
    }

    @Test
    void spotCheckCanonClassesAndNoRarityOrAbility() {
        CustomItemRegistry reg = registered();
        assertEquals("warrior", reg.get("template_warrior").itemClass());
        assertEquals("mage", reg.get("template_mage").itemClass());
        // util_reroll_token is repurposed as the Unbinding Catalyst (redesign) — id stable, name changed.
        assertEquals("Unbinding Catalyst", reg.get("util_reroll_token").nameMini());
        // Inert items carry no ability (only tomes/casters do — CanonItems registers none of those).
        for (CustomItemDef def : reg.all()) {
            assertNull(def.abilityId(), def.id() + " inert items carry no ability");
        }
    }

    @Test
    void registerAllIsIdempotent() {
        CustomItemRegistry reg = new CustomItemRegistry(null);
        CanonItems.registerAll(reg);
        int first = reg.size();
        CanonItems.registerAll(reg); // re-registering replaces, never duplicates
        assertEquals(first, reg.size(), "re-running registerAll must not grow the registry");
    }
}
