package com.tricore.dungeon.mob;

import com.tricore.dungeon.def.DifficultyRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for {@link MobScaling} ({@code dungeon-combat} spec Part 4/5): HP scales by difficulty AND
 * party size; damage scales by difficulty ONLY. Locks the shipped multiplier table + the spec's worked examples.
 */
class MobScalingTest {

    private final DifficultyRegistry reg = DifficultyRegistry.defaults();
    private final PartyScaling party = PartyScaling.defaults();

    @Test
    void hpScalesByEveryDifficultyMultiplier() {
        double base = 100;
        assertEquals(100, MobScaling.scaledHp(base, reg.get("normal"), party, 1), 1e-6);
        assertEquals(125, MobScaling.scaledHp(base, reg.get("veteran"), party, 1), 1e-6);
        assertEquals(155, MobScaling.scaledHp(base, reg.get("nightmare"), party, 1), 1e-6);
        assertEquals(190, MobScaling.scaledHp(base, reg.get("torment"), party, 1), 1e-6);
        assertEquals(230, MobScaling.scaledHp(base, reg.get("mythic"), party, 1), 1e-6);
    }

    @Test
    void damageScalesByEveryDifficultyMultiplier() {
        double base = 10;
        assertEquals(10.0, MobScaling.scaledDamage(base, reg.get("normal")), 1e-6);
        assertEquals(11.5, MobScaling.scaledDamage(base, reg.get("veteran")), 1e-6);
        assertEquals(13.0, MobScaling.scaledDamage(base, reg.get("nightmare")), 1e-6);
        assertEquals(15.0, MobScaling.scaledDamage(base, reg.get("torment")), 1e-6);
        assertEquals(17.0, MobScaling.scaledDamage(base, reg.get("mythic")), 1e-6);
    }

    @Test
    void hpScalesByPartySize1to5() {
        double base = 100;
        assertEquals(100, MobScaling.scaledHp(base, reg.get("normal"), party, 1), 1e-6);
        assertEquals(135, MobScaling.scaledHp(base, reg.get("normal"), party, 2), 1e-6);
        assertEquals(170, MobScaling.scaledHp(base, reg.get("normal"), party, 3), 1e-6);
        assertEquals(205, MobScaling.scaledHp(base, reg.get("normal"), party, 4), 1e-6);
        assertEquals(240, MobScaling.scaledHp(base, reg.get("normal"), party, 5), 1e-6);
    }

    @Test
    void difficultyAndPartyCombine_specWorkedExample() {
        // Bone Brute base 160 HP (spec Part 5): Normal 5p = 160×1.00×2.40 = 384; Mythic 5p = 160×2.30×2.40 = 883.2.
        assertEquals(384.0, MobScaling.scaledHp(160, reg.get("normal"), party, 5), 1e-6);
        assertEquals(883.2, MobScaling.scaledHp(160, reg.get("mythic"), party, 5), 1e-6);
        // Graveguard base 110 HP (spec Part 4 anchors, solo): 137.5 / 170.5 / 209 / 253.
        assertEquals(137.5, MobScaling.scaledHp(110, reg.get("veteran"), party, 1), 1e-6);
        assertEquals(170.5, MobScaling.scaledHp(110, reg.get("nightmare"), party, 1), 1e-6);
        assertEquals(209.0, MobScaling.scaledHp(110, reg.get("torment"), party, 1), 1e-6);
        assertEquals(253.0, MobScaling.scaledHp(110, reg.get("mythic"), party, 1), 1e-6);
    }

    @Test
    void resolveDamageIsPartyIndependentButHpIsNot() {
        MobSpec solo = MobScaling.resolve(DungeonMobType.CRYPT_WALKER, reg.get("mythic"), party, 1);
        MobSpec five = MobScaling.resolve(DungeonMobType.CRYPT_WALKER, reg.get("mythic"), party, 5);
        assertEquals(solo.damage(), five.damage(), 1e-9); // party size must not make hits deadlier
        assertTrue(five.hp() > solo.hp());                 // but it does make them tankier
    }

    @Test
    void resolveCarriesTypeStatsThrough() {
        MobSpec g = MobScaling.resolve(DungeonMobType.GRAVEGUARD, reg.get("normal"), party, 1);
        assertEquals(DungeonMobType.GRAVEGUARD, g.type());
        assertEquals(110, g.hp(), 1e-6);
        assertEquals(9.0, g.damage(), 1e-6);
        assertEquals(MobArmorKit.IRON_PARTIAL, g.armorKit());
        assertFalse(g.elite());
    }

    @Test
    void nullDifficultyAndPartyDefaultToUnity() {
        assertEquals(50, MobScaling.scaledHp(50, null, null, 3), 1e-6);
        assertEquals(7, MobScaling.scaledDamage(7, null), 1e-6);
    }

    @Test
    void meleeDamageIsCappedSoAutoAttacksCannotOneShot() {
        // Miniboss 13 base × mythic 1.70 = 22.1 and Elite 12 × 1.70 = 20.4 — both clamp to the 18 ceiling.
        assertEquals(18.0, MobScaling.scaledDamage(DungeonMobType.CRYPT_MINIBOSS.baseDamage(), reg.get("mythic")), 1e-9);
        assertEquals(18.0, MobScaling.scaledDamage(DungeonMobType.ELITE_GRAVEGUARD.baseDamage(), reg.get("mythic")), 1e-9);
        // Below the ceiling scaling is unclamped (Bone Brute 10 × 1.70 = 17).
        assertEquals(17.0, MobScaling.scaledDamage(DungeonMobType.BONE_BRUTE.baseDamage(), reg.get("mythic")), 1e-6);
        assertEquals(MobScaling.MELEE_DAMAGE_CAP, MobScaling.resolve(DungeonMobType.CRYPT_MINIBOSS, reg.get("mythic"), party, 5).damage(), 1e-9);
    }
}
