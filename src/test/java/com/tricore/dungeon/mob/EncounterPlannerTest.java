package com.tricore.dungeon.mob;

import com.tricore.dungeon.def.DifficultyRegistry;
import com.tricore.dungeon.def.RoomType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for {@link EncounterPlanner} ({@code dungeon-combat} spec Part 3/6/10): combat-room size band,
 * composition richness, difficulty/party scaling, the hard population cap, and the elite/miniboss room rules.
 */
class EncounterPlannerTest {

    private final DifficultyRegistry reg = DifficultyRegistry.defaults();
    private final PartyScaling party = PartyScaling.defaults();
    private static final int CAP = 12;

    private List<DungeonMobType> plan(RoomType type, String diff, int size) {
        return EncounterPlanner.plan(MobFamily.CRYPT, type, reg.get(diff), size, party, CAP, 42L);
    }

    @Test
    void normalCombatRoomIsSevenToTenMobs() {
        List<DungeonMobType> c = plan(RoomType.COMBAT, "normal", 1);
        assertTrue(c.size() >= 7 && c.size() <= 10, "combat size was " + c.size());
    }

    @Test
    void combatRoomHasRangedAndFrontline() {
        List<DungeonMobType> c = plan(RoomType.COMBAT, "normal", 1);
        assertTrue(c.contains(DungeonMobType.BONE_ARCHER), "ranged pressure present");
        assertTrue(c.contains(DungeonMobType.CRYPT_WALKER), "frontline present");
    }

    @Test
    void higherDifficultyBringsSupportOrSpecialists() {
        List<DungeonMobType> c = plan(RoomType.COMBAT, "nightmare", 1);
        boolean hasSupportOrSpecialist = c.stream().anyMatch(t ->
                t == DungeonMobType.CRYPT_PRIEST || t == DungeonMobType.CRYPT_REAVER
                        || t == DungeonMobType.SOUL_WRAITH || t == DungeonMobType.PLAGUEBEARER
                        || t == DungeonMobType.BONE_BRUTE);
        assertTrue(hasSupportOrSpecialist, "nightmare+ combat rooms field a support/specialist");
    }

    @Test
    void partySizeIncreasesEncounterCount() {
        int solo = plan(RoomType.COMBAT, "normal", 1).size();
        int five = plan(RoomType.COMBAT, "normal", 5).size();
        assertTrue(five > solo, "5p (" + five + ") should exceed solo (" + solo + ")");
    }

    @Test
    void populationNeverExceedsCapAcrossAllDifficultiesAndPartySizes() {
        for (String d : DifficultyRegistry.ORDER) {
            for (int s = 1; s <= 5; s++) {
                assertTrue(plan(RoomType.COMBAT, d, s).size() <= CAP, "combat " + d + " " + s);
                assertTrue(plan(RoomType.ELITE, d, s).size() <= CAP, "elite " + d + " " + s);
                assertTrue(plan(RoomType.RARE, d, s).size() <= CAP, "rare " + d + " " + s);
                assertTrue(plan(RoomType.OBJECTIVE, d, s).size() <= CAP, "objective " + d + " " + s);
            }
        }
    }

    @Test
    void aTightCapIsHonoured() {
        List<DungeonMobType> c = EncounterPlanner.plan(MobFamily.CRYPT, RoomType.COMBAT, reg.get("mythic"), 5, party, 5, 1L);
        assertTrue(c.size() <= 5, "tight cap respected, was " + c.size());
    }

    @Test
    void eliteRoomHasExactlyOneElite() {
        List<DungeonMobType> c = plan(RoomType.ELITE, "veteran", 3);
        assertEquals(1, c.stream().filter(DungeonMobType::isElite).count());
        assertTrue(c.size() >= 6, "5-7 supporting + 1 elite, was " + c.size());
        assertEquals(0, c.stream().filter(DungeonMobType::isMiniboss).count());
    }

    @Test
    void rareRoomHasExactlyOneMiniboss() {
        List<DungeonMobType> c = plan(RoomType.RARE, "nightmare", 2);
        assertEquals(1, c.stream().filter(DungeonMobType::isMiniboss).count());
    }

    @Test
    void normalCombatNeverSpawnsAMiniboss() {
        for (int s = 1; s <= 5; s++) {
            assertEquals(0, plan(RoomType.COMBAT, "normal", s).stream().filter(DungeonMobType::isMiniboss).count());
        }
    }

    @Test
    void nonCombatRoomsAreEmpty() {
        for (RoomType t : new RoomType[]{RoomType.ENTRANCE, RoomType.PUZZLE, RoomType.TREASURE,
                RoomType.REST, RoomType.SECRET, RoomType.BOSS}) {
            assertTrue(plan(t, "mythic", 5).isEmpty(), t.id() + " should spawn no encounter");
        }
    }

    @Test
    void compositionIsDeterministicBySeed() {
        List<DungeonMobType> a = EncounterPlanner.plan(MobFamily.CRYPT, RoomType.COMBAT, reg.get("mythic"), 4, party, CAP, 777L);
        List<DungeonMobType> b = EncounterPlanner.plan(MobFamily.CRYPT, RoomType.COMBAT, reg.get("mythic"), 4, party, CAP, 777L);
        assertEquals(a, b);
    }

    @Test
    void everyFamilyComposesAValidCombatRoomFromItsOwnMobs() {
        for (MobFamily fam : MobFamily.values()) {
            List<DungeonMobType> c = EncounterPlanner.plan(fam, RoomType.COMBAT, reg.get("normal"), 1, party, CAP, 99L);
            assertTrue(c.size() >= 7 && c.size() <= 10, fam + " combat size " + c.size());
            for (DungeonMobType t : c) assertEquals(fam, t.family(), fam + " combat room drew a foreign mob " + t.id());
            assertTrue(c.stream().anyMatch(t -> t.ability() == MobAbility.CURSED_ARROW), fam + " ranged present");
        }
    }

    @Test
    void everyFamilyEliteAndRareRoomsUseTheirOwnPromotedMob() {
        for (MobFamily fam : MobFamily.values()) {
            List<DungeonMobType> elite = EncounterPlanner.plan(fam, RoomType.ELITE, reg.get("veteran"), 3, party, CAP, 5L);
            assertEquals(1, elite.stream().filter(DungeonMobType::isElite).count(), fam + " one elite");
            for (DungeonMobType t : elite) assertEquals(fam, t.family(), t.id());
            List<DungeonMobType> rare = EncounterPlanner.plan(fam, RoomType.RARE, reg.get("nightmare"), 2, party, CAP, 7L);
            assertEquals(1, rare.stream().filter(DungeonMobType::isMiniboss).count(), fam + " one miniboss");
            for (DungeonMobType t : rare) assertEquals(fam, t.family(), t.id());
        }
    }

    @Test
    void difficultyAndSpecialistHelpersMatchSpec() {
        assertEquals(0, EncounterPlanner.combatDifficultyBonus(0));
        assertEquals(0, EncounterPlanner.combatDifficultyBonus(1));
        assertEquals(1, EncounterPlanner.combatDifficultyBonus(2));
        assertEquals(1, EncounterPlanner.combatDifficultyBonus(3));
        assertEquals(2, EncounterPlanner.combatDifficultyBonus(4));
        assertEquals(0, EncounterPlanner.specialistCount(0));
        assertEquals(3, EncounterPlanner.specialistCount(4));
    }
}
