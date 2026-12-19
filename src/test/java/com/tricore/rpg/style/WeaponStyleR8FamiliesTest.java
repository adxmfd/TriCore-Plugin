package com.tricore.rpg.style;

import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the R8 {@link WeaponStyle} <b>archetype axes</b> across the newly-styled weapon families
 * (§R2.7 extended to all eight families in R8) and the boss-unique styles. Complements {@link WeaponStyleTest} (roster
 * counts / id round-trip) and {@link WeaponStyleScalingTest} (the sword/bow scaling numbers) without duplicating them:
 * here the contract is which families carry <b>real vanilla-attribute tradeoffs</b> vs which are identity-only, and the
 * sign of those tradeoffs (heavy = harder + slower, light = weaker + faster, reach = longer interaction range).
 */
class WeaponStyleR8FamiliesTest {

    @Test
    void meleeFamilyNonStandardStylesCarryRealAttributeTradeoffs() {
        WeaponStyle[] meleeSpecializations = {
                // AXE
                WeaponStyle.BATTLEAXE, WeaponStyle.HATCHET,
                // SPEAR
                WeaponStyle.PIKE, WeaponStyle.HALBERD,
                // MACE
                WeaponStyle.WARHAMMER, WeaponStyle.FLANGED_MACE,
                // TRIDENT
                WeaponStyle.WARGLAIVE, WeaponStyle.TIDEBREAKER,
        };
        for (WeaponStyle s : meleeSpecializations) {
            assertFalse(s.isStandard(), s.id() + " is a specialization, not the standard style");
            assertTrue(s.modifiesAttributes(),
                    s.id() + " (melee family) must carry a real vanilla-attribute tradeoff");
        }
    }

    @Test
    void crossbowAndShieldStylesAreIdentityOnlyNoAttributeChanges() {
        // Crossbows/shields have no melee attributes, so all their styles are pure identity (behaviour + lore only).
        WeaponStyle[] identityOnly = {
                WeaponStyle.STANDARD_CROSSBOW, WeaponStyle.HEAVY_CROSSBOW, WeaponStyle.REPEATING_CROSSBOW,
                WeaponStyle.STANDARD_SHIELD, WeaponStyle.TOWER_SHIELD, WeaponStyle.BUCKLER,
        };
        for (WeaponStyle s : identityOnly) {
            assertFalse(s.modifiesAttributes(),
                    s.id() + " (crossbow/shield) must NOT write any attribute modifier (identity-only)");
            assertEquals(1.0, s.damageMult(), 1e-9, s.id() + " damageMult must be neutral");
            assertEquals(1.0, s.speedMult(), 1e-9, s.id() + " speedMult must be neutral");
            assertEquals(0.0, s.reachDelta(), 1e-9, s.id() + " reachDelta must be neutral");
        }
    }

    @Test
    void everyNonStandardMeleeStyleModifiesWhileEveryProjectileDefensiveStyleDoesNot() {
        for (WeaponStyle s : WeaponStyle.values()) {
            boolean melee = switch (s.baseCategory()) {
                case SWORD, AXE, SPEAR, MACE, TRIDENT -> true;
                case BOW, CROSSBOW, SHIELD -> false;
            };
            if (melee) {
                // Non-standard melee styles always carry a tradeoff; the standard melee style never does.
                assertEquals(!s.isStandard(), s.modifiesAttributes(),
                        s.id() + ": melee tradeoff should be present iff it is a specialization");
            } else {
                assertFalse(s.modifiesAttributes(),
                        s.id() + ": projectile/defensive families never change melee attributes");
            }
        }
    }

    @Test
    void heavyStylesHitHarderAndSlowerLightStylesHitLessAndFaster() {
        // Heavy archetypes: damage multiplier ≥ 1 and attack-speed multiplier ≤ 1.
        WeaponStyle[] heavy = {
                WeaponStyle.BATTLEAXE, WeaponStyle.HALBERD, WeaponStyle.WARHAMMER,
                WeaponStyle.TIDEBREAKER, WeaponStyle.GREATSWORD, WeaponStyle.GRAVEKEEPER_GREATSLAB,
        };
        for (WeaponStyle s : heavy) {
            assertTrue(s.damageMult() >= 1.0, s.id() + " (heavy) should hit at least as hard");
            assertTrue(s.speedMult() <= 1.0, s.id() + " (heavy) should not attack faster than baseline");
        }
        // Light archetypes: damage multiplier < 1 and attack-speed multiplier > 1.
        WeaponStyle[] light = {WeaponStyle.HATCHET, WeaponStyle.WARGLAIVE, WeaponStyle.DAGGER};
        for (WeaponStyle s : light) {
            assertTrue(s.damageMult() < 1.0, s.id() + " (light) trades damage away");
            assertTrue(s.speedMult() > 1.0, s.id() + " (light) attacks faster");
        }
        // Reach archetypes extend interaction range (and the delta stays inside the ≤4.2 clamp band).
        for (WeaponStyle s : new WeaponStyle[]{WeaponStyle.PIKE, WeaponStyle.WARGLAIVE}) {
            assertTrue(s.reachDelta() > 0.0, s.id() + " (reach) extends interaction range");
        }
    }

    @Test
    void bossUniqueStylesExistInTheRightFamiliesWithConsistentAttributeBehaviour() {
        // Gravekeeper's Greatslab — the heaviest sword archetype (carries a real melee tradeoff).
        assertEquals(VanillaWeaponCategory.SWORD, WeaponStyle.GRAVEKEEPER_GREATSLAB.baseCategory());
        assertFalse(WeaponStyle.GRAVEKEEPER_GREATSLAB.isStandard());
        assertTrue(WeaponStyle.GRAVEKEEPER_GREATSLAB.modifiesAttributes(),
                "the greatslab is a real (colossal) sword archetype");
        assertTrue(WeaponStyle.GRAVEKEEPER_GREATSLAB.damageMult() > WeaponStyle.GREATSWORD.damageMult(),
                "the boss greatslab out-hits the ordinary greatsword");

        // Broodmother's Sting — a bow, so pure identity (its power is the baked homing-venom swarm, not attributes).
        assertEquals(VanillaWeaponCategory.BOW, WeaponStyle.BROODMOTHER_STING.baseCategory());
        assertFalse(WeaponStyle.BROODMOTHER_STING.modifiesAttributes(), "bow boss uniques carry no melee attributes");

        // Emberwarden's Bulwark — a shield, so pure identity (its power is the baked Forge Ward stance).
        assertEquals(VanillaWeaponCategory.SHIELD, WeaponStyle.EMBERWARDEN_BULWARK.baseCategory());
        assertFalse(WeaponStyle.EMBERWARDEN_BULWARK.modifiesAttributes(), "shield boss uniques carry no attributes");
    }
}
