package com.tricore.rpg.weapon;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Pure-logic tests for {@link VanillaWeaponCategory} tome-compatibility matching (Material enum only, no server). */
class VanillaWeaponCategoryTest {

    @Test
    void matchesVanillaWeaponMaterials() {
        assertEquals(VanillaWeaponCategory.SWORD, VanillaWeaponCategory.of(Material.DIAMOND_SWORD));
        assertEquals(VanillaWeaponCategory.SWORD, VanillaWeaponCategory.of(Material.NETHERITE_SWORD));
        assertEquals(VanillaWeaponCategory.SWORD, VanillaWeaponCategory.of(Material.WOODEN_SWORD));
        assertEquals(VanillaWeaponCategory.SWORD, VanillaWeaponCategory.of(Material.COPPER_SWORD)); // new 26.2 tier
        assertEquals(VanillaWeaponCategory.SPEAR, VanillaWeaponCategory.of(Material.NETHERITE_SPEAR)); // real 26.2 weapon
        assertEquals(VanillaWeaponCategory.SPEAR, VanillaWeaponCategory.of(Material.COPPER_SPEAR));
        assertEquals(VanillaWeaponCategory.AXE, VanillaWeaponCategory.of(Material.DIAMOND_AXE));
        assertEquals(VanillaWeaponCategory.AXE, VanillaWeaponCategory.of(Material.NETHERITE_AXE));
        assertEquals(VanillaWeaponCategory.BOW, VanillaWeaponCategory.of(Material.BOW));
        assertEquals(VanillaWeaponCategory.CROSSBOW, VanillaWeaponCategory.of(Material.CROSSBOW));
        assertEquals(VanillaWeaponCategory.TRIDENT, VanillaWeaponCategory.of(Material.TRIDENT));
        assertEquals(VanillaWeaponCategory.MACE, VanillaWeaponCategory.of(Material.MACE));
        assertEquals(VanillaWeaponCategory.SHIELD, VanillaWeaponCategory.of(Material.SHIELD));
    }

    @Test
    void pickaxesAreNotAxes() {
        assertNull(VanillaWeaponCategory.of(Material.DIAMOND_PICKAXE));
        assertNull(VanillaWeaponCategory.of(Material.NETHERITE_PICKAXE));
    }

    @Test
    void nonWeaponsReturnNull() {
        assertNull(VanillaWeaponCategory.of(Material.ENCHANTED_BOOK)); // the tome book itself isn't dispatchable
        assertNull(VanillaWeaponCategory.of(Material.DIRT));
        assertNull(VanillaWeaponCategory.of(Material.AIR));
        assertNull(VanillaWeaponCategory.of(null));
    }
}
