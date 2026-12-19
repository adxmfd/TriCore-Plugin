package com.tricore.dungeon.mob;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the dungeon mob catalog ({@code dungeon-combat} spec Part 2, same-day Phase 4): all five
 * ten-mob family rosters, spec base HP, class + ability + armour assignments, and the id lookup. No Bukkit spawning —
 * only the catalog data (the {@code EntityType} constants load as a plain enum, no server needed).
 */
class DungeonMobTypeTest {

    @Test
    void everyFamilyHasExactlyTenAuthoredMobsAndFiftyTotal() {
        for (MobFamily fam : MobFamily.values()) {
            assertEquals(10, DungeonMobType.roster(fam).size(), fam + " roster size");
        }
        assertEquals(50, DungeonMobType.all().size());
    }

    @Test
    void baseHpMatchesSpec() {
        assertEquals(65, DungeonMobType.CRYPT_WALKER.baseHp(), 1e-9);
        assertEquals(55, DungeonMobType.BONE_ARCHER.baseHp(), 1e-9);
        assertEquals(110, DungeonMobType.GRAVEGUARD.baseHp(), 1e-9);
        assertEquals(85, DungeonMobType.CRYPT_REAVER.baseHp(), 1e-9);
        assertEquals(70, DungeonMobType.SOUL_WRAITH.baseHp(), 1e-9);
        assertEquals(90, DungeonMobType.PLAGUEBEARER.baseHp(), 1e-9);
        assertEquals(80, DungeonMobType.CRYPT_PRIEST.baseHp(), 1e-9);
        assertEquals(160, DungeonMobType.BONE_BRUTE.baseHp(), 1e-9);
        assertTrue(DungeonMobType.ELITE_GRAVEGUARD.baseHp() >= 220 && DungeonMobType.ELITE_GRAVEGUARD.baseHp() <= 300);
        assertTrue(DungeonMobType.CRYPT_MINIBOSS.baseHp() >= 400 && DungeonMobType.CRYPT_MINIBOSS.baseHp() <= 650);
    }

    @Test
    void classesAssignedCorrectly_exactlyOneEliteAndOneMiniboss() {
        assertEquals(MobClass.NORMAL, DungeonMobType.CRYPT_WALKER.mobClass());
        assertEquals(MobClass.ELITE, DungeonMobType.ELITE_GRAVEGUARD.mobClass());
        assertTrue(DungeonMobType.ELITE_GRAVEGUARD.isElite());
        assertEquals(MobClass.MINIBOSS, DungeonMobType.CRYPT_MINIBOSS.mobClass());
        assertTrue(DungeonMobType.CRYPT_MINIBOSS.isMiniboss());
        assertEquals(5, DungeonMobType.all().stream().filter(DungeonMobType::isElite).count());     // one per family
        assertEquals(5, DungeonMobType.all().stream().filter(DungeonMobType::isMiniboss).count());  // one per family
    }

    @Test
    void abilitiesAssignedAndAllHavePositiveCooldowns() {
        assertEquals(MobAbility.NONE, DungeonMobType.CRYPT_WALKER.ability());
        assertEquals(MobAbility.NONE, DungeonMobType.GRAVEGUARD.ability());
        assertEquals(MobAbility.CURSED_ARROW, DungeonMobType.BONE_ARCHER.ability());
        assertEquals(MobAbility.LUNGE, DungeonMobType.CRYPT_REAVER.ability());
        assertEquals(MobAbility.BLINK, DungeonMobType.SOUL_WRAITH.ability());
        assertEquals(MobAbility.PLAGUE_ZONE, DungeonMobType.PLAGUEBEARER.ability());
        assertEquals(MobAbility.MEND, DungeonMobType.CRYPT_PRIEST.ability());
        assertEquals(MobAbility.BRUTE_SLAM, DungeonMobType.BONE_BRUTE.ability());
        assertEquals(MobAbility.GUARD_SLAM, DungeonMobType.ELITE_GRAVEGUARD.ability());
        assertEquals(MobAbility.MINIBOSS_KIT, DungeonMobType.CRYPT_MINIBOSS.ability());
        assertEquals(0, MobAbility.NONE.cooldownTicks());
        for (DungeonMobType t : DungeonMobType.all()) {
            if (t.ability() != MobAbility.NONE) {
                assertTrue(t.ability().cooldownTicks() > 0, t.id() + " ability needs a positive cooldown");
            }
        }
    }

