package com.tricore.dungeon.mob;

import com.tricore.dungeon.def.DifficultyDef;
import com.tricore.dungeon.def.RoomType;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Composes a room's enemy pack ({@code dungeon-combat} spec Part 3/6/10) — the replacement for the old "3-4 weak mobs"
 * roster. A normal COMBAT room now fields ~7-10 authored enemies with a real composition (frontline + ranged + a
 * support/specialist), ELITE rooms add one authored {@link MobClass#ELITE}, and RARE rooms field a {@link
 * MobClass#MINIBOSS} with supporting mobs. Encounter size grows modestly with difficulty (composition complexity) and
 * party size (a small count bonus — never "20 entities"), always capped at {@code maxPerRoom}. Composition is
 * <b>deterministic by seed</b> so a run's rooms are stable and every case is unit-testable. Pure — no Bukkit.
 */
public final class EncounterPlanner {

    private EncounterPlanner() {}

    /** The lowest a COMBAT room ever fields (spec Part 3: "commonly around 7-10"). */
    public static final int COMBAT_MIN = 7;
    /** The most a COMBAT room fields regardless of party/difficulty (spec Part 6: avoid filling rooms with 20). */
    public static final int COMBAT_MAX = 12;

    /**
     * The mobs to spawn for one room. {@code seed} keeps a run's spawns deterministic (same layout → same packs).
     * Non-combat rooms return an empty list. Never exceeds {@code maxPerRoom} (a hard population cap).
     */
    public static List<DungeonMobType> plan(MobFamily family, RoomType type, DifficultyDef diff, int partySize,
                                            PartyScaling party, int maxPerRoom, long seed) {
        Roster r = Roster.of(family);
        int order = diff != null ? diff.order() : 0;
        int size = Math.max(1, partySize);
        int partyBonus = party != null ? party.countBonus(size) : 0;
        int cap = Math.max(1, maxPerRoom);
        Random rng = new Random(seed);
        List<DungeonMobType> out = new ArrayList<>();

        switch (type) {
            case COMBAT -> composeCombat(out, r, order, partyBonus, cap, rng);
            case ELITE -> composeElite(out, r, order, partyBonus, cap, rng);
            case RARE -> composeRare(out, r, order, partyBonus, cap, rng);
            case OBJECTIVE -> composeLight(out, r, 2 + (order >= 2 ? 1 : 0) + Math.min(1, partyBonus), cap, rng, false);
            case TRAVERSAL -> composeLight(out, r, 2 + (order >= 3 ? 1 : 0), cap, rng, true);
            default -> {
                // ENTRANCE / PUZZLE / TREASURE / REST / SECRET / BOSS spawn no encounter here.
            }
        }
        if (out.size() > cap) return new ArrayList<>(out.subList(0, cap));
        return out;
    }

    // ------------------------------------------------------------------ compositions

    /** A standard combat room: frontline walkers + ranged archers + an armoured anchor + difficulty specialists. */
    private static void composeCombat(List<DungeonMobType> out, Roster r, int order, int partyBonus, int cap,
                                      Random rng) {
        int total = clamp(COMBAT_MIN + combatDifficultyBonus(order) + partyBonus, COMBAT_MIN, Math.min(cap, COMBAT_MAX));

        int archers = 2;
        int graveguards = 1 + (order >= 2 ? 1 : 0);
        boolean priest = order >= 1 || rng.nextDouble() < 0.4;             // support presence (always veteran+)
        int specialists = specialistCount(order);
        boolean eliteInCombat = order >= 3 && rng.nextDouble() < (0.25 + (order - 3) * 0.15); // torment/mythic chance

        // Add in priority order (archers/graveguards kept first; specialists/elite trimmed first if over budget).
        for (int i = 0; i < archers; i++) out.add(r.ranged);
        for (int i = 0; i < graveguards; i++) out.add(r.armored);
        if (priest) out.add(r.support);
        for (int i = 0; i < specialists; i++) out.add(pickSpecialist(r, rng));
        if (eliteInCombat) out.add(r.elite);

        // Trim overflow from the end (elite → specialists first), then fill the frontline with walkers.
        while (out.size() > total) out.remove(out.size() - 1);
        while (out.size() < total) out.add(r.frontline);
    }

    /** An elite room: 5-7 supporting normals + exactly one authored elite. */
    private static void composeElite(List<DungeonMobType> out, Roster r, int order, int partyBonus, int cap,
                                     Random rng) {
        int support = clamp(5 + (order >= 2 ? 1 : 0) + Math.min(1, partyBonus), 5, 7);
        support = Math.min(support, Math.max(1, cap - 1)); // leave room for the elite under the cap
        out.add(r.ranged);
        if (support >= 4) out.add(r.armored);
        if (order >= 2) out.add(pickSpecialist(r, rng));
        while (out.size() < support) out.add(r.frontline);
        while (out.size() > support) out.remove(out.size() - 1); // trim overshoot so the elite is never capped out
        out.add(r.elite); // exactly one elite
    }

    /** A rare room: the designated {@link MobClass#MINIBOSS} encounter + supporting normals. */
    private static void composeRare(List<DungeonMobType> out, Roster r, int order, int partyBonus, int cap,
                                    Random rng) {
        int support = clamp(3 + (order >= 2 ? 1 : 0) + Math.min(1, partyBonus), 2, 5);
        support = Math.min(support, Math.max(1, cap - 1)); // leave room for the miniboss under the cap
        out.add(r.ranged);
        if (order >= 1) out.add(r.armored);
        while (out.size() < support) out.add(r.frontline);
        while (out.size() > support) out.remove(out.size() - 1); // trim overshoot so the miniboss is never capped out
        out.add(r.miniboss); // exactly one miniboss — the rare encounter
    }

    /** A light room (objective/traversal): a couple of enemies for pressure/ambush; {@code ambush} favours a reaver. */
    private static void composeLight(List<DungeonMobType> out, Roster r, int count, int cap, Random rng,
                                     boolean ambush) {
        int total = clamp(count, 0, Math.min(cap, 4));
        if (total <= 0) return;
        out.add(ambush ? r.specialists.get(0) : r.ranged); // reaver ambush, else an archer
        while (out.size() < total) out.add(r.frontline);
    }

    // ------------------------------------------------------------------ difficulty knobs

    /** Extra COMBAT mobs from difficulty (composition complexity): normal/veteran +0, nightmare/torment +1, mythic +2. */
    static int combatDifficultyBonus(int order) {
        if (order >= 4) return 2;
        if (order >= 2) return 1;
        return 0;
    }

    /** Non-walker specialists in a COMBAT room by difficulty: 0/1/2/2/3 (support/specialist presence grows). */
    static int specialistCount(int order) {
        return switch (order) {
            case 0 -> 0;
            case 1 -> 1;
            case 2, 3 -> 2;
            default -> 3;
        };
    }

    private static DungeonMobType pickSpecialist(Roster r, Random rng) {
        return r.specialists.get(rng.nextInt(r.specialists.size()));
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ------------------------------------------------------------------ per-family role bindings

    /**
     * Resolves a family's roster into the roles the planner composes from (spec Phase 4/5 — every family now has its
     * own bindings). The {@code compose*} helpers stay generic; only the role→mob binding differs per family, so a
     * Bastion combat room fields Forge Soldiers/Ember Archers/Ash Guards while a Vault room fields Void Walkers/End
     * Archers/Void Sentinels, from the same composition logic. {@code support} is the room's priority-kill unit —
     * a healer where the family has one (Crypt Priest / Flamecaller / Echo Priest), else a controller (Webbinder /
     * Gravity Caster).
     */
    private record Roster(DungeonMobType frontline, DungeonMobType ranged, DungeonMobType armored,
                          DungeonMobType support, DungeonMobType elite, DungeonMobType miniboss,
                          List<DungeonMobType> specialists) {
        static Roster of(MobFamily family) {
            if (family == null) return CRYPT;
            return switch (family) {
                case CRYPT -> CRYPT;
                case MINES -> MINES;
                case BASTION -> BASTION;
                case CATACOMBS -> CATACOMBS;
                case VAULT -> VAULT;
            };
        }

        private static final Roster CRYPT = new Roster(
                DungeonMobType.CRYPT_WALKER,
                DungeonMobType.BONE_ARCHER,
                DungeonMobType.GRAVEGUARD,
                DungeonMobType.CRYPT_PRIEST,
                DungeonMobType.ELITE_GRAVEGUARD,
                DungeonMobType.CRYPT_MINIBOSS,
                List.of(DungeonMobType.CRYPT_REAVER, DungeonMobType.SOUL_WRAITH,
                        DungeonMobType.PLAGUEBEARER, DungeonMobType.BONE_BRUTE));

        private static final Roster MINES = new Roster(
                DungeonMobType.INFESTED_MINER,
                DungeonMobType.WEB_ARCHER,
                DungeonMobType.CHITIN_GUARD,
                DungeonMobType.WEBBINDER,
                DungeonMobType.ELITE_CHITIN_CAPTAIN,
                DungeonMobType.BROOD_CHAMPION,
                List.of(DungeonMobType.CAVE_STALKER, DungeonMobType.BROODLING,
                        DungeonMobType.VENOM_SPITTER, DungeonMobType.TUNNEL_BRUTE));

        private static final Roster BASTION = new Roster(
                DungeonMobType.FORGE_SOLDIER,
                DungeonMobType.EMBER_ARCHER,
                DungeonMobType.ASH_GUARD,
                DungeonMobType.FLAMECALLER,
                DungeonMobType.ELITE_FORGE_CAPTAIN,
                DungeonMobType.INFERNAL_CHAMPION,
                List.of(DungeonMobType.FORGE_REAVER, DungeonMobType.MAGMA_CASTER,
                        DungeonMobType.IRONBOUND_GUARD, DungeonMobType.MAGMA_BRUTE));

        private static final Roster CATACOMBS = new Roster(
                DungeonMobType.SCULK_THRALL,
                DungeonMobType.ECHO_ARCHER,
                DungeonMobType.DARKWARDEN,
                DungeonMobType.ECHO_PRIEST,
                DungeonMobType.ELITE_RESONANT_GUARD,
                DungeonMobType.DEEP_HERALD,
                List.of(DungeonMobType.ECHO_STALKER, DungeonMobType.RESONANT_CASTER,
                        DungeonMobType.SHRIEKER, DungeonMobType.SCULK_BRUTE));

        private static final Roster VAULT = new Roster(
                DungeonMobType.VOID_WALKER,
                DungeonMobType.END_ARCHER,
                DungeonMobType.VOID_SENTINEL,
                DungeonMobType.GRAVITY_CASTER,
                DungeonMobType.ELITE_VOID_SENTINEL,
                DungeonMobType.ASTRAL_HERALD,
                List.of(DungeonMobType.RIFT_STALKER, DungeonMobType.SHULKER_ADEPT,
                        DungeonMobType.ASTRAL_GUARD, DungeonMobType.RIFT_BRUTE));
    }
}
