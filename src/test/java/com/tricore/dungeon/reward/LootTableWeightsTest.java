package com.tricore.dungeon.reward;

import com.tricore.rpg.socket.RuneFamily;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the R8 {@link LootTable} <b>weighted category table</b> ({@code dungeons-design.md}
 * Milestone D). The roller itself needs a live {@code JavaPlugin} (for {@code getConfig()}) and a populated
 * {@code CustomItemRegistry} to mint ids, so {@link LootTable#roll} and the private {@code weightOf}/pool helpers are
 * an in-game check (no MockBukkit). But the <b>canon weight table</b> — the per-category Normal/Mythic weight
 * endpoints, the {@code minOrder} hard-gates, and the dungeon→rune-family map — is static data reachable purely, and
 * <b>that shape is the balance contract</b>: it must shift the mix toward the better categories as difficulty climbs.
 *
 * <p>The private {@code LootTable$Cat} enum has no public accessor (it is an implementation detail of the roller), so
 * this test reads its canon endpoints/gates via reflection and re-applies the documented interpolation
 * {@code weight(order) = max(0, low + (high - low) × order/4)} to lock the monotonic shift without a server.
 */
class LootTableWeightsTest {

    /** A category's canon endpoints + gate, read from the private {@code LootTable$Cat} enum. */
    private record Cat(String name, double low, double high, int minOrder) {
        double weightAt(int order) {
            double t = Math.max(0.0, Math.min(1.0, order / 4.0));
            return Math.max(0.0, low + (high - low) * t);
        }
        boolean eligibleAt(int order) {
            return order >= minOrder && weightAt(order) > 0.0;
        }
    }

    private static Map<String, Cat> cats() throws Exception {
        Class<?> catCls = Class.forName("com.tricore.dungeon.reward.LootTable$Cat");
        Field fLow = catCls.getDeclaredField("defLow");
        Field fHigh = catCls.getDeclaredField("defHigh");
        Field fMin = catCls.getDeclaredField("minOrder");
        fLow.setAccessible(true);
        fHigh.setAccessible(true);
        fMin.setAccessible(true);
        Map<String, Cat> out = new LinkedHashMap<>();
        for (Object c : catCls.getEnumConstants()) {
            String name = ((Enum<?>) c).name();
            out.put(name, new Cat(name, fLow.getDouble(c), fHigh.getDouble(c), fMin.getInt(c)));
        }
        return out;
    }

    /** The "quality" categories — those whose weight is meant to grow as difficulty climbs (the reward mix). */
    private static final Set<String> PREMIUM = Set.of(
            "PROG_FORGED", "PROG_TEMPERED", "PROG_MASTERWORK", "BOSS_MATERIAL",
            "TOME", "ENCHANT_UPGRADE", "STONE", "RUNE", "BOSS_UNIQUE");

    @Test
    void bulkShrinksAndQualityGrowsWithDifficulty() throws Exception {
        Map<String, Cat> cats = cats();
        // Common bulk material: its weight endpoint at Mythic is below Normal (the mix stops being mostly junk).
        Cat common = cats.get("COMMON");
        assertNotNull(common, "COMMON category must exist");
        assertTrue(common.high < common.low, "COMMON weight must shrink from Normal→Mythic");
        // Vanilla is the DOMINANT category (loot-philosophy: Minecraft loot first) and shrinks toward Mythic so
        // prestige grows — but it stays the single largest category at BOTH endpoints.
        Cat vanilla = cats.get("VANILLA");
        assertNotNull(vanilla, "VANILLA category must exist");
        assertTrue(vanilla.high < vanilla.low, "VANILLA weight must shrink from Normal→Mythic");
        for (int order : new int[]{0, 4}) {
            final int o = order;
            double max = cats.values().stream().filter(c -> c.eligibleAt(o)).mapToDouble(c -> c.weightAt(o)).max().orElse(0);
            assertEquals(max, vanilla.weightAt(order), 1e-9, "VANILLA must be the largest category at order " + order);
        }
        // Every quality category grows (or holds) toward Mythic; the upgrade/reward ones grow strictly.
        for (String key : PREMIUM) {
            Cat c = cats.get(key);
            assertNotNull(c, key + " category must exist");
            assertTrue(c.high > c.low, key + " weight must grow from Normal→Mythic (better mix at higher difficulty)");
        }
    }

    @Test
    void commonShareStrictlyDecreasesUpTheLadder() throws Exception {
        Map<String, Cat> cats = cats();
        double prevShare = Double.POSITIVE_INFINITY;
        for (int order = 0; order <= 4; order++) {
            double total = 0;
            for (Cat c : cats.values()) {
                if (c.eligibleAt(order)) total += c.weightAt(order);
            }
            double commonShare = cats.get("COMMON").weightAt(order) / total;
            assertTrue(commonShare < prevShare,
                    "common's share of the loot mix must strictly fall each tier (order " + order + " = " + commonShare + ")");
            prevShare = commonShare;
        }
    }

    @Test
    void qualityWeightMassStrictlyGrowsUpTheLadder() throws Exception {
        Map<String, Cat> cats = cats();
        double prevMass = Double.NEGATIVE_INFINITY;
        for (int order = 0; order <= 4; order++) {
            double mass = 0;
            for (String key : PREMIUM) {
                Cat c = cats.get(key);
                if (c.eligibleAt(order)) mass += c.weightAt(order);
            }
            assertTrue(mass > prevMass, "quality weight mass must climb each tier (order " + order + " = " + mass + ")");
            prevMass = mass;
        }
    }

    @Test
    void interpolationHitsTheCanonEndpointsAndMidpoint() throws Exception {
        // Locks the documented interpolation: weight(Normal)=low, weight(Mythic)=high, weight(Nightmare)=midpoint.
        for (Cat c : cats().values()) {
            assertEquals(c.low, c.weightAt(0), 1e-9, c.name() + " at Normal must equal its low endpoint");
            assertEquals(c.high, c.weightAt(4), 1e-9, c.name() + " at Mythic must equal its high endpoint");
            assertEquals((c.low + c.high) / 2.0, c.weightAt(2), 1e-9, c.name() + " at Nightmare is the midpoint");
        }
    }

    @Test
    void hardGatesExcludeCategoriesBelowTheirMinimumDifficulty() throws Exception {
        Map<String, Cat> cats = cats();
        // Canon gates: post-Netherite Tempered = Nightmare+, Masterwork = Torment+, Boss Unique = Nightmare+.
        assertEquals(2, cats.get("PROG_TEMPERED").minOrder, "Tempered tier materials gate to Nightmare+ (order 2)");
        assertEquals(3, cats.get("PROG_MASTERWORK").minOrder, "Masterwork tier materials gate to Torment+ (order 3)");
        assertEquals(2, cats.get("BOSS_UNIQUE").minOrder, "Boss Uniques gate to Nightmare+ (order 2)");

        // Below the gate they are ineligible (produce nothing); at/above the gate they are eligible.
        for (int order = 0; order <= 1; order++) { // Normal, Veteran
            assertTrue(!cats.get("PROG_TEMPERED").eligibleAt(order), "Tempered excluded below Nightmare");
            assertTrue(!cats.get("PROG_MASTERWORK").eligibleAt(order), "Masterwork excluded below Torment");
            assertTrue(!cats.get("BOSS_UNIQUE").eligibleAt(order), "Boss Unique excluded below Nightmare");
        }
        assertTrue(cats.get("PROG_TEMPERED").eligibleAt(2), "Tempered available at Nightmare");
        assertTrue(!cats.get("PROG_MASTERWORK").eligibleAt(2), "Masterwork still excluded at Nightmare");
        assertTrue(cats.get("PROG_MASTERWORK").eligibleAt(3), "Masterwork available at Torment");
        assertTrue(cats.get("BOSS_UNIQUE").eligibleAt(2), "Boss Unique available at Nightmare");
    }

    @Test
    @SuppressWarnings("unchecked")
    void dungeonToRuneFamilyMapCoversAllFiveFamiliesDistinctly() throws Exception {
        Field ff = LootTable.class.getDeclaredField("FAMILY");
        ff.setAccessible(true);
        Map<String, RuneFamily> family = (Map<String, RuneFamily>) ff.get(null);
        assertEquals(RuneFamily.CRYPT, family.get("crypt"));
        assertEquals(RuneFamily.MINES, family.get("mines"));
        assertEquals(RuneFamily.BASTION, family.get("bastion"));
        assertEquals(RuneFamily.SCULK, family.get("catacombs"));
        assertEquals(RuneFamily.END_VAULT, family.get("vault"));
        // Each of the five dungeons favours a distinct rune family (the foundation of the in-game 4× family favouring).
        assertEquals(5, family.size(), "one family per canon dungeon");
        assertEquals(5, new HashSet<>(family.values()).size(), "all five rune families are distinct");
        assertEquals(RuneFamily.values().length, new HashSet<>(family.values()).size(),
                "every rune family is claimed by exactly one dungeon");
    }

    @Test
    @SuppressWarnings("unchecked")
    void bossUniquePoolsAreScopedToTheirDungeon() throws Exception {
        Field bf = LootTable.class.getDeclaredField("BOSS_UNIQUES");
        bf.setAccessible(true);
        Map<String, List<String>> uniques = (Map<String, List<String>>) bf.get(null);
        assertTrue(uniques.get("crypt").contains("bossunique_gravekeeper"));
        assertTrue(uniques.get("crypt").contains("bossunique_summoning_ring"), "the summoning ring is a Crypt secret");
        assertEquals(List.of("bossunique_broodmother"), uniques.get("mines"));
        assertEquals(List.of("bossunique_emberwarden"), uniques.get("bastion"));
        // All five dungeons now scope their own boss-unique pool (the two caster uniques are filtered out until built).
        assertEquals(List.of("bossunique_hollow"), uniques.get("catacombs"));
        assertEquals(List.of("bossunique_voidkeeper"), uniques.get("vault"));
        // Each pool contains only its own dungeon's uniques (no cross-leak).
        assertTrue(uniques.get("mines").stream().noneMatch(id -> id.contains("gravekeeper")), "pools are dungeon-scoped");
    }
}
