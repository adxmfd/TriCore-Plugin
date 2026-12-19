package com.tricore.dungeon.mob;

import com.tricore.dungeon.DungeonManager;
import com.tricore.dungeon.boss.DungeonBoss;
import com.tricore.dungeon.death.DeathCore;
import com.tricore.dungeon.def.DifficultyDef;
import com.tricore.dungeon.def.DungeonDefinition;
import com.tricore.dungeon.def.DungeonLayout;
import com.tricore.dungeon.def.Marker;
import com.tricore.dungeon.def.PlacedMarker;
import com.tricore.dungeon.def.RoomType;
import com.tricore.dungeon.rng.RngMeterManager;
import com.tricore.dungeon.reward.LootTable;
import com.tricore.dungeon.reward.RewardChestManager;
import com.tricore.dungeon.instance.DungeonInstance;
import com.tricore.dungeon.instance.InstanceState;
import com.tricore.dungeon.world.GreyboxGenerator;
import com.tricore.dungeon.world.RoomPaster;
import com.tricore.item.CustomItemRegistry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.projectiles.ProjectileSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Spawns and runs a run's combat ({@code dungeons-design.md} P5): finite per-room mob packs (no respawn,
 * instance-tagged, TrialChallenge-style) and the terminal {@link DungeonBoss}, all driven by the {@link
 * DungeonManager} central ticker (no per-mob schedulers). Room-clear (all a room's mobs dead) triggers the death
 * core's room-clear revive; the boss's death completes the run and grants the (P5-minimal) reward — the RNG-meter
 * commit + full loot table slot in here at P6. Reads spawn geometry from {@link GreyboxGenerator} until the NBT
 * room library lands.
 */
public final class DungeonMobManager implements Listener {

    private final JavaPlugin plugin;
    private final DungeonManager manager;
    private final CustomItemRegistry registry;
    private final DeathCore deathCore;
    private final RngMeterManager rng;
    private final RewardChestManager rewardChests;
    /** The R8 6–12 weighted reward-roll table (config-driven; NEVER routed through the RNG meter). */
    private final LootTable lootTable;

    /** The one authoritative mob spawner (attributes/PDC/armour/tracking) + the central ability ticker. */
    private final DungeonMobFactory factory;
    private final DungeonMobAbilities abilities;
    /** Party-size scaling tables + the hard per-room population cap (both config-driven, re-read on reload). */
    private volatile PartyScaling partyScaling;
    private volatile int maxPerRoom;

    /** instanceId → its live boss. */
    private final Map<UUID, DungeonBoss> bosses = new ConcurrentHashMap<>();

    public DungeonMobManager(JavaPlugin plugin, DungeonManager manager, CustomItemRegistry registry,
                             DeathCore deathCore, RngMeterManager rng, RewardChestManager rewardChests) {
        this.plugin = plugin;
        this.manager = manager;
        this.registry = registry;
        this.deathCore = deathCore;
        this.rng = rng;
        this.rewardChests = rewardChests;
        this.lootTable = new LootTable(plugin, registry);
        this.partyScaling = loadPartyScaling(plugin);
        this.maxPerRoom = loadMaxPerRoom(plugin);
        this.factory = new DungeonMobFactory(plugin, manager, partyScaling);
        this.abilities = new DungeonMobAbilities(plugin, manager, factory);
    }

    // ------------------------------------------------------------------ config (party/encounter scaling)

    /** Re-read party-scaling + encounter dials on {@code /tricore reload} (wired from {@link DungeonModule#reload}). */
    public void reloadConfig() {
        this.partyScaling = loadPartyScaling(plugin);
        this.maxPerRoom = loadMaxPerRoom(plugin);
        factory.setPartyScaling(partyScaling);
    }

    private static PartyScaling loadPartyScaling(JavaPlugin plugin) {
        var cfg = plugin.getConfig();
        PartyScaling def = PartyScaling.defaults();
        double[] hp = new double[PartyScaling.MAX_SIZE + 1];
        int[] count = new int[PartyScaling.MAX_SIZE + 1];
        for (int i = 1; i <= PartyScaling.MAX_SIZE; i++) {
            hp[i] = cfg.getDouble("dungeon.party-scaling." + i, def.hpMultiplier(i));
            count[i] = cfg.getInt("dungeon.encounter.count-bonus." + i, def.countBonus(i));
        }
        return new PartyScaling(hp, count);
    }

    private static int loadMaxPerRoom(JavaPlugin plugin) {
        return Math.max(1, plugin.getConfig().getInt("dungeon.encounter.max-per-room", EncounterPlanner.COMBAT_MAX));
    }

    /** The mob factory (used by the {@code /tricore dungeon mobspawn|mobinfo|encountertest} debug commands). */
    public DungeonMobFactory factory() {
        return factory;
    }

    public PartyScaling partyScaling() {
        return partyScaling;
    }

    public int maxPerRoom() {
        return maxPerRoom;
    }

    /** The scaling party size for a run: its online, not-OUT member count (floored at 1). */
    public int partySizeOf(DungeonInstance inst) {
        return Math.max(1, onlineMembers(inst).size());
    }

    // ------------------------------------------------------------------ central-ticker duties

    /** Tick every live boss (call once per server tick). One boss throwing must not starve the others. */
    public void tickBosses() {
        for (Map.Entry<UUID, DungeonBoss> e : bosses.entrySet()) {
            try {
                if (!e.getValue().tick()) bosses.remove(e.getKey()); // entity vanished outside a kill — forget it
            } catch (Throwable t) {
                plugin.getLogger().warning("[Dungeon] boss mechanic threw for instance " + e.getKey() + ": " + t);
            }
        }
    }

    /** Tick every ability-bearing room mob (call once per server tick, alongside {@link #tickBosses}). */
    public void tickAbilities() {
        abilities.tick();
    }

    // ------------------------------------------------------------------ room geofence (dungeon-combat hotfix)

    /** Room AABB + this many blocks of tolerance: a mob may approach a doorway without being yanked back. */
    private static final double GEOFENCE_TOL = 1.0;
    /** More than this far horizontally outside its room → hard-return (teleport home). Below it → gently path home. */
    private static final double HARD_RETURN_DIST = 3.0;

    /**
     * Keep every tracked room mob inside the room it spawned in (dungeon-combat hotfix Parts 3/4/7/8). For each live
     * AUTHORED run, walk only its tracked mob set (never a world entity scan) and, per mob: (a) drop a vanilla AI target
     * that has left the mob's room and re-acquire a valid same-room member; (b) if the mob has drifted just outside its
     * room, path it back; (c) if it is clearly outside or has entered another room's AABB, teleport it home (HP
     * preserved — no free heal). Greybox runs have no per-room AABBs (linear +X chain), so they are skipped.
     */
    public void tickGeofence() {
        for (DungeonInstance inst : manager.liveInstances()) {
            if (!inst.isAuthored()) continue; // greybox: no per-room bounds to geofence against
            try {
                geofenceInstance(inst);
            } catch (Throwable t) {
                plugin.getLogger().warning("[Dungeon] geofence failed for instance " + inst.id() + ": " + t);
            }
        }
    }

    private void geofenceInstance(DungeonInstance inst) {
        for (int room : inst.roomsWithMobs()) {
            RoomPaster.Region bounds = inst.roomBounds(room);
            if (bounds == null) continue; // no authored AABB for this room → nothing to fence against
            for (UUID id : new ArrayList<>(inst.roomMobs(room))) {
                Entity e = org.bukkit.Bukkit.getEntity(id);
                if (!(e instanceof Mob mob) || mob.isDead() || !mob.isValid()) continue;
                geofenceMob(inst, room, bounds, mob);
            }
        }
    }

    private void geofenceMob(DungeonInstance inst, int room, RoomPaster.Region bounds, Mob mob) {
        // (1) Targeting ownership (STRICT, no cross-doorway aggro): a room mob only pursues a live party member strictly
        //     inside its OWN room. Drop a target that has left the room / is no longer a live member / is downed, then
        //     re-acquire the nearest strictly-in-room member. HP is never touched (no doorway free heal).
        if (mob.getTarget() instanceof Player tp && !isLiveMemberInRoom(inst, bounds, tp)) {
            mob.setTarget(null);
        }
        if (mob.getTarget() == null) {
            Player alt = nearestMemberInRoom(inst, bounds, mob.getLocation());
            if (alt != null) mob.setTarget(alt);
        }
        // (2) Position leash by OVERFLOW past the mob's own room (+GEOFENCE_TOL) ONLY — no neighbour-index check. Flush-
        //     mated rooms share a +1 edge, so "1 block past my wall" == "inside the neighbour"; using roomIndexAt here
        //     would teleport-thrash a mob legitimately poking its own doorway. The overflow band is the honest test:
        //     within tolerance → normal AI; 1..HARD_RETURN_DIST out → path home; beyond → teleport home (HP preserved).
        //     Strict same-room targeting above means a mob has no reason to path into a neighbour in the first place.
        double outside = horizontalOverflow(bounds, mob.getLocation());
        if (outside <= 0) return;
        Location anchor = roomAnchor(bounds);
        if (anchor == null) return;
        if (outside <= HARD_RETURN_DIST) {
            try {
                mob.getPathfinder().moveTo(anchor);
            } catch (Throwable ignored) {
                // Pathfinder unavailable for this mob type — the hard-return below still contains it next threshold.
            }
        } else {
            mob.setTarget(null);
            mob.teleport(anchor); // clearly gone (knockback/lunge overshoot) → snap back to the room centre
        }
    }

    /** True if {@code p} is a live (online, not downed/out), same-run member strictly inside {@code bounds}. */
    private boolean isLiveMemberInRoom(DungeonInstance inst, RoomPaster.Region bounds, Player p) {
        if (!inst.isMember(p.getUniqueId()) || inst.isDowned(p.getUniqueId()) || inst.isOut(p.getUniqueId())) return false;
        Location l = p.getLocation();
        return RoomFence.insideStrict(bounds, l.getX(), l.getY(), l.getZ());
    }

    /** Nearest online, not-downed party member strictly inside {@code bounds} (room ownership, no tolerance), or null. */
    private Player nearestMemberInRoom(DungeonInstance inst, RoomPaster.Region bounds, Location from) {
        Player best = null;
        double bestD = Double.MAX_VALUE;
        for (Player p : onlineMembers(inst)) {
            if (inst.isDowned(p.getUniqueId())) continue;
            Location l = p.getLocation();
            if (!RoomFence.insideStrict(bounds, l.getX(), l.getY(), l.getZ())) continue;
            double d = l.distanceSquared(from);
            if (d < bestD) {
                bestD = d;
                best = p;
            }
        }
        return best;
    }

    /** True if {@code loc} is within {@code r}'s AABB expanded by {@code tol} horizontally (delegates to {@link RoomFence}). */
    private static boolean inRoom(RoomPaster.Region r, Location loc, double tol) {
        if (r == null || loc == null || loc.getWorld() == null) return false;
        return RoomFence.inside(r, loc.getX(), loc.getY(), loc.getZ(), tol);
    }

    /** Max horizontal distance {@code loc} is outside {@code r}'s AABB+{@link #GEOFENCE_TOL} (0 if inside tolerance). */
    private static double horizontalOverflow(RoomPaster.Region r, Location loc) {
        if (loc == null) return 0;
        return RoomFence.horizontalOverflow(r, loc.getX(), loc.getZ(), GEOFENCE_TOL);
    }

    /** The safe return anchor: the room AABB centre, one block above its floor. Null if the dungeon world is gone. */
    private Location roomAnchor(RoomPaster.Region r) {
        World world = manager.world();
        if (world == null) return null;
        double cx = (r.minX() + r.maxX() + 1) / 2.0;
        double cz = (r.minZ() + r.maxZ() + 1) / 2.0;
        return new Location(world, cx, r.minY() + 1, cz);
    }

    // --- mobinfo helpers (used by /tricore dungeon mobinfo) ---

    /** True if {@code mob} is currently inside its assigned room (+ geofence tolerance); true if it has no bounds. */
    public boolean isInsideAssignedRoom(DungeonInstance inst, Entity mob) {
        RoomPaster.Region b = inst.roomBounds(factory.roomIndex(mob));
        return b == null || inRoom(b, mob.getLocation(), GEOFENCE_TOL);
    }

    /** How far (horizontal blocks) {@code mob} is outside its assigned room's bounds+tolerance; 0 if inside/unbounded. */
    public double distanceOutsideRoom(DungeonInstance inst, Entity mob) {
        RoomPaster.Region b = inst.roomBounds(factory.roomIndex(mob));
        return b == null ? 0 : horizontalOverflow(b, mob.getLocation());
    }

    /** True if {@code loc} lies strictly within {@code mob}'s assigned room (matches actual targeting) — for mobinfo. */
    public boolean isLocationInMobRoom(DungeonInstance inst, Entity mob, Location loc) {
        RoomPaster.Region b = inst.roomBounds(factory.roomIndex(mob));
        return b != null && loc != null && RoomFence.insideStrict(b, loc.getX(), loc.getY(), loc.getZ());
    }

    /** Advance room spawning as the party moves forward (call ~1 Hz for a live instance). */
    public void updateProgression(DungeonInstance inst) {
        DungeonLayout layout = inst.layout();
        RoomPaster.Region region = inst.arenaRegion();
        World world = manager.world();
        if (layout == null || region == null || world == null) return;
        int roomCount = layout.size();
        boolean authored = inst.isAuthored();
        // AUTHORED graph runs are NODE-BASED: gather the rooms members are CURRENTLY inside (a branching tree has no
        // monotonic frontier — index order is NOT walk order). GREYBOX runs are a strict +X chain, so the monotonic
        // frontier is correct. RoomFence.roomsToActivate encodes both (+ always the entrance for authored). This is the
        // fix for "entering node 6 must not spawn nodes 3/4/5"; an unentered sibling branch or the boss stays dormant.
        java.util.Set<Integer> occupied = new java.util.HashSet<>();
        int front = inst.frontRoom();
        for (Player p : onlineMembers(inst)) {
            if (!p.getWorld().equals(world)) continue;
            if (authored) {
                int room = inst.roomIndexAt(p.getLocation());
                if (room >= 0) occupied.add(room);
            } else {
                front = Math.max(front, GreyboxGenerator.roomIndexAtX(region, p.getLocation().getX(), roomCount));
            }
        }
        // Keep the frontier field in sync for records/UI only (authored: the deepest occupied node) — NOT the spawn gate.
        inst.advanceFrontRoom(authored ? occupied.stream().mapToInt(Integer::intValue).max().orElse(0) : front);
        for (int room : RoomFence.roomsToActivate(authored, roomCount, occupied, front)) {
            if (!inst.isRoomSpawned(room)) spawnRoom(inst, room);
        }
    }

    // ------------------------------------------------------------------ spawning

    private void spawnRoom(DungeonInstance inst, int roomIndex) {
        World world = manager.world();
        RoomPaster.Region region = inst.arenaRegion();
        if (world == null || region == null) return;
        RoomType type = inst.layout().get(roomIndex).type();
        double[] c = GreyboxGenerator.roomCenter(region, roomIndex);

        if (type == RoomType.BOSS) {
            // Only mark the boss room spawned once the boss ACTUALLY spawns — otherwise a failed spawn would leave
            // the room flagged and the boss would never be retried, hanging the run until max-lifetime.
            Location bossLoc = inst.isAuthored()
                    ? authoredBossLocation(inst, world, roomIndex, c)
                    : new Location(world, c[0], c[1], c[2]);
            if (spawnBoss(inst, bossLoc)) inst.markRoomSpawned(roomIndex);
            return;
        }
        inst.markRoomSpawned(roomIndex);
        int partySize = partySizeOf(inst);
        MobFamily family = MobFamily.forDungeon(inst.dungeonId());
        List<DungeonMobType> specs = EncounterPlanner.plan(family, type, inst.difficulty(), partySize,
                partyScaling, maxPerRoom, inst.layout().seed() + roomIndex);
        if (specs.isEmpty()) {
            inst.markRoomCleared(roomIndex); // non-combat room — nothing to fight
            return;
        }
        if (inst.isAuthored() && spawnAtMarkers(inst, world, roomIndex, specs, partySize)) {
            return; // authored room — mobs placed at markers (or scattered around the room-bounds centre)
        }
        for (DungeonMobType spec : specs) {
            Location at = new Location(world, c[0] + (Math.random() - 0.5) * 6, c[1], c[2] + (Math.random() - 0.5) * 6);
            spawnMob(inst, roomIndex, spec, at, partySize);
        }
    }

    // --- authored-room marker-anchored spawning (P3 NBT rooms); dormant until room assets exist, but kept correct ---

    /**
     * Authored spawn: place the roster's mobs at run-room {@code roomIndex}'s {@link Marker#SPAWN_TRASH} /
     * {@link Marker#SPAWN_ELITE} markers — one trash mob per trash marker, one elite per elite marker, cycling the
     * roster's specs to fill both the marker count and the mob types (so a designer's marker layout drives the pack).
     * If the room carries no spawn markers, the pack is scattered around the room-bounds centre exactly like the
     * greybox path. Returns true when it handled the room (the caller then skips the greybox scatter); false only if
     * the room-bounds are missing so the caller can fall back safely. OBJECTIVE / SECRET_TRIGGER / REST_ANCHOR
     * markers are intentionally left unconsumed for now (future hooks — they never block progression).
     */
    private boolean spawnAtMarkers(DungeonInstance inst, World world, int roomIndex, List<DungeonMobType> specs,
                                   int partySize) {
        List<PlacedMarker> trashMarkers = inst.markers(roomIndex, Marker.SPAWN_TRASH);
        List<PlacedMarker> eliteMarkers = inst.markers(roomIndex, Marker.SPAWN_ELITE);
        if (trashMarkers.isEmpty() && eliteMarkers.isEmpty()) {
            Location center = authoredRoomCenter(inst, world, roomIndex);
            if (center == null) return false; // no bounds to anchor on — let the caller use the greybox scatter
            for (DungeonMobType spec : specs) {
                Location at = center.clone().add((Math.random() - 0.5) * 6, 0, (Math.random() - 0.5) * 6);
                spawnMob(inst, roomIndex, spec, at, partySize);
            }
            return true;
        }
        List<DungeonMobType> trashSpecs = new ArrayList<>();
        List<DungeonMobType> eliteSpecs = new ArrayList<>();
        for (DungeonMobType spec : specs) (spec.mobClass().isPromoted() ? eliteSpecs : trashSpecs).add(spec);
        // If a marker family has no matching spec in the roster (e.g. elite markers in a trash-only room), fall the
        // spec pool back to the whole roster so a marked cell never goes empty.
        spawnAtEach(inst, world, roomIndex, trashMarkers, trashSpecs.isEmpty() ? specs : trashSpecs, partySize);
        spawnAtEach(inst, world, roomIndex, eliteMarkers, eliteSpecs.isEmpty() ? specs : eliteSpecs, partySize);
        return true;
    }

    /** Spawn one mob at each marker in {@code markers}, cycling {@code pool} for the mob type. */
    private void spawnAtEach(DungeonInstance inst, World world, int roomIndex, List<PlacedMarker> markers,
                             List<DungeonMobType> pool, int partySize) {
        if (pool.isEmpty()) return;
        for (int i = 0; i < markers.size(); i++) {
            PlacedMarker m = markers.get(i);
            DungeonMobType spec = pool.get(i % pool.size());
            spawnMob(inst, roomIndex, spec, new Location(world, m.centerX(), m.y(), m.centerZ()), partySize);
        }
    }

    /** The authored boss spawn: SPAWN_BOSS → BOSS_CENTER marker → room-bounds centre → greybox centre (defensive). */
    private Location authoredBossLocation(DungeonInstance inst, World world, int roomIndex, double[] greyboxCenter) {
        Location loc = firstMarkerLocation(inst, world, roomIndex, Marker.SPAWN_BOSS);
        if (loc == null) loc = firstMarkerLocation(inst, world, roomIndex, Marker.BOSS_CENTER);
        if (loc == null) loc = authoredRoomCenter(inst, world, roomIndex);
        return loc != null ? loc : new Location(world, greyboxCenter[0], greyboxCenter[1], greyboxCenter[2]);
    }

    /** The world location of the first {@code role} marker in run-room {@code roomIndex}, or null if none. */
    private Location firstMarkerLocation(DungeonInstance inst, World world, int roomIndex, Marker role) {
        List<PlacedMarker> ms = inst.markers(roomIndex, role);
        if (ms.isEmpty()) return null;
        PlacedMarker m = ms.get(0);
        return new Location(world, m.centerX(), m.y(), m.centerZ());
    }

    /** The centre of run-room {@code roomIndex}'s authored AABB, one block above the floor; null if bounds absent. */
    private Location authoredRoomCenter(DungeonInstance inst, World world, int roomIndex) {
        RoomPaster.Region r = inst.roomBounds(roomIndex);
        if (r == null) return null;
        double cx = (r.minX() + r.maxX() + 1) / 2.0;
        double cz = (r.minZ() + r.maxZ() + 1) / 2.0;
        return new Location(world, cx, r.minY() + 1, cz);
    }

    /** The authored reward-chest location: the CHEST_REWARD marker (boss room) if present, else {@code fallback}. */
    private Location authoredRewardChestLocation(DungeonInstance inst, Location fallback) {
        World world = manager.world();
        if (world != null) {
            for (PlacedMarker m : inst.allMarkers()) {
                if (m.role() == Marker.CHEST_REWARD) return new Location(world, m.centerX(), m.y(), m.centerZ());
            }
        }
        return fallback;
    }

    /** Spawn one room mob through the central factory (attributes/PDC/tracking) and register its ability, if any. */
    private void spawnMob(DungeonInstance inst, int roomIndex, DungeonMobType type, Location at, int partySize) {
        Mob m = factory.spawn(inst, roomIndex, type, at, partySize); // factory tags + registers into inst.mobsByRoom
        if (m != null) abilities.register(inst, roomIndex, type, m);
    }

    /**
     * Admin/debug spawn (the {@code /tricore dungeon mobspawn|encountertest} commands): spawn one mob of {@code type}
     * into the admin's own live run at {@code at}, tracked + ability-registered exactly like an organic room spawn (so
     * it counts for room-clear and is purged on teardown). Returns true iff it spawned.
     */
    public boolean adminSpawn(DungeonInstance inst, int roomIndex, DungeonMobType type, Location at) {
        if (inst == null || !inst.state().isLive()) return false; // never spawn into a dead/cleaning run
        Mob m = factory.spawn(inst, roomIndex, type, at, partySizeOf(inst));
        if (m == null) return false;
        abilities.register(inst, roomIndex, type, m);
        return true;
    }

    /** Spawn the terminal boss. Returns true iff the boss spawned (so the caller can re-arm the room on failure). */
    private boolean spawnBoss(DungeonInstance inst, Location loc) {
        DungeonDefinition def = manager.definitionOf(inst.dungeonId());
        if (def == null) return false;
        if (inst.bossSpawned()) return true; // already up — treat the room as handled
        DungeonBoss boss = new DungeonBoss(plugin, manager, factory, inst, def.boss(), inst.difficulty(),
                manager.instanceKey(), com.tricore.dungeon.boss.BossBehaviors.forDungeon(inst.dungeonId()));
        if (!boss.spawn(loc, Math.max(1, onlineMembers(inst).size()))) return false;
        bosses.put(inst.id(), boss);
        inst.setBossSpawned(true);
        inst.transitionTo(InstanceState.BOSS); // ACTIVE → BOSS
        for (Player p : onlineMembers(inst)) {
            p.showTitle(net.kyori.adventure.title.Title.title(
                    Component.text(def.boss().displayName(), NamedTextColor.DARK_RED),
                    Component.text("awakens", NamedTextColor.RED)));
        }
        return true;
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.HIGH)
    public void onEntityDeath(EntityDeathEvent event) {
        Entity ent = event.getEntity();
        // Boss / boss-add?
        for (Map.Entry<UUID, DungeonBoss> e : bosses.entrySet()) {
            DungeonBoss boss = e.getValue();
            if (boss.isEntity(ent)) {
                event.getDrops().clear();
                event.setDroppedExp(0);
                bosses.remove(e.getKey());
                DungeonInstance inst = manager.instanceById(e.getKey());
                if (inst != null && boss.onDeath()) onBossDefeated(inst, ent.getLocation());
                return;
            }
            if (boss.isAdd(ent)) {
                event.getDrops().clear();
                event.setDroppedExp(0);
                return; // boss adds never count toward room-clear
            }
        }
        // Room trash? Gate the anti-farm loot/XP wipe on the PDC marker, NOT on the live-instance lookup — an orphaned
        // dungeon mob (its run torn down but the entity survived a purge) must still never drop vanilla loot/XP.
        if (!factory.isDungeonMob(ent)) return; // untagged non-dungeon mob keeps its own drops
        event.getDrops().clear(); // dungeon mobs never litter vanilla loot; rewards come from the boss chest
        event.setDroppedExp(0);   // …and no free vanilla XP orbs either (matches the boss/add handling)
        abilities.forget(ent.getUniqueId()); // stop ticking this mob's ability + cancel any pending impact it owned
        DungeonInstance inst = manager.instanceOfEntity(ent);
        if (inst == null) return; // orphan already de-looted; nothing left to track
        int room = inst.removeRoomMob(ent.getUniqueId());
        if (room >= 0 && inst.roomMobs(room).isEmpty() && !inst.isRoomCleared(room)) {
            inst.markRoomCleared(room);
            deathCore.onRoomCleared(inst);
            for (Player p : onlineMembers(inst)) {
                p.sendActionBar(Component.text("✔ Room cleared", NamedTextColor.GREEN));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.4f);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBossHit(EntityDamageByEntityEvent event) {
        if (bosses.isEmpty()) return;
        Player attacker = resolvePlayer(event.getDamager());
        if (attacker == null) return;
        for (DungeonBoss boss : bosses.values()) {
            if (boss.isEntity(event.getEntity())) {
                boss.addThreat(attacker, event.getFinalDamage());
                return;
            }
        }
    }

    /**
     * Effective-HP: for an over-1024-HP mob/boss the factory/boss stamped a damage factor; scale incoming damage by it
     * so the clamped entity still soaks its full intended HP. Runs before {@link #onBossHit} (MONITOR) so threat uses
     * the reduced value proportionally. A no-op for anything without the tag (factor 1.0), including players.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDungeonMobDamaged(EntityDamageEvent event) {
        double f = factory.effectiveHpFactor(event.getEntity());
        if (f < 1.0) event.setDamage(event.getDamage() * f);
    }

    /**
     * Dungeon-mob projectiles (a Bone Archer's normal or cursed arrow) must NEVER hit another mob or a non-member:
     * cancel any projectile shot by a dungeon mob unless it struck a live party member (whose downed/out state the
     * death core then handles). Prevents mob infighting/retargeting and stray debuffs on non-members.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDungeonMobProjectile(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Projectile proj)) return;
        if (!(proj.getShooter() instanceof Mob shooter)) return;
        DungeonInstance inst = manager.instanceOfEntity(shooter);
        if (inst == null) return; // not shot by a dungeon mob
        if (event.getEntity() instanceof Player p && inst.isMember(p.getUniqueId())) return; // members are valid targets
        event.setCancelled(true);
    }

    // ------------------------------------------------------------------ boss defeat / teardown hooks

    private void onBossDefeated(DungeonInstance inst, org.bukkit.Location deathLoc) {
        manager.complete(inst); // BOSS → COMPLETED (award commit point)
        inst.markCompletedNow(System.currentTimeMillis());
        DifficultyDef diff = inst.difficulty();

        // Stage each finisher's loot (materials + the RNG-meter roll — math unchanged) into a per-player list, then
        // put it all in ONE floating reward chest they each open for their OWN loot (no dilution). Meter reset is
        // flushed to disk before the run ends so a crash can't re-hand a guaranteed target.
        Map<UUID, List<ItemStack>> loot = new LinkedHashMap<>();
        for (Player p : onlineMembers(inst)) {
            List<ItemStack> sink = new ArrayList<>();
            stageMinimalReward(inst, sink);
            if (rng != null) rng.commitRun(p, inst.dungeonId(), diff, sink);
            loot.put(p.getUniqueId(), sink);
        }
        if (rng != null) rng.store().saveNow();
        // Only the chest LOCATION changes on the authored path (CHEST_REWARD marker); the staging/RNG/loot above and
        // the delivery below are byte-unchanged. Greybox keeps the exact boss death location.
        Location chestLoc = inst.isAuthored() ? authoredRewardChestLocation(inst, deathLoc) : deathLoc;
        boolean spawned = rewardChests != null && chestLoc != null && rewardChests.spawn(inst, chestLoc, loot);
        if (!spawned) {
            // The chest couldn't spawn (manager unavailable, no chest location, or a missing world / reward-chest
            // item), but the RNG meter was already committed + flushed above — the already-rolled loot must NOT be
            // lost. Route it to the deliver-or-stash fallback (online → inventory, offline → pending file for
            // next-join redelivery — the same offline path the chest teardown uses).
            if (rewardChests != null) rewardChests.deliverOrStash(loot);
            else deliverDirect(loot); // no chest manager at all → direct-deliver online finishers
        }

        DungeonDefinition def = manager.definitionOf(inst.dungeonId());
        String name = def != null ? def.boss().displayName() : "The boss";
        for (Player p : onlineMembers(inst)) {
            p.showTitle(net.kyori.adventure.title.Title.title(
                    Component.text("Victory!", NamedTextColor.GOLD),
                    Component.text(name + " is defeated — open the reward chest", NamedTextColor.YELLOW)));
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
        }
        // Keep the run alive for a claim window so players can open the chest, then tear it down (unclaimed loot is
        // auto-delivered by the chest manager on teardown). /dungeon leave still ends it early.
        long claimTicks = (rewardChests != null ? rewardChests.claimSeconds() : 8) * 20L;
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> manager.teardown(inst, false), claimTicks);
    }

    /**
     * Stage a finisher's reward into {@code sink}: the guaranteed base materials (scaled by the difficulty's reward
     * multiplier, as before) <b>plus</b> the R8 6–12 weighted {@link LootTable} rolls (a per-difficulty count from
     * {@link DifficultyDef#rolledRewardCount()}, quality-shifted by difficulty). These rolls are additive bonus loot;
     * they are staged into the guaranteed material path and are <b>never</b> routed through {@code RngMeterManager}
     * — the RNG-meter commit (its byte-for-byte-unchanged math) is a separate channel handled by the caller.
     */
    private void stageMinimalReward(DungeonInstance inst, List<ItemStack> sink) {
        DungeonDefinition def = manager.definitionOf(inst.dungeonId());
        if (def == null) return;
        DifficultyDef diff = inst.difficulty();
        double mult = diff != null ? diff.rewardMult() : 1.0;
        // Guaranteed base staples: one common + one elite material stack, so a finisher always gets craftable mats.
        java.util.Set<String> staged = new java.util.HashSet<>();
        int common = Math.max(1, (int) Math.round((6 + Math.random() * 5) * mult)); // ~6-10 × tier
        int elite = Math.max(1, (int) Math.round((1 + Math.random() * 3) * mult));  // ~1-3 × tier
        // Only count a staple toward the roll budget if it ACTUALLY staged (an unregistered id stages nothing) —
        // otherwise the chest would under-deliver the difficulty's 6–12 count for a def with a missing material id.
        if (!def.commonMaterials().isEmpty()) {
            String c = def.commonMaterials().get(0);
            if (stage(sink, c, common)) staged.add(c);
        }
        if (!def.eliteMaterials().isEmpty()) {
            String e = def.eliteMaterials().get(0);
            if (stage(sink, e, elite)) staged.add(e);
        }
        // R8 6-12 reward rolls, drawn DISTINCT and excluding the guaranteed staples, so the chest shows the difficulty's
        // reward count as VARIED items (never repeats of the same material). The staples count toward that total.
        if (diff != null) {
            int rolls = Math.max(0, diff.rolledRewardCount() - staged.size());
            for (LootTable.Drop d : lootTable.roll(def, diff, rolls, staged)) {
                stage(sink, d.itemId(), d.amount()); // stage() splits into ≤64 stacks + skips unregistered ids
            }
        }
    }

    /** Stage {@code amount} of {@code itemId}, split into ≤64 stacks. Returns true iff at least one stack was staged. */
    private boolean stage(List<ItemStack> sink, String itemId, int amount) {
        int remaining = Math.max(0, amount);
        if (remaining <= 0) return false;
        // Split by the item's REAL max stack (ender pearls 16, etc.) so a chest never shows an impossible stack size.
        ItemStack probe = createReward(itemId, 1);
        if (probe == null) return false;
        int max = Math.max(1, probe.getMaxStackSize());
        boolean any = false;
        while (remaining > 0) {
            int n = Math.min(max, remaining);
            ItemStack it = createReward(itemId, n);
            if (it == null) return any;
            sink.add(it);
            any = true;
            remaining -= n;
        }
        return any;
    }

    /**
     * Build one reward stack. A {@code vanilla:<MATERIAL>} id mints a plain vanilla {@link ItemStack} (loot-philosophy:
     * ordinary dungeon rewards feel like Minecraft loot first); any other id is a custom-registry item. Returns null
     * for an unknown/invalid id so {@link #stage} skips it (never a phantom stack).
     */
    private ItemStack createReward(String itemId, int n) {
        if (itemId != null && itemId.startsWith(com.tricore.dungeon.reward.LootTable.VANILLA_PREFIX)) {
            org.bukkit.Material mat = org.bukkit.Material.matchMaterial(
                    itemId.substring(com.tricore.dungeon.reward.LootTable.VANILLA_PREFIX.length()));
            if (mat == null || mat.isAir() || !mat.isItem()) return null;
            return new ItemStack(mat, n);
        }
        return registry.create(itemId, n);
    }

    /** Fallback delivery straight to inventory when the reward chest can't be used. */
    private void deliverDirect(Map<UUID, List<ItemStack>> loot) {
        loot.forEach((pid, list) -> {
            Player p = org.bukkit.Bukkit.getPlayer(pid);
            if (p == null || !p.isOnline()) return;
            for (ItemStack it : list) p.getInventory().addItem(it).values()
                    .forEach(rem -> p.getWorld().dropItemNaturally(p.getLocation(), rem));
        });
    }

    /** Despawn a run's boss + reward chest on teardown (room mobs are purged by the manager's tagged-entity sweep). */
    public void forgetInstance(DungeonInstance inst) {
        DungeonBoss boss = bosses.remove(inst.id());
        if (boss != null) boss.despawn();
        abilities.forgetInstance(inst.id()); // drop every ability/pending/zone for this run so nothing leaks
        if (rewardChests != null) rewardChests.forget(inst); // delivers unclaimed loot + removes the chest entities
    }

    // ------------------------------------------------------------------ helpers

    private List<Player> onlineMembers(DungeonInstance inst) {
        List<Player> out = new java.util.ArrayList<>();
        for (UUID id : inst.members()) {
            Player p = org.bukkit.Bukkit.getPlayer(id);
            if (p != null && p.isOnline() && !inst.isOut(id)) out.add(p);
        }
        return out;
    }

    private static Player resolvePlayer(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj) {
            ProjectileSource src = proj.getShooter();
            if (src instanceof Player p) return p;
        }
        return null;
    }

    static boolean isLiving(Entity e) {
        return e instanceof LivingEntity && !(e instanceof Player);
    }
}
