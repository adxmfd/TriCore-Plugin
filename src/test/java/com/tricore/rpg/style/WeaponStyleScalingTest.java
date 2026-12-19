package com.tricore.rpg.style;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic tests for R2.7 Weapon-Style <b>attribute scaling</b> — the heart of "real archetype tradeoffs, not RPG
 * stats." {@link WeaponStyleService#styledAmount} converts a material's vanilla base modifier into the styled one, so
 * a Style is a multiplier on the weapon's own base (Diamond vs Netherite vs the new Copper tier) rather than a baked
 * number. Representative vanilla base ATTACK_DAMAGE modifier amounts (displayed = 1.0 + amount): copper +4 (→5),
 * diamond +6 (→7), netherite +7 (→8); sword ATTACK_SPEED base modifier −2.4 (→1.6). The live application on a real
 * ItemStack is an in-game check (no MockBukkit), but every number below is exact and Bukkit-free.
 */
class WeaponStyleScalingTest {

    private static final double D = WeaponStyleService.PLAYER_BASE_ATTACK_DAMAGE; // 1.0
    private static final double S = WeaponStyleService.PLAYER_BASE_ATTACK_SPEED;  // 4.0

    private static double displayedDamage(double defAmount, double mult) {
        return D + WeaponStyleService.styledAmount(defAmount, D, mult);
    }

    private static double displayedSpeed(double defAmount, double mult) {
        return S + WeaponStyleService.styledAmount(defAmount, S, mult);
    }

    @Test
    void standardStyleIsIdentity() {
        assertEquals(7.0, displayedDamage(6, WeaponStyle.STANDARD_SWORD.damageMult()), 1e-9);
        assertEquals(1.6, displayedSpeed(-2.4, WeaponStyle.STANDARD_SWORD.speedMult()), 1e-9);
        assertFalse(WeaponStyle.STANDARD_SWORD.modifiesAttributes(), "standard sword changes nothing");
    }

    @Test
    void greatswordHitsHarderAndSlower() {
        double greatDmg = displayedDamage(6, WeaponStyle.GREATSWORD.damageMult());  // (1+6)*1.40 = 9.8
        double greatSpd = displayedSpeed(-2.4, WeaponStyle.GREATSWORD.speedMult()); // 1.6*0.65 = 1.04
        assertEquals(9.8, greatDmg, 1e-9);
        assertTrue(greatDmg > 7.0, "greatsword hits harder than a standard sword");
        assertTrue(greatSpd < 1.6, "greatsword attacks slower than a standard sword");
    }

    @Test
    void daggerHitsLessButMuchFaster() {
        double dagDmg = displayedDamage(6, WeaponStyle.DAGGER.damageMult());  // 7*0.65 = 4.55
        double dagSpd = displayedSpeed(-2.4, WeaponStyle.DAGGER.speedMult()); // 1.6*1.70 = 2.72
        assertTrue(dagDmg < 7.0, "dagger hits for less");
        assertTrue(dagSpd > 1.6, "dagger attacks faster");
        assertEquals(2.72, dagSpd, 1e-9);
        assertTrue(dagSpd < 22.0, "attack-speed attribute stays far under the Watchdog CPS ceiling");
    }

    @Test
    void sameStyleScalesWithMaterialTier() {
        // Identical Greatsword multiplier, different material base → progression is preserved (never baked stale).
        double copper = displayedDamage(4, WeaponStyle.GREATSWORD.damageMult());    // (1+4)*1.40 = 7.0
        double diamond = displayedDamage(6, WeaponStyle.GREATSWORD.damageMult());   // (1+6)*1.40 = 9.8
        double netherite = displayedDamage(7, WeaponStyle.GREATSWORD.damageMult()); // (1+7)*1.40 = 11.2
        assertTrue(netherite > diamond && diamond > copper, "a Netherite Greatsword out-scales Diamond out-scales Copper");
        assertEquals(11.2, netherite, 1e-9);
    }

    @Test
    void bowStylesCarryNoMeleeAttributeChanges() {
        assertFalse(WeaponStyle.STANDARD_BOW.modifiesAttributes());
        assertFalse(WeaponStyle.SHORTBOW.modifiesAttributes());
        assertFalse(WeaponStyle.LONGBOW.modifiesAttributes());
        assertFalse(WeaponStyle.GREATBOW.modifiesAttributes());
    }

    @Test
    void everyNonStandardSwordStyleActuallyModifiesAttributes() {
        for (WeaponStyle s : new WeaponStyle[]{WeaponStyle.LONGSWORD, WeaponStyle.GREATSWORD,
                WeaponStyle.DAGGER, WeaponStyle.KATANA}) {
            assertTrue(s.modifiesAttributes(), s.id() + " must carry a real attribute tradeoff");
        }
    }

    // ---- R3: post-Netherite tiers compose on top of the Style, still scale-safe ----

    @Test
    void tiersComposeMultiplicativelyOnTopOfStyleAndStillScaleWithMaterial() {
        // A Masterwork Greatsword = the Greatsword multiplier × the Masterwork multiplier, on the material's own base
        // (never a baked number). Composed exactly as WeaponStyleService does (dmgMult = styleMult * tierMult).
        double combined = WeaponStyle.GREATSWORD.damageMult() * WeaponTier.MASTERWORK.damageMult(); // 1.40 * 1.20
        double netherite = displayedDamage(7, combined);  // (1+7)*1.40*1.20 = 13.44
        double diamond = displayedDamage(6, combined);    // (1+6)*1.40*1.20 = 11.76
        assertEquals(13.44, netherite, 1e-9);
        assertTrue(netherite > diamond, "a tier still respects material progression — never baked stale");
        assertTrue(netherite <= 18.0, "a Masterwork Greatsword base stays within the spine §3 per-hit band");
    }

    @Test
    void netheriteTierIsIdentityAndTiersAreSequential() {
        assertFalse(WeaponTier.NETHERITE.modifiesAttributes(), "the baseline tier changes nothing");
        assertTrue(WeaponTier.FORGED.modifiesAttributes());
        assertEquals(WeaponTier.FORGED, WeaponTier.NETHERITE.next());
        assertEquals(WeaponTier.TEMPERED, WeaponTier.FORGED.next());
        assertEquals(WeaponTier.MASTERWORK, WeaponTier.TEMPERED.next());
        assertNull(WeaponTier.MASTERWORK.next(), "Masterwork is the top tier");
        assertEquals(WeaponTier.NETHERITE, WeaponTier.fromPdc(null), "absent stamp = baseline Netherite");
        assertEquals(WeaponTier.FORGED, WeaponTier.fromPdc("forged"));
        assertEquals(WeaponTier.NETHERITE, WeaponTier.fromPdc("garbage"), "an unknown stamp degrades to baseline");
    }

    @Test
    void higherTiersHitHarderButAllStayInBand() {
        double styleMult = WeaponStyle.STANDARD_SWORD.damageMult(); // 1.0 — isolate the tier axis
        double forged = displayedDamage(7, styleMult * WeaponTier.FORGED.damageMult());
        double tempered = displayedDamage(7, styleMult * WeaponTier.TEMPERED.damageMult());
        double masterwork = displayedDamage(7, styleMult * WeaponTier.MASTERWORK.damageMult());
        assertTrue(masterwork > tempered && tempered > forged, "each tier out-scales the last");
        assertTrue(masterwork <= 18.0, "even a Masterwork standard sword base stays within the band");
    }
}
