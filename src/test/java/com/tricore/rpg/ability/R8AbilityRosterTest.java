package com.tricore.rpg.ability;

import com.tricore.rpg.ability.abilities.CrashingLeapAbility;
import com.tricore.rpg.ability.abilities.CullingBoltAbility;
import com.tricore.rpg.ability.abilities.ExecutionerAbility;
import com.tricore.rpg.ability.abilities.GuardianSmashAbility;
import com.tricore.rpg.ability.abilities.HarpoonAbility;
import com.tricore.rpg.ability.abilities.LastStandAbility;
import com.tricore.rpg.ability.abilities.MaelstromAbility;
import com.tricore.rpg.ability.abilities.PinningThrustAbility;
import com.tricore.rpg.ability.abilities.PulverizeAbility;
import com.tricore.rpg.ability.abilities.ReavingChargeAbility;
import com.tricore.rpg.ability.abilities.ShieldChargeAbility;
import com.tricore.rpg.ability.abilities.ShieldSlamAbility;
import com.tricore.rpg.ability.abilities.SpearFlurryAbility;
import com.tricore.rpg.ability.abilities.SpearWallAbility;
import com.tricore.rpg.ability.abilities.TangleboltAbility;
import com.tricore.rpg.ability.abilities.TidalDashAbility;
import com.tricore.rpg.ability.abilities.ToxicQuarrelAbility;
import com.tricore.rpg.ability.abilities.WarcryAbility;
import com.tricore.rpg.ability.abilities.WindrushAbility;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the <b>19 new R8 Tome abilities</b> (metadata only — {@code run()} is server-side and is
 * the in-game acceptance check). Mirrors {@link R5AbilityRosterTest}: it locks each ability's {@code ability_id}, the
 * single vanilla weapon category it attaches to, its dispatch {@link Ability.Trigger}, PvE-only-ness, the R8
 * two-slot default ({@link Ability#stackable()} = false), and a declared floating-indicator colour — so a refactor
 * can't drift an ability onto the wrong weapon/trigger (breaking dispatch) or silently make a Tome self-stackable.
 * Constructing an ability + reading its metadata touches no Bukkit runtime (the {@code ItemKeys}-ctor crossbow ability
 * is built with a null keys, unused for metadata).
 */
class R8AbilityRosterTest {

    private record Spec(Ability ability, VanillaWeaponCategory category, Ability.Trigger trigger) {}

    /** Every R8 ability with its intended weapon category + dispatch trigger (the wiring the dispatchers rely on). */
    private static List<Spec> roster() {
        return List.of(
                // MACE
                new Spec(new CrashingLeapAbility(), VanillaWeaponCategory.MACE, Ability.Trigger.SNEAK_RIGHT_CLICK),
                new Spec(new PulverizeAbility(), VanillaWeaponCategory.MACE, Ability.Trigger.RIGHT_CLICK),
                new Spec(new GuardianSmashAbility(), VanillaWeaponCategory.MACE, Ability.Trigger.MACE_SMASH),
                // AXE
                new Spec(new ExecutionerAbility(), VanillaWeaponCategory.AXE, Ability.Trigger.RIGHT_CLICK),
                new Spec(new ReavingChargeAbility(), VanillaWeaponCategory.AXE, Ability.Trigger.RIGHT_CLICK),
                new Spec(new WarcryAbility(), VanillaWeaponCategory.AXE, Ability.Trigger.SNEAK_RIGHT_CLICK),
                // SPEAR
                new Spec(new PinningThrustAbility(), VanillaWeaponCategory.SPEAR, Ability.Trigger.RIGHT_CLICK),
                new Spec(new SpearFlurryAbility(), VanillaWeaponCategory.SPEAR, Ability.Trigger.RIGHT_CLICK),
                new Spec(new SpearWallAbility(), VanillaWeaponCategory.SPEAR, Ability.Trigger.SNEAK_RIGHT_CLICK),
                // TRIDENT (sneak-active — normal right-click still throws)
                new Spec(new HarpoonAbility(), VanillaWeaponCategory.TRIDENT, Ability.Trigger.SNEAK_RIGHT_CLICK),
                new Spec(new MaelstromAbility(), VanillaWeaponCategory.TRIDENT, Ability.Trigger.SNEAK_RIGHT_CLICK),
                new Spec(new TidalDashAbility(), VanillaWeaponCategory.TRIDENT, Ability.Trigger.SNEAK_RIGHT_CLICK),
                // SHIELD (sneak-active — normal right-click still blocks)
                new Spec(new LastStandAbility(), VanillaWeaponCategory.SHIELD, Ability.Trigger.SNEAK_RIGHT_CLICK),
                new Spec(new ShieldChargeAbility(), VanillaWeaponCategory.SHIELD, Ability.Trigger.SNEAK_RIGHT_CLICK),
                new Spec(new ShieldSlamAbility(), VanillaWeaponCategory.SHIELD, Ability.Trigger.SNEAK_RIGHT_CLICK),
                // CROSSBOW (R5 dedicated shoot trigger)
                new Spec(new CullingBoltAbility(), VanillaWeaponCategory.CROSSBOW, Ability.Trigger.CROSSBOW_SHOOT),
                new Spec(new TangleboltAbility(), VanillaWeaponCategory.CROSSBOW, Ability.Trigger.CROSSBOW_SHOOT),
                new Spec(new ToxicQuarrelAbility(null), VanillaWeaponCategory.CROSSBOW, Ability.Trigger.CROSSBOW_SHOOT),
                // BOW (full draw)
                new Spec(new WindrushAbility(), VanillaWeaponCategory.BOW, Ability.Trigger.BOW_FULL_DRAW));
    }

    @Test
    void rosterHasExactlyTheNineteenNewAbilities() {
        assertEquals(19, roster().size(), "R8 adds 19 new Tome abilities");
    }

    @Test
    void everyR8AbilityDeclaresItsCategoryTriggerAndIsPveOnly() {
        for (Spec s : roster()) {
            String id = s.ability().id();
            assertTrue(s.ability().categories().contains(s.category()),
                    id + " must accept the " + s.category() + " category");
            assertEquals(1, s.ability().categories().size(),
                    id + " should target exactly one vanilla category");
            assertEquals(s.trigger(), s.ability().trigger(), id + " must use the " + s.trigger() + " trigger");
            assertTrue(s.ability().pveOnly(), id + " must be PvE-only (spine §5)");
        }
    }

    @Test
    void allR8AbilityIdsAreUniqueAndWellFormed() {
        Set<String> seen = new HashSet<>();
        for (Spec s : roster()) {
            String id = s.ability().id();
            assertFalse(id.isBlank(), "ability id must not be blank");
            assertTrue(id.matches("[a-z][a-z_]*[a-z]"), "ability id must be lower_snake_case: " + id);
            assertTrue(seen.add(id), "duplicate R8 ability id: " + id);
        }
        assertEquals(19, seen.size(), "all 19 R8 ability ids are distinct");
    }

    @Test
    void noR8AbilityIsSelfStackableByDefault() {
        // R8 two-slot rule: applying the same Tome twice is rejected unless the ability explicitly opts in.
        for (Spec s : roster()) {
            assertFalse(s.ability().stackable(), s.ability().id() + " must not be self-stackable by default");
        }
    }

    @Test
    void everyR8AbilityDeclaresAFloatingIndicatorColour() {
        // presentation.md §2: the per-ability damage-number tint lives on the ability definition (not hardcoded).
        for (Spec s : roster()) {
            assertNotNull(s.ability().indicatorColor(),
                    s.ability().id() + " should declare its own damage-indicator colour");
        }
    }

    @Test
    void newDispatchFamiliesRouteThroughTheCorrectTriggers() {
        // Guard the non-melee dispatch paths explicitly (the ones a listener refactor could break).
        assertEquals(Ability.Trigger.MACE_SMASH, new GuardianSmashAbility().trigger());
        assertEquals(Ability.Trigger.CROSSBOW_SHOOT, new CullingBoltAbility().trigger());
        assertEquals(Ability.Trigger.CROSSBOW_SHOOT, new TangleboltAbility().trigger());
        assertEquals(Ability.Trigger.CROSSBOW_SHOOT, new ToxicQuarrelAbility(null).trigger());
        assertEquals(Ability.Trigger.BOW_FULL_DRAW, new WindrushAbility().trigger());
    }
}
