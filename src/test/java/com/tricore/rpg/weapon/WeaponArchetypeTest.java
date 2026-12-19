package com.tricore.rpg.weapon;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Unit tests for the {@link WeaponArchetype} vocabulary (canon items.md §A) and its PDC id round-trip. */
class WeaponArchetypeTest {

    @Test
    void allTwentyTwoArchetypesAreDefined() {
        assertEquals(22, WeaponArchetype.values().length, "the canon archetype vocabulary is 22 entries");
    }

    @Test
    void idIsLowercaseAndRoundTrips() {
        for (WeaponArchetype a : WeaponArchetype.values()) {
            assertEquals(a.name().toLowerCase(java.util.Locale.ROOT), a.id());
            assertSame(a, WeaponArchetype.fromId(a.id()), a + " must round-trip through its id");
        }
    }

    @Test
    void fromIdIsCaseInsensitiveAndNullSafe() {
        assertSame(WeaponArchetype.SHORTBOW, WeaponArchetype.fromId("SHORTBOW"));
        assertSame(WeaponArchetype.SHORTBOW, WeaponArchetype.fromId("  shortbow "));
        assertSame(WeaponArchetype.GREATSWORD, WeaponArchetype.fromId("GreatSword"));
        assertNull(WeaponArchetype.fromId(null));
        assertNull(WeaponArchetype.fromId("not_a_weapon"));
        assertNull(WeaponArchetype.fromId(""));
    }

    @Test
    void kindMappingMatchesCanon() {
        assertTrue(WeaponArchetype.LONGSWORD.isMelee());
        assertTrue(WeaponArchetype.GREATSWORD.isMelee());
        assertFalse(WeaponArchetype.SHORTBOW.isMelee());
        assertEquals(WeaponArchetype.Kind.RANGED, WeaponArchetype.SHORTBOW.kind());
        assertEquals(WeaponArchetype.Kind.CASTER, WeaponArchetype.WAND.kind());
        assertEquals(WeaponArchetype.Kind.UTILITY, WeaponArchetype.QUIVER.kind());
        assertEquals(WeaponArchetype.Kind.UTILITY, WeaponArchetype.TOWER_SHIELD.kind(),
                "the tower shield is a defensive/utility archetype, not a melee base-swing weapon");
    }

    @Test
    void meleeCountMatchesCanon() {
        long melee = java.util.Arrays.stream(WeaponArchetype.values()).filter(WeaponArchetype::isMelee).count();
        // Warrior 5 (longsword/greatsword/dagger/battleaxe/spear) + Tank 3 (warhammer/flail/heavy_axe) = 8.
        assertEquals(8, melee);
    }
}
