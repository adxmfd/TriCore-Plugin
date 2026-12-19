package com.tricore.item.stat;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Unit tests for {@link ItemStat} post-redesign: trimmed to Damage + vanilla-mapped attributes; the generic RPG
 * stats (Strength/Crit Chance/Crit Damage/Defense) are removed; all remaining stats are flat (no percent).
 */
class ItemStatTest {

    @Test
    void flatStatsFormatWithASignedInteger() {
        assertEquals("+7", ItemStat.DAMAGE.formatValue(7));
        assertEquals("+0", ItemStat.DAMAGE.formatValue(0));
        assertEquals("+5", ItemStat.HEALTH.formatValue(5));
    }

    @Test
    void keepsOneDecimalWhenNeeded() {
        assertEquals("+7.5", ItemStat.DAMAGE.formatValue(7.5));
        assertEquals("+1.6", ItemStat.ATTACK_SPEED.formatValue(1.6));
    }

    @Test
    void negativeValuesUseAMinus() {
        assertEquals("-2", ItemStat.DAMAGE.formatValue(-2));
    }

    @Test
    void everyRemainingStatIsFlatNotPercent() {
        for (ItemStat s : ItemStat.values()) {
            assertFalse(s.percent(), s + " should be a flat, Minecraft-scale value (no percent stats remain)");
        }
    }

    @Test
    void removedRpgStatsNoLongerExist() {
        var names = Arrays.stream(ItemStat.values()).map(Enum::name).toList();
        for (String removed : java.util.List.of("STRENGTH", "CRIT_CHANCE", "CRIT_DAMAGE", "DEFENSE")) {
            assertFalse(names.contains(removed), removed + " must be removed from ItemStat");
        }
    }
}
