package com.tricore.rpg.ability;

import com.tricore.rpg.ability.abilities.CleaveAbility;
import com.tricore.rpg.ability.abilities.GroundSlamAbility;
import com.tricore.rpg.ability.abilities.SunderAbility;
import com.tricore.rpg.ability.abilities.VolleyAbility;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic tests for the ability-keyed model (metadata + registry only — {@code run()} needs a server and is an
 * in-game check). Validates the redesigned dispatch key: abilities resolve by {@code ability_id} and declare a
 * vanilla category + trigger, incl. a non-sword (BOW) path.
 */
class AbilityModelTest {

    @Test
    void registryRegistersAndResolvesById() {
        AbilityRegistry r = new AbilityRegistry();
        r.register(new SunderAbility());
        r.register(new VolleyAbility(null)); // keys unused for metadata
        assertNotNull(r.get("sunder"));
        assertNotNull(r.get("volley"));
        assertNull(r.get("nope"));
        assertEquals(2, r.size());
    }

    @Test
    void swordAbilitiesDeclareSwordAndTheRightTrigger() {
        SunderAbility sunder = new SunderAbility();
        assertEquals("sunder", sunder.id());
        assertTrue(sunder.categories().contains(VanillaWeaponCategory.SWORD));
        assertEquals(Ability.Trigger.RIGHT_CLICK, sunder.trigger());

        assertEquals(Ability.Trigger.RIGHT_CLICK, new CleaveAbility().trigger());

        GroundSlamAbility slam = new GroundSlamAbility();
        assertEquals(Ability.Trigger.SNEAK_RIGHT_CLICK, slam.trigger());
        assertTrue(slam.categories().contains(VanillaWeaponCategory.SWORD));
        assertTrue(slam.categories().contains(VanillaWeaponCategory.AXE));
    }

    @Test
    void bowAbilityValidatesTheNonSwordDispatchPath() {
        VolleyAbility volley = new VolleyAbility(null);
        assertEquals("volley", volley.id());
        assertEquals(Ability.Trigger.BOW_FULL_DRAW, volley.trigger());
        assertTrue(volley.categories().contains(VanillaWeaponCategory.BOW));
        assertTrue(volley.categories().stream().noneMatch(c -> c == VanillaWeaponCategory.SWORD),
                "a bow tome must not attach to swords");
    }

    @Test
    void abilitiesArePveOnlyByDefault() {
        assertTrue(new SunderAbility().pveOnly());
        assertTrue(new CleaveAbility().pveOnly());
        assertTrue(new GroundSlamAbility().pveOnly());
        assertTrue(new VolleyAbility(null).pveOnly());
    }
}