    @Test
    void armouredMobsWearVisiblePlate() {
        assertEquals(MobArmorKit.IRON_PARTIAL, DungeonMobType.GRAVEGUARD.armorKit());
        assertEquals(MobArmorKit.IRON_FULL, DungeonMobType.ELITE_GRAVEGUARD.armorKit());
        assertEquals(MobArmorKit.NONE, DungeonMobType.CRYPT_WALKER.armorKit());
    }

    @Test
    void knockbackResistWithinUnitRangeAndBruteIsSturdiest() {
        for (DungeonMobType t : DungeonMobType.all()) {
            assertTrue(t.knockbackResist() >= 0 && t.knockbackResist() <= 1, t.id());
            assertTrue(t.speedMult() > 0, t.id());
            assertTrue(t.baseDamage() >= 0, t.id());
        }
        assertTrue(DungeonMobType.BONE_BRUTE.knockbackResist() > DungeonMobType.CRYPT_WALKER.knockbackResist());
        assertTrue(DungeonMobType.CRYPT_REAVER.speedMult() > 1.0);       // fast
        assertTrue(DungeonMobType.BONE_BRUTE.speedMult() < 1.0);         // slow
    }

    @Test
    void byIdIsCaseInsensitiveAndRejectsUnknown() {
        assertEquals(DungeonMobType.BONE_BRUTE, DungeonMobType.byId("bone_brute"));
        assertEquals(DungeonMobType.BONE_BRUTE, DungeonMobType.byId("BONE_BRUTE"));
        assertNull(DungeonMobType.byId("nope"));
        assertNull(DungeonMobType.byId(null));
    }

    @Test
    void eachMobBelongsToItsDeclaredFamilyAndRostersAreNonEmpty() {
        for (MobFamily fam : MobFamily.values()) {
            List<DungeonMobType> roster = DungeonMobType.roster(fam);
            assertFalse(roster.isEmpty(), fam + " roster must be authored (no production Crypt fallback)");
            for (DungeonMobType t : roster) assertEquals(fam, t.family(), t.id());
        }
    }

    @Test
    void everyFamilyRosterHasOneEliteOneMinibossAndAnArcher() {
        for (MobFamily fam : MobFamily.values()) {
            List<DungeonMobType> r = DungeonMobType.roster(fam);
            assertEquals(1, r.stream().filter(DungeonMobType::isElite).count(), fam + " exactly one elite");
            assertEquals(1, r.stream().filter(DungeonMobType::isMiniboss).count(), fam + " exactly one miniboss");
            assertTrue(r.stream().anyMatch(t -> t.ability() == MobAbility.CURSED_ARROW), fam + " has a ranged archer");
        }
    }

    @Test
    void idsAreGloballyUnique() {
        long distinct = DungeonMobType.all().stream().map(DungeonMobType::id).distinct().count();
        assertEquals(DungeonMobType.all().size(), distinct, "every mob id must be unique across families");
    }

    @Test
    void eachDungeonResolvesToItsOwnFamily_noProductionCryptFallback() {
        assertEquals(MobFamily.CRYPT, MobFamily.forDungeon("crypt"));
        assertEquals(MobFamily.MINES, MobFamily.forDungeon("mines"));
        assertEquals(MobFamily.BASTION, MobFamily.forDungeon("bastion"));
        assertEquals(MobFamily.CATACOMBS, MobFamily.forDungeon("catacombs"));
        assertEquals(MobFamily.VAULT, MobFamily.forDungeon("vault"));
        assertEquals(MobFamily.CRYPT, MobFamily.forDungeon("nonsense")); // defensive default for a garbage id only
        assertEquals(MobFamily.CRYPT, MobFamily.forDungeon(null));
    }
}
