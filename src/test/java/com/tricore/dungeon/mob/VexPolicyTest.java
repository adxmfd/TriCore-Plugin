package com.tricore.dungeon.mob;

import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Enforces the Vex policy (2026-09-26): Vexes fly + phase through blocks, so they cannot be reliably contained in an
 * authored room — no ordinary dungeon roster mob may be a {@link EntityType#VEX}. If a future boss/special summon ever
 * retains a Vex it must be a fragile 10–15 HP disposable add. The two former Vex roster mobs (Crypt {@code soul_wraith},
 * Vault {@code vault_rift_stalker}) are now contained ground mobs that keep their teleport identity via the BLINK ability.
 */
class VexPolicyTest {

    @Test
    void noDungeonRosterMobIsAVex() {
        for (DungeonMobType t : DungeonMobType.all()) {
            assertNotEquals(EntityType.VEX, t.entity(),
                    t.id() + " must not be a Vex — Vexes fly/phase and can't be room-contained (Vex policy)");
        }
    }

    @Test
    void anyRetainedVexIsAFragileLowHpAdd() {
        // Vacuously true today (no roster Vex); the guard fires the moment a Vex is (re)introduced.
        for (DungeonMobType t : DungeonMobType.all()) {
            if (t.entity() == EntityType.VEX) {
                assertTrue(t.baseHp() >= 10 && t.baseHp() <= 15,
                        t.id() + " Vex HP must be 10..15 (fragile disposable add), was " + t.baseHp());
            }
        }
    }

    @Test
    void formerVexRosterMobsAreNowContainedMeleeGroundMobsThatStillBlink() {
        DungeonMobType soulWraith = DungeonMobType.byId("soul_wraith");
        DungeonMobType riftStalker = DungeonMobType.byId("vault_rift_stalker");
        assertNotNull(soulWraith);
        assertNotNull(riftStalker);
        // Both are naturally-MELEE undead (a plain SKELETON/STRAY would spawn with a default bow + ranged AI that fights
        // its own BLINK); WITHER_SKELETON defaults to a stone sword → melee, fully room-containable.
        assertEquals(EntityType.WITHER_SKELETON, soulWraith.entity(), "Soul Wraith is a contained melee undead now");
        assertEquals(EntityType.WITHER_SKELETON, riftStalker.entity(), "Rift Stalker is a contained melee undead now");
        assertEquals(MobAbility.BLINK, soulWraith.ability(), "keeps its teleport/disruptor identity");
        assertEquals(MobAbility.BLINK, riftStalker.ability(), "keeps its teleport/disruptor identity");
    }

    @Test
    void noBossBodyIsAVex() {
        for (String id : java.util.List.of("crypt", "mines", "bastion", "catacombs", "vault")) {
            com.tricore.dungeon.boss.BossBehavior b = com.tricore.dungeon.boss.BossBehaviors.forDungeon(id);
            assertNotNull(b, "boss behavior for " + id);
            assertNotEquals(EntityType.VEX, b.entityType(), id + " boss body must not be a Vex");
        }
    }
}
