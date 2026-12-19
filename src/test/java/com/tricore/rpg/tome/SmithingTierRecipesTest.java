package com.tricore.rpg.tome;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Light regression for the tier-recipe base-slot material set ({@link SmithingTierRecipes#baseMaterials()}) — the
 * union that makes the vanilla Smithing Table accept a Netherite weapon/armor into the base slot (R4 feel-check fix).
 * The actual GUI acceptance + result + atomic take are server-side and are the REQUIRED in-game acceptance test (a
 * unit test can't drive the smithing menu's slot predicates); this only guards the ingredient list from drift.
 */
class SmithingTierRecipesTest {

    @Test
    void baseMaterialsCoverNetheriteWeaponsAndArmorAndSingleMaterialWeapons() {
        List<Material> mats = SmithingTierRecipes.baseMaterials();
        assertFalse(mats.isEmpty(), "the base-slot material set must not be empty (the fix depends on it)");
        // Netherite ladder weapons + armor (armor is required for Protection V at Masterwork).
        assertTrue(mats.contains(Material.NETHERITE_SWORD));
        assertTrue(mats.contains(Material.NETHERITE_AXE));
        assertTrue(mats.contains(Material.NETHERITE_HELMET));
        assertTrue(mats.contains(Material.NETHERITE_CHESTPLATE));
        assertTrue(mats.contains(Material.NETHERITE_LEGGINGS));
        assertTrue(mats.contains(Material.NETHERITE_BOOTS));
        // Single-material weapons (no material ladder → Forge-eligible directly).
        assertTrue(mats.contains(Material.MACE));
        assertTrue(mats.contains(Material.BOW));
        assertTrue(mats.contains(Material.CROSSBOW));
        assertTrue(mats.contains(Material.TRIDENT));
        assertTrue(mats.contains(Material.SHIELD));
        // Diamond gear is NOT a tier base (it must be brought to Netherite via vanilla smithing first).
        assertFalse(mats.contains(Material.DIAMOND_SWORD));
        // Tools are out of scope for the weapon build system.
        assertFalse(mats.contains(Material.NETHERITE_PICKAXE));
    }
}
