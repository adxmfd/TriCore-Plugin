package com.tricore.rpg.style;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the R8 <b>armour axis</b> of {@link WeaponTier} ({@code canon/tiers.md}) — the post-Netherite
 * tiers now grant modest, capped bumps to REAL vanilla armour attributes (armour / armour-toughness /
 * knockback-resistance), never a fake defence stat. {@link WeaponStyleScalingTest} already locks the weapon axis
 * (attack damage/speed, {@code next()}, {@code fromPdc}); this covers only the armour axis so the two don't overlap.
 */
class WeaponTierArmorAxisTest {

    @Test
    void onlyPostNetheriteTiersModifyArmor() {
        assertFalse(WeaponTier.NETHERITE.modifiesArmor(), "the baseline tier changes no armour attribute");
        assertTrue(WeaponTier.FORGED.modifiesArmor());
        assertTrue(WeaponTier.TEMPERED.modifiesArmor());
        assertTrue(WeaponTier.MASTERWORK.modifiesArmor());
    }

    @Test
    void armorToughnessAndKnockbackClimbMonotonicallyUpTheLadder() {
        WeaponTier[] ladder = {WeaponTier.NETHERITE, WeaponTier.FORGED, WeaponTier.TEMPERED, WeaponTier.MASTERWORK};
        double prevArmor = Double.NEGATIVE_INFINITY;
        double prevTough = Double.NEGATIVE_INFINITY;
        double prevKb = Double.NEGATIVE_INFINITY;
        for (WeaponTier t : ladder) {
            assertTrue(t.armorMult() >= prevArmor, t.id() + " armorMult must not drop up the ladder");
            assertTrue(t.toughnessMult() >= prevTough, t.id() + " toughnessMult must not drop up the ladder");
            assertTrue(t.knockbackResistAdd() >= prevKb, t.id() + " knockbackResistAdd must not drop up the ladder");
            prevArmor = t.armorMult();
            prevTough = t.toughnessMult();
            prevKb = t.knockbackResistAdd();
        }
        // Netherite is the neutral baseline (1.0 / 1.0 / 0.0).
        assertEquals(1.0, WeaponTier.NETHERITE.armorMult(), 1e-9);
        assertEquals(1.0, WeaponTier.NETHERITE.toughnessMult(), 1e-9);
        assertEquals(0.0, WeaponTier.NETHERITE.knockbackResistAdd(), 1e-9);
        // Masterwork is the top of the ladder on every armour lever.
        assertTrue(WeaponTier.MASTERWORK.armorMult() > WeaponTier.NETHERITE.armorMult());
        assertTrue(WeaponTier.MASTERWORK.toughnessMult() > WeaponTier.NETHERITE.toughnessMult());
        assertTrue(WeaponTier.MASTERWORK.knockbackResistAdd() > WeaponTier.NETHERITE.knockbackResistAdd());
    }

    @Test
    void armorBumpsStayModestNotBulletSponge() {
        // "capped, Minecraft-scale" — Masterwork is best-legit, not invincible.
        for (WeaponTier t : WeaponTier.values()) {
            assertTrue(t.armorMult() >= 1.0 && t.armorMult() <= 1.2,
                    t.id() + " armorMult must be a modest 1.0..1.2 bump");
            assertTrue(t.toughnessMult() >= 1.0 && t.toughnessMult() <= 1.2,
                    t.id() + " toughnessMult must be a modest 1.0..1.2 bump");
            assertTrue(t.knockbackResistAdd() >= 0.0 && t.knockbackResistAdd() <= 0.1,
                    t.id() + " knockbackResistAdd must be a small additive amount");
        }
        assertTrue(WeaponTier.MASTERWORK.armorMult() <= 1.2, "Masterwork armorMult is capped at a modest 1.2");
    }
}
