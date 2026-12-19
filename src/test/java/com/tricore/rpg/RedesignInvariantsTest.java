package com.tricore.rpg;

import com.tricore.item.stat.ItemStat;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the redesign's hard "no going back" invariants (REDESIGN §R2.6 §1/§13): no item rarity system and no
 * generic RPG stats (Strength / Crit Chance / Crit Damage / Defense-as-a-stat / gear score) may creep back in as
 * the Weapon Style / Tome systems grow. A compile-time + reflective tripwire.
 */
class RedesignInvariantsTest {

    @Test
    void itemStatHasNoGenericRpgStats() {
        Set<String> names = Arrays.stream(ItemStat.values()).map(Enum::name).collect(Collectors.toSet());
        for (String forbidden : List.of("STRENGTH", "CRIT_CHANCE", "CRIT_DAMAGE", "DEFENSE", "TOUGHNESS",
                "GEAR_SCORE", "DUNGEON_POWER", "INTELLIGENCE")) {
            assertFalse(names.contains(forbidden), "removed RPG stat must not return: " + forbidden);
        }
        // Only Damage + vanilla-mapped attributes survive.
        assertTrue(names.contains("DAMAGE"));
        assertTrue(names.containsAll(Set.of("DAMAGE", "ATTACK_SPEED", "HEALTH", "ARMOR", "ARMOR_TOUGHNESS")));
        assertTrue(names.size() == 5, "ItemStat must stay trimmed to Damage + 4 vanilla attributes");
    }

    @Test
    void theRaritySystemStaysDeleted() {
        assertThrows(ClassNotFoundException.class,
                () -> Class.forName("com.tricore.item.ItemRarity"),
                "the ItemRarity type must remain removed");
    }
}
