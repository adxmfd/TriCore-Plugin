package com.tricore.rpg.style;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.abilities.CleaveAbility;
import com.tricore.rpg.ability.abilities.FanOfKnivesAbility;
import com.tricore.rpg.ability.abilities.GroundSlamAbility;
import com.tricore.rpg.ability.abilities.IaijutsuAbility;
import com.tricore.rpg.ability.abilities.PiercingLineAbility;
import com.tricore.rpg.ability.abilities.SeismicSlamAbility;
import com.tricore.rpg.ability.abilities.ShadowstepAbility;
import com.tricore.rpg.ability.abilities.SunderAbility;
import com.tricore.rpg.ability.abilities.VolleyAbility;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Style ↔ Tome compatibility matrix (REDESIGN §R2.6 §5 / §R2.7) — the load-bearing rule that makes choosing a
 * Weapon Style meaningful. Verifies each ability accepts exactly the intended styles and rejects the invalid
 * combinations (e.g. Groundbreaker on a Dagger, Volley on a sword, the style-specific Tomes only on their one
 * style), and that a null style (plain vanilla weapon) is always allowed. Pure logic — {@link Ability#supportsStyle}
 * has no Bukkit dependency.
 */
class AbilityStyleCompatibilityTest {

    private final Ability sunder = new SunderAbility();
    private final Ability cleave = new CleaveAbility();
    private final Ability groundbreaker = new GroundSlamAbility();
    private final Ability piercingLine = new PiercingLineAbility();
    private final Ability fanOfKnives = new FanOfKnivesAbility();
    private final Ability iaijutsu = new IaijutsuAbility();
    private final Ability volley = new VolleyAbility(null);
    private final Ability shadowstep = new ShadowstepAbility();
    private final Ability seismic = new SeismicSlamAbility();

    @Test
    void nullStyleIsAlwaysAllowed() {
        for (Ability a : new Ability[]{sunder, cleave, groundbreaker, piercingLine, fanOfKnives, iaijutsu, volley,
                shadowstep, seismic}) {
            assertTrue(a.supportsStyle(null), a.id() + " must allow a styleless vanilla weapon");
        }
    }

    @Test
    void shadowstepIsDaggerOnly() {
        assertTrue(shadowstep.supportsStyle(WeaponStyle.DAGGER));
        assertFalse(shadowstep.supportsStyle(WeaponStyle.STANDARD_SWORD));
        assertFalse(shadowstep.supportsStyle(WeaponStyle.KATANA));
        assertFalse(shadowstep.supportsStyle(WeaponStyle.GREATSWORD));
        assertFalse(shadowstep.supportsStyle(WeaponStyle.SHORTBOW));
    }

    @Test
    void seismicSlamIsAMaceTomeAndFiresOnSmash() {
        assertTrue(seismic.categories().contains(VanillaWeaponCategory.MACE), "Seismic Slam is a MACE Tome");
        assertEquals(Ability.Trigger.MACE_SMASH, seismic.trigger(), "it fires on a real smash, not a right click");
        // No MACE Weapon Style exists yet, so a null (plain mace) style is what it runs on; it rejects sword/bow styles.
        assertTrue(seismic.supportsStyle(null));
        assertFalse(seismic.supportsStyle(WeaponStyle.GREATSWORD), "a sword style is not a mace");
        assertFalse(seismic.supportsStyle(WeaponStyle.SHORTBOW));
    }

    @Test
    void activationsAreNotAllTheSameRightClick() {
        // The dispatcher isn't uniform: bow tomes full-draw, mace tomes on-smash, sword tomes right-click.
        assertEquals(Ability.Trigger.BOW_FULL_DRAW, volley.trigger());
        assertEquals(Ability.Trigger.MACE_SMASH, seismic.trigger());
        assertEquals(Ability.Trigger.SNEAK_RIGHT_CLICK, groundbreaker.trigger());
        assertEquals(Ability.Trigger.RIGHT_CLICK, sunder.trigger());
    }

    @Test
    void sunderSupportsEverySwordStyleButNoBowStyle() {
        for (WeaponStyle s : new WeaponStyle[]{WeaponStyle.STANDARD_SWORD, WeaponStyle.LONGSWORD,
                WeaponStyle.GREATSWORD, WeaponStyle.DAGGER, WeaponStyle.KATANA}) {
            assertTrue(sunder.supportsStyle(s), "Sunder should support " + s.id());
        }
        assertFalse(sunder.supportsStyle(WeaponStyle.SHORTBOW));
        assertFalse(sunder.supportsStyle(WeaponStyle.GREATBOW));
    }

    @Test
    void cleaveIsForTheBroadSwordsOnly() {
        assertTrue(cleave.supportsStyle(WeaponStyle.STANDARD_SWORD));
        assertTrue(cleave.supportsStyle(WeaponStyle.LONGSWORD));
        assertTrue(cleave.supportsStyle(WeaponStyle.GREATSWORD));
        assertFalse(cleave.supportsStyle(WeaponStyle.DAGGER), "Cleave excludes the Dagger (it uses Fan of Knives)");
        assertFalse(cleave.supportsStyle(WeaponStyle.KATANA), "Cleave excludes the Katana (it uses Iaijutsu)");
        assertFalse(cleave.supportsStyle(WeaponStyle.SHORTBOW));
    }

    @Test
    void styleSpecificTomesBindToExactlyOneStyle() {
        // Piercing Line — Longsword only.
        assertTrue(piercingLine.supportsStyle(WeaponStyle.LONGSWORD));
        assertFalse(piercingLine.supportsStyle(WeaponStyle.STANDARD_SWORD));
        assertFalse(piercingLine.supportsStyle(WeaponStyle.GREATSWORD));
        assertFalse(piercingLine.supportsStyle(WeaponStyle.DAGGER));
        // Fan of Knives — Dagger only.
        assertTrue(fanOfKnives.supportsStyle(WeaponStyle.DAGGER));
        assertFalse(fanOfKnives.supportsStyle(WeaponStyle.STANDARD_SWORD));
        assertFalse(fanOfKnives.supportsStyle(WeaponStyle.KATANA));
        // Iaijutsu — Katana only.
        assertTrue(iaijutsu.supportsStyle(WeaponStyle.KATANA));
        assertFalse(iaijutsu.supportsStyle(WeaponStyle.STANDARD_SWORD));
        assertFalse(iaijutsu.supportsStyle(WeaponStyle.DAGGER));
        // None accept a bow.
        for (Ability a : new Ability[]{piercingLine, fanOfKnives, iaijutsu}) {
            assertFalse(a.supportsStyle(WeaponStyle.SHORTBOW), a.id() + " must reject a bow style");
        }
    }

    @Test
    void groundbreakerExcludesDaggerAndKatana() {
        assertTrue(groundbreaker.supportsStyle(WeaponStyle.STANDARD_SWORD));
        assertTrue(groundbreaker.supportsStyle(WeaponStyle.LONGSWORD));
        assertTrue(groundbreaker.supportsStyle(WeaponStyle.GREATSWORD));
        assertFalse(groundbreaker.supportsStyle(WeaponStyle.DAGGER), "Groundbreaker must exclude the Dagger");
        assertFalse(groundbreaker.supportsStyle(WeaponStyle.KATANA), "Groundbreaker must exclude the Katana");
        assertFalse(groundbreaker.supportsStyle(WeaponStyle.LONGBOW));
    }

    @Test
    void volleySupportsEveryBowStyleButNoSwordStyle() {
        for (WeaponStyle s : new WeaponStyle[]{WeaponStyle.STANDARD_BOW, WeaponStyle.SHORTBOW,
                WeaponStyle.LONGBOW, WeaponStyle.GREATBOW}) {
            assertTrue(volley.supportsStyle(s), "Volley should support " + s.id());
        }
        assertFalse(volley.supportsStyle(WeaponStyle.GREATSWORD));
        assertFalse(volley.supportsStyle(WeaponStyle.DAGGER));
    }
}
