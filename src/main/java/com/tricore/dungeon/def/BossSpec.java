package com.tricore.dungeon.def;

import org.jetbrains.annotations.Nullable;

/**
 * A dungeon boss's identity + reward wiring ({@code canon/dungeons.md} §"Boss-reward id conventions"). HP is the
 * per-participant-scaled model {@code bossHP = baseSoloHp × difficultyMult × (1 + (p-1) × perParticipant)}
 * ({@link DifficultyDef#bossHp}); {@code baseSoloHp=350}, {@code perParticipant=0.5} are the canon anchors. The
 * boss-unique + signature-tome ids are the P6 reward payloads (already registered from R5); the actual boss
 * mechanics are a {@code DungeonBoss} subclass authored in P5.
 *
 * @param id             the boss id (e.g. {@code crypt_gravekeeper})
 * @param displayName    thematic display name (e.g. "The Gravekeeper")
 * @param baseSoloHp     solo-Normal base HP (canon 350)
 * @param perParticipant per-extra-member HP fraction (canon 0.5)
 * @param bossUniqueId   the BOSS-UNIQUE trophy drop id (e.g. {@code bossunique_gravekeeper}), or null
 * @param signatureTomeId the martial Signature Tome crafted from the boss heart/core (e.g. {@code tome_gravekeeper}), or null
 */
public record BossSpec(
        String id,
        String displayName,
        double baseSoloHp,
        double perParticipant,
        @Nullable String bossUniqueId,
        @Nullable String signatureTomeId) {

    /** Scaled HP for a run of {@code participants} at {@code difficulty}. */
    public double hp(DifficultyDef difficulty, int participants) {
        double mult = difficulty != null ? difficulty.hpMult() : 1.0;
        int p = Math.max(1, participants);
        return baseSoloHp * mult * (1.0 + (p - 1) * perParticipant);
    }
}
