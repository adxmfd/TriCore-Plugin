package com.tricore.dungeon.def;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for the canon difficulty ladder ({@code canon/dungeons.md} §3 / {@code spine.md} §3.8,
 * §6.1). Locks the five-tier table (the balance envelope downstream content must sit inside), the boss-HP formula
 * anchors (solo-normal ≈ 350, 5-player-mythic ≈ 2415), the shared-lives pool, and the per-dungeon attunement chain.
 */
class DifficultyRegistryTest {

    @Test
    void fiveTiersInFixedOrder() {
        DifficultyRegistry reg = DifficultyRegistry.defaults();
        assertEquals(java.util.List.of("normal", "veteran", "nightmare", "torment", "mythic"),
                reg.ordered().stream().map(DifficultyDef::id).toList());
    }

    @Test
    void sharedLivesMatchSpine() {
        DifficultyRegistry reg = DifficultyRegistry.defaults();
        assertEquals(5, reg.get("normal").lives());
        assertEquals(4, reg.get("veteran").lives());
        assertEquals(3, reg.get("nightmare").lives());
        assertEquals(2, reg.get("torment").lives());
        assertEquals(1, reg.get("mythic").lives());
    }

    @Test
    void hpAndDamageMultipliersMatchCanon() {
        DifficultyRegistry reg = DifficultyRegistry.defaults();
        // dungeon-combat spec Part 4 shipped defaults.
        assertEquals(1.00, reg.get("normal").hpMult(), 1e-9);
        assertEquals(1.25, reg.get("veteran").hpMult(), 1e-9);
        assertEquals(1.55, reg.get("nightmare").hpMult(), 1e-9);
        assertEquals(1.90, reg.get("torment").hpMult(), 1e-9);
        assertEquals(2.30, reg.get("mythic").hpMult(), 1e-9);
        assertEquals(1.00, reg.get("normal").damageMult(), 1e-9);
        assertEquals(1.15, reg.get("veteran").damageMult(), 1e-9);
        assertEquals(1.30, reg.get("nightmare").damageMult(), 1e-9);
        assertEquals(1.50, reg.get("torment").damageMult(), 1e-9);
        assertEquals(1.70, reg.get("mythic").damageMult(), 1e-9); // the mob-damage cap
    }

    @Test
    void bossHpFormulaHitsTheCanonAnchors() {
        DifficultyRegistry reg = DifficultyRegistry.defaults();
        // solo normal ≈ 350
        assertEquals(350.0, reg.get("normal").bossHp(350, 1), 1e-6);
        // 5-player normal ≈ 1050 (350 × 1 × (1 + 4×0.5))
        assertEquals(1050.0, reg.get("normal").bossHp(350, 5), 1e-6);
        // 5-player mythic (350 × 2.30 × 3) — the boss keeps its per-participant curve (spec Part 9), so lowering the
        // mythic mob HP mult to 2.30 lowers the boss anchor to ≈2415 (tankier via density, not pure sponge inflation).
        assertEquals(350 * 2.30 * 3, reg.get("mythic").bossHp(350, 5), 1e-6);
        // participants floored at 1
        assertEquals(reg.get("normal").bossHp(350, 1), reg.get("normal").bossHp(350, 0), 1e-9);
    }

    @Test
    void attunementChainWalksTheLadder() {
        DifficultyRegistry reg = DifficultyRegistry.defaults();
        assertTrue(reg.get("normal").requiresCompletionOf().isEmpty()); // always available
        assertEquals("normal", reg.get("veteran").requiresCompletionOf().orElseThrow());
        assertEquals("nightmare", reg.get("torment").requiresCompletionOf().orElseThrow());
        assertEquals("mythic", reg.next("torment").orElseThrow().id());
        assertTrue(reg.next("mythic").isEmpty());
        assertTrue(reg.get("mythic").isHardest());
        assertFalse(reg.get("normal").isHardest());
    }

    @Test
    void affixCountAndRestRoomsRampAsCanon() {
        DifficultyRegistry reg = DifficultyRegistry.defaults();
        assertEquals(0, reg.get("normal").affixCount());  // normal = no affixes
        assertEquals(4, reg.get("mythic").affixCount());
        assertEquals(0, reg.get("mythic").restRooms());   // rest rooms removed at mythic
        assertEquals(1, reg.get("normal").restRooms());
    }

    @Test
    void invalidIdsAreRejected() {
        DifficultyRegistry reg = DifficultyRegistry.defaults();
        assertFalse(reg.isValid("legendary"));
        assertFalse(reg.isValid(null));
        assertTrue(reg.isValid("NORMAL")); // case-insensitive
    }
}
