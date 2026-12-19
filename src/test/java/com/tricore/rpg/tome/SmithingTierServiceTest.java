package com.tricore.rpg.tome;

import com.tricore.rpg.style.WeaponTier;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic tests for {@link SmithingTierService}'s tier mapping + sequential gating — the rules that decide which
 * Smithing combos produce a tier upgrade. The on-ItemStack upgrade ({@code tryUpgrade}: clone + preserve name/enchants/
 * durability/PDC/style/tome, stamp {@code item_tier}, refresh Style × Tier attributes) is server-side and verified via
 * the in-game checklist (no MockBukkit), consistent with the Tome/Anvil convention.
 */
class SmithingTierServiceTest {

    @Test
    void templatesMapToTheirTargetTier() {
        assertEquals(WeaponTier.FORGED, SmithingTierService.targetTierOf("template_forging"));
        assertEquals(WeaponTier.TEMPERED, SmithingTierService.targetTierOf("template_tempering"));
        assertEquals(WeaponTier.MASTERWORK, SmithingTierService.targetTierOf("template_masterwork"));
        assertNull(SmithingTierService.targetTierOf("netherite_upgrade_template"), "the vanilla template is not ours");
        assertNull(SmithingTierService.targetTierOf("template_warrior"), "a class template is not a tier template");
        assertNull(SmithingTierService.targetTierOf(null));
    }

    @Test
    void eachTierConsumesItsDungeonMaterial() {
        assertEquals("mat_infernal_steel", SmithingTierService.mineralFor(WeaponTier.FORGED));  // Bastion
        assertEquals("mat_hollow_essence", SmithingTierService.mineralFor(WeaponTier.TEMPERED)); // Catacombs
        assertEquals("mat_astral_crystal", SmithingTierService.mineralFor(WeaponTier.MASTERWORK)); // Vault
        assertNull(SmithingTierService.mineralFor(WeaponTier.NETHERITE), "Diamond→Netherite is vanilla smithing");
    }

    @Test
    void tieringIsSequentialAndCannotSkip() {
        assertEquals(WeaponTier.NETHERITE, SmithingTierService.predecessorOf(WeaponTier.FORGED));
        assertEquals(WeaponTier.FORGED, SmithingTierService.predecessorOf(WeaponTier.TEMPERED));
        assertEquals(WeaponTier.TEMPERED, SmithingTierService.predecessorOf(WeaponTier.MASTERWORK));
        // The service gate is "current.next() == target": a Netherite weapon can only reach Forged next.
        assertEquals(WeaponTier.FORGED, WeaponTier.NETHERITE.next());
        assertNotEquals(WeaponTier.MASTERWORK, WeaponTier.NETHERITE.next(), "Netherite cannot jump straight to Masterwork");
    }

    @Test
    void forgingRequiresNetheriteMaterialForLadderWeapons() {
        // A material-ladder weapon (sword/axe/spear) must reach Netherite (vanilla smithing) before Forging — a plain
        // Diamond/iron/wood weapon reads as the Netherite tier baseline, so this material gate closes the skip.
        assertTrue(SmithingTierService.needsNetheriteFirst("DIAMOND_SWORD", WeaponTier.FORGED));
        assertTrue(SmithingTierService.needsNetheriteFirst("IRON_AXE", WeaponTier.FORGED));
        assertTrue(SmithingTierService.needsNetheriteFirst("WOODEN_SPEAR", WeaponTier.FORGED));
        // Netherite ladder weapons ARE forge-eligible; single-material weapons (no ladder) are too.
        assertFalse(SmithingTierService.needsNetheriteFirst("NETHERITE_SWORD", WeaponTier.FORGED));
        assertFalse(SmithingTierService.needsNetheriteFirst("MACE", WeaponTier.FORGED));
        assertFalse(SmithingTierService.needsNetheriteFirst("TRIDENT", WeaponTier.FORGED));
        assertFalse(SmithingTierService.needsNetheriteFirst("BOW", WeaponTier.FORGED));
        // The gate applies only to the FIRST custom tier (Tempered/Masterwork bases already carry an item_tier stamp).
        assertFalse(SmithingTierService.needsNetheriteFirst("DIAMOND_SWORD", WeaponTier.TEMPERED));
        assertFalse(SmithingTierService.needsNetheriteFirst("DIAMOND_SWORD", WeaponTier.MASTERWORK));
    }

    @Test
    void forgingRequiresNetheriteMaterialForArmorToo() {
        // R4: armor climbs the tiers so it can reach Masterwork for Protection V — same Netherite-first material gate.
        assertTrue(SmithingTierService.needsNetheriteFirst("DIAMOND_CHESTPLATE", WeaponTier.FORGED));
        assertTrue(SmithingTierService.needsNetheriteFirst("IRON_HELMET", WeaponTier.FORGED));
        assertTrue(SmithingTierService.needsNetheriteFirst("LEATHER_BOOTS", WeaponTier.FORGED));
        assertFalse(SmithingTierService.needsNetheriteFirst("NETHERITE_LEGGINGS", WeaponTier.FORGED));
        assertFalse(SmithingTierService.needsNetheriteFirst("DIAMOND_CHESTPLATE", WeaponTier.MASTERWORK));
    }

    @Test
    void weaponsAndArmorAreTierUpgradeableButToolsAreNot() {
        // Weapons (material-ladder + single-material) and the four armor pieces are eligible.
        assertTrue(SmithingTierService.isTierUpgradeable(Material.NETHERITE_SWORD));
        assertTrue(SmithingTierService.isTierUpgradeable(Material.BOW));
        assertTrue(SmithingTierService.isTierUpgradeable(Material.MACE));
        assertTrue(SmithingTierService.isTierUpgradeable(Material.NETHERITE_CHESTPLATE));
        assertTrue(SmithingTierService.isTierUpgradeable(Material.DIAMOND_HELMET));
        assertTrue(SmithingTierService.isTierUpgradeable(Material.LEATHER_BOOTS));
        // Tools and everything else are out of scope for the weapon build system.
        assertFalse(SmithingTierService.isTierUpgradeable(Material.DIAMOND_PICKAXE), "tools are out of scope");
        assertFalse(SmithingTierService.isTierUpgradeable(Material.STICK));
        assertFalse(SmithingTierService.isTierUpgradeable(null));
    }
}
