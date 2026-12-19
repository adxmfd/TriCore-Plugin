package com.tricore.dungeon.instance;

import com.tricore.dungeon.def.DifficultyDef;
import com.tricore.dungeon.def.DungeonLayout;
import com.tricore.dungeon.def.Marker;
import com.tricore.dungeon.def.PlacedMarker;
import com.tricore.dungeon.world.RoomPaster;
import org.bukkit.Location;
import org.bukkit.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * One live dungeon run: its identity, reserved {@link InstanceSlot}, difficulty, party, lifecycle
 * {@link InstanceState}, shared-lives pool, and the built {@code arenaRegion} that bounds both the geofence and the
 * CLEANING air-fill ({@code dungeons-design.md} §4). Lifecycle transitions go through {@link #transitionTo} so an
 * instance can never move illegally (re-complete, skip cleanup, resurrect a destroyed slot); the central
 * {@link com.tricore.dungeon.DungeonManager} drives paste / teardown / ticking — the instance is the state, not
 * the scheduler (single-ticker discipline).
 */
public final class DungeonInstance {

    private final UUID id;
    private final String dungeonId;
    private final DifficultyDef difficulty;
    private final InstanceSlot slot;
    private final String worldName;
    private final long createdAtMillis;
    private final Set<UUID> party = new LinkedHashSet<>();

    private volatile InstanceState state = InstanceState.CREATING;
    private RoomPaster.Region arenaRegion; // the actually-built footprint (geofence + cleanup bounds); set once pasted
    private DungeonLayout layout;          // the seed-deterministic room graph for this run
    private double spawnX, spawnY, spawnZ; // party spawn = entrance-room centre; set when the layout is built
    private boolean spawnSet;
    private int livesRemaining;
    private long completedAtMillis;

    // --- Authored-room geometry (P3 NBT room system). Empty on the greybox path; populated when the arena was
    //     built from hand-authored rooms. The lead drives marker-anchored spawns + AABB progression from these. ---
    private boolean authored;
    private final Map<Integer, List<PlacedMarker>> markersByRoom = new HashMap<>(); // room index → extracted markers
    private List<RoomPaster.Region> roomBounds = new ArrayList<>();                  // room index → world AABB (aligned)

    // --- P5 room progression (per run; central-ticker driven, no per-room schedulers) ---
    private int frontRoom;                                       // highest room index any member has entered
    private final Set<Integer> spawnedRooms = new HashSet<>();   // rooms whose mobs have been spawned (no respawn)
    private final Set<Integer> clearedRooms = new HashSet<>();   // rooms whose mobs are all dead
    private final Map<Integer, Set<UUID>> mobsByRoom = new HashMap<>();
    private boolean bossSpawned;

    // --- P5 death core (per run; spine §6) ---
    private final Set<UUID> downed = new HashSet<>();            // currently downed (recoverable)
    private final Map<UUID, Integer> downedTicks = new HashMap<>(); // remaining recovery ticks per downed player
    private final Set<UUID> out = new HashSet<>();               // permanently OUT for the run (lives exhausted)

    public DungeonInstance(UUID id, String dungeonId, DifficultyDef difficulty, InstanceSlot slot, String worldName,
                           long createdAtMillis) {
        this.id = id;
        this.dungeonId = dungeonId;
        this.difficulty = difficulty;
        this.slot = slot;
        this.worldName = worldName;
        this.createdAtMillis = createdAtMillis;
        this.livesRemaining = difficulty != null ? difficulty.lives() : 1;
    }

    public UUID id() {
        return id;
    }

    public String dungeonId() {
        return dungeonId;
    }

    public DifficultyDef difficulty() {
        return difficulty;
    }

    public InstanceSlot slot() {
        return slot;
    }

    public String worldName() {
        return worldName;
    }

    public InstanceState state() {
        return state;
    }

    public long ageMillis(long nowMillis) {
        return nowMillis - createdAtMillis;
    }

    // ------------------------------------------------------------------ lifecycle

    /**
     * Attempt a lifecycle transition. Returns true and updates state if legal; returns false and leaves state
     * unchanged (the caller may log) if the move is illegal per {@link InstanceState#canTransitionTo}.
     */
    public boolean transitionTo(InstanceState next) {
        InstanceState cur = state;
        if (!cur.canTransitionTo(next)) return false;
        state = next;
        return true;
    }

    // ------------------------------------------------------------------ party + lives

    public void addMember(UUID player) {
        if (player != null) party.add(player);
    }

    public void removeMember(UUID player) {
        party.remove(player);
    }

    public boolean isMember(UUID player) {
        return player != null && party.contains(player);
    }

    /** A defensive copy of the party's member ids. */
    public Set<UUID> members() {
        return new LinkedHashSet<>(party);
    }

    public int livesRemaining() {
        return livesRemaining;
    }

    /** Consume one shared life; returns the remaining count (never below 0). */
    public int consumeLife() {
        if (livesRemaining > 0) livesRemaining--;
        return livesRemaining;
    }

    /** Override the shared-lives pool (the manager applies {@code dungeon.death.lives.<difficulty>} on create). */
    public void setLives(int lives) {
        this.livesRemaining = Math.max(0, lives);
    }

    public long completedAtMillis() {
        return completedAtMillis;
    }

    public void markCompletedNow(long nowMillis) {
        this.completedAtMillis = nowMillis;
    }

    // ------------------------------------------------------------------ room progression (P5)

    public int frontRoom() {
        return frontRoom;
    }

    /** Advance the frontier to {@code roomIndex} if it is further than any member has reached. */
    public void advanceFrontRoom(int roomIndex) {
        if (roomIndex > frontRoom) frontRoom = roomIndex;
    }

    public boolean isRoomSpawned(int room) {
        return spawnedRooms.contains(room);
    }

    public void markRoomSpawned(int room) {
        spawnedRooms.add(room);
    }

    public boolean isRoomCleared(int room) {
        return clearedRooms.contains(room);
    }

    public void markRoomCleared(int room) {
        clearedRooms.add(room);
    }

    public int clearedRoomCount() {
        return clearedRooms.size();
    }

    public Set<UUID> roomMobs(int room) {
        return mobsByRoom.computeIfAbsent(room, k -> new HashSet<>());
    }

    /** Snapshot of the room indices that currently have (or have had) tracked mobs — the geofence iterates these. */
    public Set<Integer> roomsWithMobs() {
        return new HashSet<>(mobsByRoom.keySet());
    }

    public void addRoomMob(int room, UUID mob) {
        roomMobs(room).add(mob);
    }

    /** Remove {@code mob} from whatever room it belonged to; returns its room index, or -1 if untracked. */
    public int removeRoomMob(UUID mob) {
        for (Map.Entry<Integer, Set<UUID>> e : mobsByRoom.entrySet()) {
            if (e.getValue().remove(mob)) return e.getKey();
        }
        return -1;
    }

    public boolean bossSpawned() {
        return bossSpawned;
    }

    public void setBossSpawned(boolean bossSpawned) {
        this.bossSpawned = bossSpawned;
    }

    // ------------------------------------------------------------------ death core (P5, spine §6)

    public boolean isDowned(UUID player) {
        return downed.contains(player);
    }

    public boolean isOut(UUID player) {
        return out.contains(player);
    }

    public void down(UUID player, int recoveryTicks) {
        downed.add(player);
        downedTicks.put(player, recoveryTicks);
    }

    public void reviveFromDowned(UUID player) {
        downed.remove(player);
        downedTicks.remove(player);
    }

    public void setOut(UUID player) {
        downed.remove(player);
        downedTicks.remove(player);
        out.add(player);
    }

    public Set<UUID> downedPlayers() {
        return new HashSet<>(downed);
    }

    public Integer downedTicks(UUID player) {
        return downedTicks.get(player);
    }

    public void setDownedTicks(UUID player, int ticks) {
        if (downed.contains(player)) downedTicks.put(player, ticks);
    }

    // ------------------------------------------------------------------ authored-room geometry (P3 NBT rooms)

    /** True if this run's arena was built from hand-authored NBT rooms (vs. the procedural greybox fallback). */
    public boolean isAuthored() {
        return authored;
    }

    public void setAuthored(boolean authored) {
        this.authored = authored;
    }

    /**
     * Record the per-room markers extracted at paste time (room index → world-space {@link PlacedMarker}s). The
     * combat layer reads these to anchor party-spawn / trash / elite / boss / add / chest / objective placement on the
     * authored path instead of the greybox room centres.
     */
    public void setPlacedMarkers(Map<Integer, List<PlacedMarker>> markers) {
        markersByRoom.clear();
        if (markers != null) markers.forEach((room, list) -> markersByRoom.put(room, List.copyOf(list)));
    }

    /** The markers extracted from run-room {@code room} (empty if none / greybox). */
    public List<PlacedMarker> markers(int room) {
        return markersByRoom.getOrDefault(room, List.of());
    }

    /** The markers of a given role in run-room {@code room}. */
    public List<PlacedMarker> markers(int room, Marker role) {
        List<PlacedMarker> out = new ArrayList<>();
        for (PlacedMarker m : markersByRoom.getOrDefault(room, List.of())) {
            if (m.role() == role) out.add(m);
        }
        return out;
    }

    /** Every extracted marker across all rooms (empty on the greybox path). */
    public List<PlacedMarker> allMarkers() {
        List<PlacedMarker> out = new ArrayList<>();
        for (List<PlacedMarker> list : markersByRoom.values()) out.addAll(list);
        return out;
    }

    /** The room index → marker map (defensive copy). */
    public Map<Integer, List<PlacedMarker>> markersByRoom() {
        return new HashMap<>(markersByRoom);
    }

    /** Record the per-room world AABBs (index-aligned with the layout rooms) for authored progression. */
    public void setRoomBounds(List<RoomPaster.Region> bounds) {
        this.roomBounds = bounds != null ? new ArrayList<>(bounds) : new ArrayList<>();
    }

    /** The per-room world AABBs (empty on the greybox path). */
    public List<RoomPaster.Region> roomBounds() {
        return new ArrayList<>(roomBounds);
    }

    /** The AABB of run-room {@code index}, or null if out of range / greybox. */
    public RoomPaster.Region roomBounds(int index) {
        return index >= 0 && index < roomBounds.size() ? roomBounds.get(index) : null;
    }

    /**
     * Which authored run-room's AABB contains {@code loc}, or -1 (greybox uses {@code GreyboxGenerator.roomIndexAtX}
     * instead). The lead uses this for authored room-progression / front-room tracking.
     */
    public int roomIndexAt(Location loc) {
        if (loc == null || loc.getWorld() == null || !loc.getWorld().getName().equals(worldName)) return -1;
        for (int i = 0; i < roomBounds.size(); i++) {
            RoomPaster.Region r = roomBounds.get(i);
            if (r == null) continue;
            double x = loc.getX(), y = loc.getY(), z = loc.getZ();
            // Far horizontal edges are EXCLUSIVE (x < maxX+1) so a flush-mated doorway plane belongs to exactly ONE room
            // (never both) — otherwise two adjacent rooms would both "contain" a doorway point (mis-attributing a mob's
            // room / mis-activating a branch). Y stays inclusive so standing on the floor/ceiling still counts.
            if (x >= r.minX() && x < r.maxX() + 1 && y >= r.minY() && y <= r.maxY() + 1
                    && z >= r.minZ() && z < r.maxZ() + 1) return i;
        }
        return -1;
    }

    // ------------------------------------------------------------------ geometry / geofence

    /** The reserved slot footprint (moat/uniqueness bound). */
    public RoomPaster.Region slotRegion() {
        return slot.region(worldName);
    }

    /** The actually-built arena region (geofence + CLEANING air-fill bounds), or null before the paste completes. */
    public RoomPaster.Region arenaRegion() {
        return arenaRegion;
    }

    public void setArenaRegion(RoomPaster.Region arenaRegion) {
        this.arenaRegion = arenaRegion;
    }

    public DungeonLayout layout() {
        return layout;
    }

    public void setLayout(DungeonLayout layout) {
        this.layout = layout;
    }

    /** Set the party spawn (entrance-room centre), computed when the layout is built. */
    public void setSpawn(double x, double y, double z) {
        this.spawnX = x;
        this.spawnY = y;
        this.spawnZ = z;
        this.spawnSet = true;
    }

    /** True if {@code loc} is inside the built arena bounds — the geofence test. False before the arena is built. */
    public boolean contains(Location loc) {
        RoomPaster.Region r = arenaRegion;
        if (r == null || loc == null || loc.getWorld() == null) return false;
        if (!loc.getWorld().getName().equals(worldName)) return false;
        double x = loc.getX(), y = loc.getY(), z = loc.getZ();
        // inclusive of the outer block faces (+1 on the max side so standing on the top of a wall block still counts)
        return x >= r.minX() && x <= r.maxX() + 1
                && y >= r.minY() && y <= r.maxY() + 1
                && z >= r.minZ() && z <= r.maxZ() + 1;
    }

    /** The party spawn point — the entrance-room centre, one block above the floor. Null before the layout is built. */
    public Location spawnLocation(World world) {
        if (world == null || !spawnSet) return null;
        return new Location(world, spawnX, spawnY, spawnZ);
    }
}
