package com.tricore.rpg.tome;

import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.abilities.CleaveAbility;
import com.tricore.rpg.ability.abilities.GroundSlamAbility;
import com.tricore.rpg.ability.abilities.SunderAbility;
import com.tricore.rpg.ability.abilities.VolleyAbility;
import com.tricore.rpg.style.WeaponStyle;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Pure-logic tests for {@link TomeService#compatibilityError} — the single decision that gates the Anvil preview
 * (a valid output only shows for a compatible combo), the {@code /tome} command, and smithing. Covers category
 * incompatibility, the valid case, Weapon-Style restriction, and the R8 two-slot rules (slot occupancy, duplicate
 * rejection, trigger-collision). The on-ItemStack behaviours the Anvil workflow adds (metadata preservation, atomic
 * take, XP cost, dup protection) are server-side and covered by the in-game checklist, per the no-MockBukkit convention.
 */
class TomeCompatibilityTest {

    private final Ability groundbreaker = new GroundSlamAbility();
    private final Ability cleave = new CleaveAbility();
    private final Ability sunder = new SunderAbility();
    private final Ability volley = new VolleyAbility(null);

    /** Apply into an empty Slot I with nothing else on the weapon (the common single-tome case). */
    private static String err(Ability a, VanillaWeaponCategory cat, WeaponStyle style) {
        return TomeService.compatibilityError(a, cat, style, List.of(), TomeSlot.I, false);
    }

    @Test
    void swordPlusGroundbreakerIsValid() {
        assertNull(err(groundbreaker, VanillaWeaponCategory.SWORD, null));
    }

    @Test
    void bowPlusGroundbreakerHasNoValidResult() {
        assertNotNull(err(groundbreaker, VanillaWeaponCategory.BOW, null),
                "Bow + Groundbreaker must be rejected (wrong category)");
    }

    @Test
    void bowPlusVolleyIsValidButSwordPlusVolleyIsNot() {
        assertNull(err(volley, VanillaWeaponCategory.BOW, null));
        assertNotNull(err(volley, VanillaWeaponCategory.SWORD, null));
    }

    @Test
    void styleRestrictionIsEnforced() {
        assertNull(err(cleave, VanillaWeaponCategory.SWORD, WeaponStyle.GREATSWORD));
        assertNotNull(err(cleave, VanillaWeaponCategory.SWORD, WeaponStyle.KATANA));
        assertNotNull(err(cleave, VanillaWeaponCategory.SWORD, WeaponStyle.DAGGER));
        assertNotNull(err(groundbreaker, VanillaWeaponCategory.SWORD, WeaponStyle.KATANA));
        assertNull(err(sunder, VanillaWeaponCategory.SWORD, WeaponStyle.DAGGER));
    }

    @Test
    void styleSpecificTomesRejectTheWrongStyle() {
        Ability piercingLine = new com.tricore.rpg.ability.abilities.PiercingLineAbility();
        Ability fanOfKnives = new com.tricore.rpg.ability.abilities.FanOfKnivesAbility();
        Ability iaijutsu = new com.tricore.rpg.ability.abilities.IaijutsuAbility();
        assertNull(err(piercingLine, VanillaWeaponCategory.SWORD, WeaponStyle.LONGSWORD));
        assertNotNull(err(piercingLine, VanillaWeaponCategory.SWORD, WeaponStyle.GREATSWORD));
        assertNull(err(fanOfKnives, VanillaWeaponCategory.SWORD, WeaponStyle.DAGGER));
        assertNotNull(err(fanOfKnives, VanillaWeaponCategory.SWORD, WeaponStyle.STANDARD_SWORD));
        assertNull(err(iaijutsu, VanillaWeaponCategory.SWORD, WeaponStyle.KATANA));
        assertNotNull(err(iaijutsu, VanillaWeaponCategory.SWORD, WeaponStyle.DAGGER));
    }

    @Test
    void maceSeismicSlamBindsToMaceButNotSwordOrBow() {
        Ability seismic = new com.tricore.rpg.ability.abilities.SeismicSlamAbility();
        assertNull(err(seismic, VanillaWeaponCategory.MACE, null), "Mace + Seismic Slam is valid");
        assertNotNull(err(seismic, VanillaWeaponCategory.SWORD, null));
        assertNotNull(err(seismic, VanillaWeaponCategory.BOW, null));
    }

    @Test
    void shadowstepBindsToTheDaggerStyleOnly() {
        Ability shadowstep = new com.tricore.rpg.ability.abilities.ShadowstepAbility();
        assertNull(err(shadowstep, VanillaWeaponCategory.SWORD, WeaponStyle.DAGGER));
        assertNull(err(shadowstep, VanillaWeaponCategory.SWORD, null), "a styleless sword is allowed (null style)");
        assertNotNull(err(shadowstep, VanillaWeaponCategory.SWORD, WeaponStyle.GREATSWORD));
        assertNotNull(err(shadowstep, VanillaWeaponCategory.BOW, null));
    }

    // ---- R8 two-slot rules ----

    @Test
    void occupiedTargetSlotIsRejected() {
        // A fully compatible combo is rejected when the TARGET slot is already filled.
        assertNotNull(TomeService.compatibilityError(sunder, VanillaWeaponCategory.SWORD, null,
                List.of(), TomeSlot.I, true), "an occupied target slot must be rejected");
        // The same tome into a free slot (Slot II) with a different-trigger ability already present is fine.
        assertNull(TomeService.compatibilityError(sunder, VanillaWeaponCategory.SWORD, null,
                List.of(groundbreaker), TomeSlot.II, false),
                "a free slot alongside a different-trigger ability is valid");
    }

    @Test
    void duplicateAbilityAcrossSlotsIsRejected() {
        // Sunder is not stackable — it can't occupy both slots.
        assertNotNull(TomeService.compatibilityError(sunder, VanillaWeaponCategory.SWORD, null,
                List.of(sunder), TomeSlot.II, false), "the same non-stackable ability can't be applied twice");
    }

    @Test
    void twoAbilitiesSharingATriggerAreRejected() {
        // Cleave and Sunder both fire on RIGHT_CLICK — dispatch would be ambiguous, so the second is rejected.
        assertNotNull(TomeService.compatibilityError(sunder, VanillaWeaponCategory.SWORD, null,
                List.of(cleave), TomeSlot.II, false), "two RIGHT_CLICK abilities can't share a weapon");
        // Cleave (RIGHT_CLICK) + Groundbreaker (SNEAK_RIGHT_CLICK) is fine — distinct triggers.
        assertNull(TomeService.compatibilityError(groundbreaker, VanillaWeaponCategory.SWORD, null,
                List.of(cleave), TomeSlot.II, false), "distinct triggers may share a weapon");
    }
}
