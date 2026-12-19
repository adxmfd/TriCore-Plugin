package com.tricore.rpg.ability;

import com.tricore.rpg.ability.abilities.ArmorShredAbility;
import com.tricore.rpg.ability.abilities.BladeRushAbility;
import com.tricore.rpg.ability.abilities.BulwarkAbility;
import com.tricore.rpg.ability.abilities.DeadeyeAbility;
import com.tricore.rpg.ability.abilities.EmberWardAbility;
import com.tricore.rpg.ability.abilities.ImpalerAbility;
import com.tricore.rpg.ability.abilities.ScatterboltAbility;
import com.tricore.rpg.ability.abilities.ShieldBashAbility;
import com.tricore.rpg.ability.abilities.SiegeBoltAbility;
import com.tricore.rpg.ability.abilities.SkewerAbility;
import com.tricore.rpg.ability.abilities.SoulCleaveAbility;
import com.tricore.rpg.ability.abilities.SpearfallAbility;
import com.tricore.rpg.ability.abilities.TauntAbility;
import com.tricore.rpg.ability.abilities.TidalSurgeAbility;
import com.tricore.rpg.ability.abilities.VenomShotAbility;
import com.tricore.rpg.ability.abilities.VenomVolleyAbility;
import com.tricore.rpg.ability.abilities.WhirlGlaiveAbility;
import com.tricore.rpg.ability.abilities.WhirlwindAbility;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the R5 Tome roster (metadata only — {@code run()} is server-side and is the in-game
 * acceptance check). Locks each new ability's {@code ability_id}, its vanilla weapon category, its dispatch trigger,
 * PvE-only-ness, and roster-wide id uniqueness — so a refactor can't silently drift an ability onto the wrong weapon
 * or trigger (which would break dispatch or vanilla-behaviour suppression). Constructing an ability + reading its
 * metadata touches no Bukkit runtime (mirrors {@link AbilityModelTest}); the {@code ItemKeys}-ctor projectile
 * abilities are built with a null keys (unused for metadata).
 */
class R5AbilityRosterTest {

    private record Spec(Ability ability, VanillaWeaponCategory category, Ability.Trigger trigger) {}

    /** Every R5 ability with its intended weapon category + dispatch trigger (the wiring the dispatchers rely on). */
    private static List<Spec> roster() {
        return List.of(
                // SWORD (RIGHT_CLICK)
                new Spec(new SoulCleaveAbility(), VanillaWeaponCategory.SWORD, Ability.Trigger.RIGHT_CLICK),
                new Spec(new BladeRushAbility(), VanillaWeaponCategory.SWORD, Ability.Trigger.RIGHT_CLICK),
                // BOW (full draw)
                new Spec(new DeadeyeAbility(null), VanillaWeaponCategory.BOW, Ability.Trigger.BOW_FULL_DRAW),
                new Spec(new VenomShotAbility(null), VanillaWeaponCategory.BOW, Ability.Trigger.BOW_FULL_DRAW),
                new Spec(new VenomVolleyAbility(null), VanillaWeaponCategory.BOW, Ability.Trigger.BOW_FULL_DRAW),
                // CROSSBOW (new R5 trigger)
                new Spec(new ScatterboltAbility(null), VanillaWeaponCategory.CROSSBOW, Ability.Trigger.CROSSBOW_SHOOT),
                new Spec(new SiegeBoltAbility(null), VanillaWeaponCategory.CROSSBOW, Ability.Trigger.CROSSBOW_SHOOT),
                // TRIDENT (sneak-melee — normal right-click still throws)
                new Spec(new SkewerAbility(), VanillaWeaponCategory.TRIDENT, Ability.Trigger.SNEAK_RIGHT_CLICK),
                new Spec(new TidalSurgeAbility(), VanillaWeaponCategory.TRIDENT, Ability.Trigger.SNEAK_RIGHT_CLICK),
                // SHIELD (sneak-activated — normal right-click still blocks)
                new Spec(new BulwarkAbility(), VanillaWeaponCategory.SHIELD, Ability.Trigger.SNEAK_RIGHT_CLICK),
                new Spec(new ShieldBashAbility(), VanillaWeaponCategory.SHIELD, Ability.Trigger.SNEAK_RIGHT_CLICK),
                // SPEAR
                new Spec(new ImpalerAbility(), VanillaWeaponCategory.SPEAR, Ability.Trigger.RIGHT_CLICK),
                new Spec(new WhirlGlaiveAbility(), VanillaWeaponCategory.SPEAR, Ability.Trigger.SNEAK_RIGHT_CLICK),
                new Spec(new SpearfallAbility(), VanillaWeaponCategory.SPEAR, Ability.Trigger.RIGHT_CLICK),
                // AXE
                new Spec(new ArmorShredAbility(), VanillaWeaponCategory.AXE, Ability.Trigger.RIGHT_CLICK),
                new Spec(new WhirlwindAbility(), VanillaWeaponCategory.AXE, Ability.Trigger.SNEAK_RIGHT_CLICK),
                // MACE (on smash)
                new Spec(new TauntAbility(), VanillaWeaponCategory.MACE, Ability.Trigger.MACE_SMASH),
                new Spec(new EmberWardAbility(), VanillaWeaponCategory.MACE, Ability.Trigger.MACE_SMASH));
    }

    @Test
    void everyR5AbilityDeclaresItsCategoryTriggerAndIsPveOnly() {
        for (Spec s : roster()) {
            String id = s.ability().id();
            assertTrue(s.ability().categories().contains(s.category()),
                    id + " must accept the " + s.category() + " category");
            assertEquals(1, s.ability().categories().size(),
                    id + " should target exactly one vanilla category");
            assertEquals(s.trigger(), s.ability().trigger(), id + " must use the " + s.trigger() + " trigger");
            assertTrue(s.ability().pveOnly(), id + " must be PvE-only (spine §5)");
            assertFalse(id.isBlank(), "ability id must not be blank");
        }
    }

    @Test
    void allR5AbilityIdsAreUnique() {
        Set<String> seen = new HashSet<>();
        for (Spec s : roster()) {
            assertTrue(seen.add(s.ability().id()), "duplicate R5 ability id: " + s.ability().id());
        }
        assertEquals(18, seen.size(), "R5 adds 18 new Tome abilities across all 8 weapon families");
    }

    @Test
    void crossbowUsesTheNewDedicatedTrigger() {
        // The one genuinely new dispatch path in R5 — guard it explicitly.
        assertEquals(Ability.Trigger.CROSSBOW_SHOOT, new ScatterboltAbility(null).trigger());
        assertEquals(Ability.Trigger.CROSSBOW_SHOOT, new SiegeBoltAbility(null).trigger());
    }
}
