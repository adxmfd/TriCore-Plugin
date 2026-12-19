package com.tricore.rpg.enchant;

import com.tricore.rpg.style.WeaponTier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic tests for the LOCKED enhanced-enchant table + tier gates + book-id parsing ({@link EnhancedEnchant},
 * canon {@code enchantments.md} §2/§3). The runtime application (real NBT via {@code addUnsafeEnchantment}, anvil
 * take, preservation) is server-side and verified via the in-game checklist (no MockBukkit), consistent with the
 * Tome/Smithing convention.
 */
class EnhancedEnchantTest {

    @Test
    void theLockedTableMatchesCanon() {
        assertEquals(5, EnhancedEnchant.SHARPNESS.vanillaMax());
        assertEquals(7, EnhancedEnchant.SHARPNESS.enhancedCap());
        assertEquals(6, EnhancedEnchant.POWER.enhancedCap());
        assertEquals(6, EnhancedEnchant.SMITE.enhancedCap());
        assertEquals(6, EnhancedEnchant.BANE_OF_ARTHROPODS.enhancedCap());
        assertEquals(7, EnhancedEnchant.EFFICIENCY.enhancedCap());
        assertEquals(3, EnhancedEnchant.UNBREAKING.vanillaMax());
        assertEquals(5, EnhancedEnchant.UNBREAKING.enhancedCap());
        assertEquals(4, EnhancedEnchant.LOOTING.enhancedCap());
        assertEquals(4, EnhancedEnchant.PROTECTION.vanillaMax());
        assertEquals(5, EnhancedEnchant.PROTECTION.enhancedCap());
        assertEquals(8, EnhancedEnchant.values().length, "exactly the eight enhanceable enchants");
    }

    @Test
    void tierGatesMatchCanonSection3() {
        // Vanilla-and-below levels need no tier.
        assertEquals(WeaponTier.NETHERITE, EnhancedEnchant.SHARPNESS.tierGateFor(5));
        assertEquals(WeaponTier.NETHERITE, EnhancedEnchant.UNBREAKING.tierGateFor(3));
        // Forged unlocks: Sharpness VI, Power/Smite/Bane VI, Efficiency VI, Unbreaking IV.
        assertEquals(WeaponTier.FORGED, EnhancedEnchant.SHARPNESS.tierGateFor(6));
        assertEquals(WeaponTier.FORGED, EnhancedEnchant.POWER.tierGateFor(6));
        assertEquals(WeaponTier.FORGED, EnhancedEnchant.SMITE.tierGateFor(6));
        assertEquals(WeaponTier.FORGED, EnhancedEnchant.BANE_OF_ARTHROPODS.tierGateFor(6));
        assertEquals(WeaponTier.FORGED, EnhancedEnchant.EFFICIENCY.tierGateFor(6));
        assertEquals(WeaponTier.FORGED, EnhancedEnchant.UNBREAKING.tierGateFor(4));
        // Tempered unlocks: Efficiency VII, Unbreaking V, Looting IV.
        assertEquals(WeaponTier.TEMPERED, EnhancedEnchant.EFFICIENCY.tierGateFor(7));
        assertEquals(WeaponTier.TEMPERED, EnhancedEnchant.UNBREAKING.tierGateFor(5));
        assertEquals(WeaponTier.TEMPERED, EnhancedEnchant.LOOTING.tierGateFor(4));
        // Masterwork unlocks the biggest jumps: Sharpness VII, Protection V.
        assertEquals(WeaponTier.MASTERWORK, EnhancedEnchant.SHARPNESS.tierGateFor(7));
        assertEquals(WeaponTier.MASTERWORK, EnhancedEnchant.PROTECTION.tierGateFor(5));
        // Above the cap is never legal.
        assertNull(EnhancedEnchant.SHARPNESS.tierGateFor(8));
        assertNull(EnhancedEnchant.PROTECTION.tierGateFor(6), "Protection never reaches VI (canon §8)");
    }

