package com.tricore.grave;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * One player's grave: the items they would have dropped — keyed by their original player-inventory slot (0–40, so
 * they can be restored to the exact same place) — plus the stored XP, where the grave block sits, and who/why they
 * died. The item map is mutable (entries removed as the owner loots). Persisted by {@link GraveStore}.
 */
public final class Grave {

    private final UUID id;
    private final UUID owner;
    private final String ownerName;
    private final String world;
    private final int x;
    private final int y;
    private final int z;
    private final Map<Integer, ItemStack> items; // player-inventory slot (0-40) -> item; only non-empty entries
    private int xp;
    private final long createdAt;
    private final long expiresAt;      // epoch millis; Long.MAX_VALUE = never
    private final UUID killer;         // nullable
    private final String killerName;   // nullable
    private final String cause;        // e.g. "death", "combat log"

    public Grave(UUID id, UUID owner, String ownerName, String world, int x, int y, int z,
                 Map<Integer, ItemStack> items, int xp, long createdAt, long expiresAt, UUID killer,
                 String killerName, String cause) {
        this.id = id;
        this.owner = owner;
        this.ownerName = ownerName;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.items = new LinkedHashMap<>(items);
        this.xp = xp;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.killer = killer;
        this.killerName = killerName;
        this.cause = cause;
    }

    public UUID id() {
        return id;
    }

    public UUID owner() {
        return owner;
    }

    public String ownerName() {
        return ownerName;
    }

    public String world() {
        return world;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public int z() {
        return z;
    }

    /** Live map of remaining items, keyed by original player-inventory slot (0–40). Mutable. */
    public Map<Integer, ItemStack> items() {
        return items;
    }

    public int itemCount() {
        return items.size();
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }

    public int xp() {
        return xp;
    }

    public void setXp(int xp) {
        this.xp = xp;
    }

    public long createdAt() {
        return createdAt;
    }

    public long expiresAt() {
        return expiresAt;
    }

    public boolean isExpired(long now) {
        return expiresAt != Long.MAX_VALUE && now >= expiresAt;
    }

    public UUID killer() {
        return killer;
    }

    public String killerName() {
        return killerName;
    }

    public String cause() {
        return cause;
    }

    public World bukkitWorld() {
        return Bukkit.getWorld(world);
    }

    /** The grave block location, or null if its world isn't loaded. */
    public Location blockLocation() {
        World w = bukkitWorld();
        return w == null ? null : new Location(w, x, y, z);
    }

    public boolean inChunk(int chunkX, int chunkZ) {
        return (x >> 4) == chunkX && (z >> 4) == chunkZ;
    }
}
