package com.tricore.rpg.ability;

import com.tricore.rpg.ability.abilities.ForgeWardAbility;
import com.tricore.rpg.ability.abilities.HomingVenomAbility;
import com.tricore.rpg.ability.abilities.SoulHarvestAbility;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the three R5 <b>martial Boss Unique</b> baked abilities (metadata only — {@code run()} is
 * server-side and is the in-game acceptance check). A Boss Unique is a custom weapon carrying a baked {@code ability_id}
 * (not a Tome); it dispatches through the existing listeners, so its category + trigger must be correct. PvE-only is
 * mandatory (spine §5). (The Summoning Ring's Soul Guard is a Vex/entity subsystem — verified in-game, not here.)
 */
class BossUniqueAbilityTest {

    @Test
    void martialBossUniquesDeclareCorrectCategoryTriggerAndArePveOnly() {
        Ability soulHarvest = new SoulHarvestAbility();
        assertEquals("soul_harvest", soulHarvest.id());
        assertTrue(soulHarvest.categories().contains(VanillaWeaponCategory.SWORD));
        assertEquals(Ability.Trigger.RIGHT_CLICK, soulHarvest.trigger());
        assertTrue(soulHarvest.pveOnly());

        Ability homingVenom = new HomingVenomAbility(null); // keys unused for metadata
        assertEquals("homing_venom", homingVenom.id());
        assertTrue(homingVenom.categories().contains(VanillaWeaponCategory.BOW));
        assertEquals(Ability.Trigger.BOW_FULL_DRAW, homingVenom.trigger());
        assertTrue(homingVenom.pveOnly());

        Ability forgeWard = new ForgeWardAbility();
        assertEquals("forge_ward", forgeWard.id());
        assertTrue(forgeWard.categories().contains(VanillaWeaponCategory.SHIELD));
        assertEquals(Ability.Trigger.SNEAK_RIGHT_CLICK, forgeWard.trigger());
        assertTrue(forgeWard.pveOnly());
    }
}
