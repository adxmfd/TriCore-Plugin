package com.tricore.dungeon.party;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * An ephemeral in-RAM dungeon party ({@code dungeons-design.md} P4 / roadmap): a leader, an ordered member set
 * (the leader is always a member), and per-member ready state for the Gate ready-check. Pure UUID logic — no
 * Bukkit — so leader-transfer, disband detection, and the all-ready gate are fully unit-testable; the
 * {@link DungeonPartyManager} owns invites, expiry, size caps, and player messaging on top.
 */
public final class DungeonParty {

    private final UUID id = UUID.randomUUID();
    private UUID leader;
    private final LinkedHashSet<UUID> members = new LinkedHashSet<>();
    private final Set<UUID> ready = new java.util.HashSet<>();

    public DungeonParty(UUID leader) {
        this.leader = leader;
        this.members.add(leader);
    }

    public UUID id() {
        return id;
    }

    public UUID leader() {
        return leader;
    }

    public boolean isLeader(UUID player) {
        return leader.equals(player);
    }

    public boolean isMember(UUID player) {
        return members.contains(player);
    }

    /** A defensive copy of the member ids, in join order (leader first). */
    public Set<UUID> members() {
        return new LinkedHashSet<>(members);
    }

    public int size() {
        return members.size();
    }

    /** Add a member (idempotent). The manager enforces the size cap before calling. */
    public void add(UUID player) {
        if (player != null) members.add(player);
    }

    /**
     * Remove a member. If the leader leaves, leadership auto-transfers to the next member in join order.
     * Returns true if the party is now empty (the manager then disbands it).
     */
    public boolean remove(UUID player) {
        members.remove(player);
        ready.remove(player);
        if (player.equals(leader)) {
            leader = members.isEmpty() ? null : members.iterator().next();
        }
        return members.isEmpty();
    }

    public void transferLeader(UUID player) {
        if (members.contains(player)) leader = player;
    }

    public void setReady(UUID player, boolean isReady) {
        if (!members.contains(player)) return;
        if (isReady) ready.add(player);
        else ready.remove(player);
    }

    public boolean isReady(UUID player) {
        return ready.contains(player);
    }

    /** True if every current member is marked ready (the Gate ready-check gate). */
    public boolean allReady() {
        return !members.isEmpty() && ready.containsAll(members);
    }

    public void clearReady() {
        ready.clear();
    }
}
