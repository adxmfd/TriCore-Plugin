package com.tricore.dungeon.mob;

import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * A per-boss threat table ({@code spine.md} §3.6). Damage adds threat (1 per damage; a future Tank's hits carry a
 * 3–4× multiplier once classes land in P8 — a no-op until then); the boss retargets to the highest-threat player
 * present. Instance-scoped, per-mob — never a global scan. Kept deliberately small: the boss is the meaningful
 * threat consumer (trash mobs use vanilla nearest-target AI).
 */
public final class ThreatTable {

    private final Map<UUID, Double> threat = new HashMap<>();

    /** Add {@code amount} threat for {@code player} (damage dealt, or a taunt spike). */
    public void add(UUID player, double amount) {
        if (player == null || amount <= 0) return;
        threat.merge(player, amount, Double::sum);
    }

    /** Force {@code player} to the top by a margin (taunt). */
    public void setTop(UUID player, double margin) {
        if (player == null) return;
        double max = threat.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        threat.put(player, max + Math.max(1, margin));
    }

    public void remove(UUID player) {
        threat.remove(player);
    }

    public void clear() {
        threat.clear();
    }

    /**
     * The highest-threat player among {@code candidates} (already filtered to present, living attackers), or null
     * if none of them carry threat — the caller then falls back to nearest.
     */
    public Player pick(Iterable<Player> candidates) {
        Player best = null;
        double bestThreat = -1;
        for (Player p : candidates) {
            double t = threat.getOrDefault(p.getUniqueId(), 0.0);
            if (t > bestThreat) {
                bestThreat = t;
                best = p;
            }
        }
        return bestThreat > 0 ? best : null;
    }
}
