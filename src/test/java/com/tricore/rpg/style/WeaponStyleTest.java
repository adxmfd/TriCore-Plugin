package com.tricore.rpg.style;

import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic tests for the {@link WeaponStyle} vocabulary (REDESIGN §R2.6): stable ids, category families, standard
 * vs custom-model styles, and case-insensitive resolution. PDC round-trips on a real ItemStack are an in-game check
 * (they need a server impl) — this covers the identity/model-key model only.
 */
class WeaponStyleTest {

    @Test
    void stylesExistAcrossAllEightFamilies() {
        assertEquals(32, WeaponStyle.values().length,
                "8 families + 5 boss-unique styles (3 martial + 2 Phase-10 caster swords)");
        java.util.Map<VanillaWeaponCategory, Integer> byFamily = new java.util.EnumMap<>(VanillaWeaponCategory.class);
        for (WeaponStyle s : WeaponStyle.values()) {
            byFamily.merge(s.baseCategory(), 1, Integer::sum);
        }
        assertEquals(8, byFamily.get(VanillaWeaponCategory.SWORD),
                "5 + gravekeeper_greatslab + hollow_reliquary + astral_singularity boss uniques");
        assertEquals(5, byFamily.get(VanillaWeaponCategory.BOW), "4 + broodmother_sting boss unique");
        assertEquals(3, byFamily.get(VanillaWeaponCategory.AXE), "standard/battleaxe/hatchet");
        assertEquals(3, byFamily.get(VanillaWeaponCategory.SPEAR), "standard/pike/halberd");
        assertEquals(3, byFamily.get(VanillaWeaponCategory.MACE), "standard/warhammer/flanged_mace");
        assertEquals(3, byFamily.get(VanillaWeaponCategory.TRIDENT), "standard/warglaive/tidebreaker");
        assertEquals(3, byFamily.get(VanillaWeaponCategory.CROSSBOW), "standard/heavy/repeating");
        assertEquals(4, byFamily.get(VanillaWeaponCategory.SHIELD), "3 + emberwarden_bulwark boss unique");
        // Every family has exactly one standard style.
        for (VanillaWeaponCategory cat : VanillaWeaponCategory.values()) {
            assertNotNull(WeaponStyle.standardFor(cat), "every family has a standard style: " + cat);
        }
    }

    @Test
    void idsAreUniqueAndRoundTripCaseInsensitively() {
        Set<String> ids = new HashSet<>();
        for (WeaponStyle s : WeaponStyle.values()) {
            assertTrue(ids.add(s.id()), "duplicate style id: " + s.id());
            assertEquals(s, WeaponStyle.fromId(s.id()));
            assertEquals(s, WeaponStyle.fromId(s.id().toUpperCase()));
        }
        assertNull(WeaponStyle.fromId("nope"));
        assertNull(WeaponStyle.fromId(null));
    }

    @Test
    void exactlyOneStandardStylePerFamily() {
        // Weapon Styles are visually vanilla (no modelKey); only the standard/non-standard distinction remains.
        long standards = 0;
        for (WeaponStyle s : WeaponStyle.values()) {
            if (s.isStandard()) standards++;
        }
        assertEquals(8, standards, "one standard style per family (R8)");
        assertTrue(WeaponStyle.STANDARD_SWORD.isStandard());
        assertTrue(WeaponStyle.STANDARD_MACE.isStandard());
        assertFalse(WeaponStyle.GREATSWORD.isStandard());
        assertFalse(WeaponStyle.WARHAMMER.isStandard());
    }

    @Test
    void standardForAndAppliesToMapToTheRightFamily() {
        assertEquals(WeaponStyle.STANDARD_SWORD, WeaponStyle.standardFor(VanillaWeaponCategory.SWORD));
        assertEquals(WeaponStyle.STANDARD_BOW, WeaponStyle.standardFor(VanillaWeaponCategory.BOW));
        assertEquals(WeaponStyle.STANDARD_AXE, WeaponStyle.standardFor(VanillaWeaponCategory.AXE));
        assertEquals(WeaponStyle.STANDARD_SHIELD, WeaponStyle.standardFor(VanillaWeaponCategory.SHIELD));

        assertTrue(WeaponStyle.GREATSWORD.appliesTo(VanillaWeaponCategory.SWORD));
        assertFalse(WeaponStyle.GREATSWORD.appliesTo(VanillaWeaponCategory.BOW));
        assertTrue(WeaponStyle.WARHAMMER.appliesTo(VanillaWeaponCategory.MACE));
        assertFalse(WeaponStyle.WARHAMMER.appliesTo(VanillaWeaponCategory.SWORD));
    }
}