    @Test
    void tierAllowsIsCumulativeAndSequential() {
        // A Forged sword may accept Sharpness VI but NOT Sharpness VII (Masterwork-only).
        assertTrue(EnhancedEnchant.SHARPNESS.tierAllows(WeaponTier.FORGED, 6));
        assertFalse(EnhancedEnchant.SHARPNESS.tierAllows(WeaponTier.FORGED, 7));
        assertTrue(EnhancedEnchant.SHARPNESS.tierAllows(WeaponTier.MASTERWORK, 7));
        // A Netherite item accepts only vanilla maxima.
        assertTrue(EnhancedEnchant.SHARPNESS.tierAllows(WeaponTier.NETHERITE, 5));
        assertFalse(EnhancedEnchant.SHARPNESS.tierAllows(WeaponTier.NETHERITE, 6));
        // Higher tiers keep everything a lower tier unlocked (cumulative).
        assertTrue(EnhancedEnchant.EFFICIENCY.tierAllows(WeaponTier.MASTERWORK, 6));
        assertTrue(EnhancedEnchant.UNBREAKING.tierAllows(WeaponTier.MASTERWORK, 5));
        // Protection V never on a Forged/Tempered piece.
        assertFalse(EnhancedEnchant.PROTECTION.tierAllows(WeaponTier.TEMPERED, 5));
        assertTrue(EnhancedEnchant.PROTECTION.tierAllows(WeaponTier.MASTERWORK, 5));
    }

    @Test
    void parseUpgradeBookHandlesMultiWordKeysAndRejectsBadIds() {
        EnhancedEnchant.Upgrade sharp = EnhancedEnchant.parseUpgradeBook("enchant_upgrade_sharpness_7");
        assertNotNull(sharp);
        assertEquals(EnhancedEnchant.SHARPNESS, sharp.ench());
        assertEquals(7, sharp.level());
        // Multi-word enchant key: the level is only the trailing segment.
        EnhancedEnchant.Upgrade bane = EnhancedEnchant.parseUpgradeBook("enchant_upgrade_bane_of_arthropods_6");
        assertNotNull(bane);
        assertEquals(EnhancedEnchant.BANE_OF_ARTHROPODS, bane.ench());
        assertEquals(6, bane.level());
        // Rejected: not an upgrade id, unknown enchant, a vanilla-or-below level, an above-cap level, and junk.
        assertNull(EnhancedEnchant.parseUpgradeBook("tome_cleave"));
        assertNull(EnhancedEnchant.parseUpgradeBook("enchant_upgrade_fortune_4"), "Fortune is not enhanceable");
        assertNull(EnhancedEnchant.parseUpgradeBook("enchant_upgrade_sharpness_5"), "V is vanilla, not an upgrade");
        assertNull(EnhancedEnchant.parseUpgradeBook("enchant_upgrade_sharpness_8"), "above the cap");
        assertNull(EnhancedEnchant.parseUpgradeBook("enchant_upgrade_sharpness_x"));
        assertNull(EnhancedEnchant.parseUpgradeBook(null));
    }

    @Test
    void fromKeyIsNamespaceTolerant() {
        assertEquals(EnhancedEnchant.SHARPNESS, EnhancedEnchant.fromKey("sharpness"));
        assertEquals(EnhancedEnchant.SHARPNESS, EnhancedEnchant.fromKey("minecraft:sharpness"));
        assertEquals(EnhancedEnchant.LOOTING, EnhancedEnchant.fromKey("LOOTING"));
        assertNull(EnhancedEnchant.fromKey("fortune"));
        assertNull(EnhancedEnchant.fromKey(null));
    }

    @Test
    void everyBookIdRoundTripsAndCountIsEleven() {
        List<String> ids = EnhancedEnchant.allUpgradeBookIds();
        assertEquals(11, ids.size(), "one book per above-vanilla step across the locked table");
        for (String id : ids) {
            EnhancedEnchant.Upgrade up = EnhancedEnchant.parseUpgradeBook(id);
            assertNotNull(up, "generated book id must parse: " + id);
            assertEquals(id, up.ench().bookId(up.level()), "id must round-trip");
        }
        // Spot-check the canon set is exactly the eleven.
        assertTrue(ids.contains("enchant_upgrade_sharpness_6"));
        assertTrue(ids.contains("enchant_upgrade_sharpness_7"));
        assertTrue(ids.contains("enchant_upgrade_protection_5"));
        assertFalse(ids.contains("enchant_upgrade_protection_6"));
    }
}
