package com.tricore.dungeon;

import com.tricore.dungeon.api.DungeonService;
import com.tricore.dungeon.def.DifficultyDef;
import com.tricore.dungeon.def.DifficultyRegistry;
import com.tricore.dungeon.def.DungeonDefinition;
import com.tricore.dungeon.def.DungeonLayout;
import com.tricore.dungeon.def.RoomType;
import com.tricore.dungeon.instance.DungeonInstance;
import com.tricore.dungeon.instance.InstanceSlot;
import com.tricore.dungeon.instance.InstanceState;
import com.tricore.dungeon.instance.SlotPool;
import com.tricore.dungeon.death.DeathCore;
import com.tricore.dungeon.hud.DungeonHud;
import com.tricore.dungeon.mob.DungeonMobManager;
import com.tricore.dungeon.world.AuthoredRoomPlan;
import com.tricore.dungeon.world.GreyboxGenerator;
import com.tricore.dungeon.world.LayoutGenerator;
import com.tricore.dungeon.world.RoomLibrary;
import com.tricore.dungeon.world.RoomPaster;
import com.tricore.dungeon.world.RoomRouteGenerator;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The central owner of every dungeon instance ({@code dungeons-design.md} §4 / roadmap P3): the <b>single</b>
 * ticker, the {@link SlotPool}, the instance registry, and the {@link DungeonService} implementation. It creates
 * runs (acquire slot → paste greybox → confine → activate), tears them down reliably (CLEANING air-fill → free
 * slot → DESTROYED), and on boot {@link #reconcile()}s crash orphans so a slot is never left dirty (the fix for
 * the Monument-boss orphan bug, by construction).
 *
 * <p>Instance-spawned entities are stamped with {@link #instanceKey} so teardown/reconcile can purge them with no
 * global scan beyond the dungeon world. Geometry (slot grid) is fixed at construct time; other dials re-read on
 * reload. The world itself is bootstrapped by {@link DungeonModule} (LOCK #1) and re-resolved here on demand.
 */
public final class DungeonManager implements DungeonService {

    /** Y band for slots in the void world (roadmap P3: Y 64→192). */
    private static final int SLOT_BASE_Y = 64;
    private static final int SLOT_HEIGHT = 128;
    /** Authored-route attempts (fresh seed each) before a run is declared un-routable — a dense layout usually routes on
     * a retry, so one unlucky seed never forces a NOT-READY failure (or, in dev, a greybox fallback). */
    private static final int AUTHORED_ROUTE_ATTEMPTS = 6;

    private final JavaPlugin plugin;
    private final NamespacedKey instanceKey;
    private final File activeFile;
    private final RoomPaster paster;
    private final RoomLibrary roomLibrary;
    private final java.util.Random seeds = new java.util.Random();

    // Combat subsystems (injected by DungeonModule; the central ticker drives them — single-ticker discipline).
    private DungeonMobManager mobs;
    private DeathCore deathCore;
    private DungeonHud hud;
    private long tickCount;

    private final Map<UUID, DungeonInstance> byId = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> playerToInstance = new ConcurrentHashMap<>();
    /** instanceId → its in-flight greybox build handle, so a teardown during CREATING can cancel the paste. */
    private final Map<UUID, RoomPaster.PasteHandle> builds = new ConcurrentHashMap<>();
    /** instanceId → the caller's abort action (e.g. key refund), run once iff the run is torn down before ACTIVE. */
    private final Map<UUID, Runnable> abortActions = new ConcurrentHashMap<>();
    /** Players the engine itself is teleporting right now — the only teleports the lockdown layer exempts. */
    private final Set<UUID> managedTeleports = ConcurrentHashMap.newKeySet();

    private volatile DifficultyRegistry difficulties;
    private volatile SlotPool slots;

    private String worldName;
    private int maxConcurrent;
    private int blocksPerTick;
    private boolean preloadChunks;
    private int maxLifetimeMinutes;
    private volatile String roomsMode; // authored (default, production) | auto (dev: authored-else-greybox) | greybox (dev)

    private BukkitTask ticker;

    public DungeonManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.instanceKey = new NamespacedKey(plugin, "dungeon_instance");
        this.activeFile = new File(plugin.getDataFolder(), "data/dungeons-active.yml");
        this.paster = new RoomPaster(plugin);
        this.roomLibrary = new RoomLibrary(plugin);
        applyConfig(); // reads dials + roomsMode and scans the authored NBT room library (greybox fallback until assets ship)
    }

    // ------------------------------------------------------------------ config

    /** (Re)read dials. Slot geometry is only rebuilt when no instances are live (changing it mid-run is unsafe). */
    public void applyConfig() {
        var cfg = plugin.getConfig();
        this.worldName = cfg.getString("dungeon.world", "dungeon");
        this.maxConcurrent = Math.max(1, cfg.getInt("dungeon.max-concurrent", 16));
        this.blocksPerTick = Math.max(256, cfg.getInt("dungeon.paste.blocks-per-tick", 4000));
        this.preloadChunks = cfg.getBoolean("dungeon.paste.preload-chunks", true);
        this.maxLifetimeMinutes = Math.max(1, cfg.getInt("dungeon.max-lifetime-minutes", 40));
        // Production default 'authored' — authored rooms only; a not-READY family or un-routable layout FAILS the run
        // (never a silent greybox substitution). 'auto'/'greybox' re-enable greybox for DEV only. See greyboxAllowed().
        this.roomsMode = cfg.getString("dungeon.rooms.mode", "authored");
        this.difficulties = DifficultyRegistry.load(cfg); // reads dungeon.difficulty + dungeon.reward.rolls from root
        if (roomLibrary != null) {
            roomLibrary.scan(); // (re)load authored rooms on construct + on /reload
            // Fail LOUD, not silent: in production (greybox disabled) authored rooms are mandatory. If the shared
            // universal pool did not load, EVERY family is NOT READY and every run will be refused — surface that as
            // SEVERE so an operator sees it at boot instead of via player complaints.
            if (!greyboxAllowed() && roomLibrary.sharedTemplateCount() == 0) {
                plugin.getLogger().severe("[Dungeon] rooms.mode=" + roomsMode + " but NO authored rooms loaded (shared "
                        + "universal pool is empty) — EVERY dungeon run will be REFUSED. Put the authored NBTs in "
                        + "<world>/generated/tricore/structure(s)/ or plugins/TriCore/dungeons/structure/, then /reload. "
                        + "(Set dungeon.rooms.mode: auto to allow the greybox fallback for DEV.)");
            }
        }
        if (slots == null || byId.isEmpty()) {
            int spacing = Math.max(1, cfg.getInt("dungeon.slot.spacing", 1024));
            int size = Math.max(1, cfg.getInt("dungeon.slot.size", 512));
            int grid = Math.max(1, cfg.getInt("dungeon.slot.grid-width", 8));
            this.slots = new SlotPool(grid, spacing, size, SLOT_BASE_Y, SLOT_HEIGHT);
        }
    }

    public DifficultyRegistry difficulties() {
        return difficulties;
    }

    // ------------------------------------------------------------------ ticker

    /** Inject the combat subsystems the central ticker drives (called once by {@link DungeonModule}). */
    public void setCombat(DungeonMobManager mobs, DeathCore deathCore, DungeonHud hud) {
        this.mobs = mobs;
        this.deathCore = deathCore;
        this.hud = hud;
    }

    /** Start the single central ticker (idempotent). Runs every tick; slow duties gate on {@code tick % 20}. */
    public void start() {
        if (ticker != null) return;
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    public void stop() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
    }

    private void tick() {
        tickCount++;
        // Isolate boss ticking: a throw in one boss/instance must never starve every other run's revive/wipe/timeout.
        if (mobs != null) {
            try {
                mobs.tickBosses(); // fine cadence — boss mechanics/telegraphs (per-boss isolation is inside tickBosses)
            } catch (Throwable t) {
                plugin.getLogger().warning("[Dungeon] boss tick threw: " + t);
            }
            try {
                mobs.tickAbilities(); // fine cadence — room-mob abilities/telegraphs (isolated from the boss tick)
            } catch (Throwable t) {
                plugin.getLogger().warning("[Dungeon] mob-ability tick threw: " + t);
            }
            try {
                mobs.tickGeofence(); // fine cadence — keep every room mob inside its own room (targeting + leash)
            } catch (Throwable t) {
                plugin.getLogger().warning("[Dungeon] mob-geofence tick threw: " + t);
            }
        }
        if (tickCount % 20 != 0) return;       // everything below is 1 Hz
        long now = System.currentTimeMillis();
        long maxAge = maxLifetimeMinutes * 60_000L;
        for (DungeonInstance inst : new ArrayList<>(byId.values())) {
            if (!inst.state().isLive()) continue;
            try {
                if (mobs != null) mobs.updateProgression(inst);   // may spawn rooms / promote ACTIVE→BOSS
                if (deathCore != null) deathCore.tick(inst);       // revive timers + wipe check (may teardown)
                if (hud != null) hud.update(inst);
                if (inst.state().isLive() && inst.ageMillis(now) > maxAge) {
                    plugin.getLogger().warning("[Dungeon] instance " + inst.id() + " (" + inst.dungeonId()
                            + ") exceeded max-lifetime " + maxLifetimeMinutes + "m — force-failing.");
                    teardown(inst, true);
                }
            } catch (Throwable t) {
                // One run's per-tick failure is contained here so it can never break the others (or the ticker).
                plugin.getLogger().warning("[Dungeon] tick failed for instance " + inst.id() + ": " + t);
            }
        }
    }

    // ------------------------------------------------------------------ world

    /** The void dungeon world if loaded, else null (bootstrapped by {@link DungeonModule}). */
    @Nullable
    public World world() {
        return Bukkit.getWorld(worldName);
    }

    public String worldName() {
        return worldName;
    }

    // ------------------------------------------------------------------ create / teardown

    /** The outcome of a create attempt — success carries the instance, failure carries a reason for the caller. */
    public record CreateResult(@Nullable DungeonInstance instance, @Nullable String failure) {
        public boolean ok() {
            return instance != null;
        }

        static CreateResult fail(String why) {
            return new CreateResult(null, why);
        }

        static CreateResult ok(DungeonInstance i) {
            return new CreateResult(i, null);
        }
    }

    /** Convenience create with no abort action (the admin harness path — no key to refund). */
    public CreateResult createInstance(String dungeonId, DifficultyDef difficulty, List<Player> party) {
        return createInstance(dungeonId, difficulty, party, null);
    }

    /**
     * Create a run: acquire a slot, reserve the party, paste the greybox arena, then confine + activate the party
     * once the paste completes. Returns immediately (CREATING); the party is teleported in on the paste's completion
     * callback. Party members are bound to the instance <b>synchronously</b> here (not only after the paste) so a
     * second concurrent create can never place a player into two runs. {@code onAbort} (nullable) runs exactly once
     * iff the run is torn down before it reaches ACTIVE (e.g. the world unloads mid-paste, or an admin ends it) — the
     * caller uses it to refund a consumed key, honouring "never eat a key on a failed run".
     */
    public CreateResult createInstance(String dungeonId, DifficultyDef difficulty, List<Player> party,
                                       @Nullable Runnable onAbort) {
        World world = world();
        if (world == null) return CreateResult.fail("the dungeon world is not loaded");
        if (difficulty == null) return CreateResult.fail("unknown difficulty");
        DungeonDefinition def = definitionOf(dungeonId);
        if (def == null) return CreateResult.fail("unknown dungeon '" + dungeonId + "'");
        // Reservation guard — closes the CREATING-window TOCTOU for BOTH the player command and the admin harness.
        if (party != null) {
            for (Player p : party) {
                if (p != null && instanceOf(p) != null) return CreateResult.fail(p.getName() + " is already in a dungeon");
            }
        }
        if (byId.size() >= maxConcurrent) return CreateResult.fail("all " + maxConcurrent + " instance slots are in use");
        Optional<InstanceSlot> slot = slots.acquire();
        if (slot.isEmpty()) return CreateResult.fail("no free slot in the grid");

        long seed = seeds.nextLong();
        DungeonLayout layout = LayoutGenerator.plan(def, difficulty, seed);

        // Room geometry: PRODUCTION uses the hand-authored NBT rooms (the shared universal set + the family boss arena
        // make every family routable). We try several seeds so one unlucky dense layout can't sink a run. Greybox is a
        // DEV/DEBUG fallback ONLY — enabled by dungeon.rooms.mode ('greybox' forces it, legacy 'auto' permits it). In
        // the default 'authored' mode we NEVER silently substitute greybox: a family whose required boss arena or shared
        // room set is missing/corrupt (not READY), or a layout that cannot be routed, FAILS the run instead of pasting
        // placeholder boxes.
        boolean forceGreybox = "greybox".equalsIgnoreCase(roomsMode);
        boolean greyboxAllowed = greyboxAllowed();
        RoomRouteGenerator.Result route = null;
        if (!forceGreybox && shouldAttemptAuthored(def)) {
            for (int attempt = 0; attempt < AUTHORED_ROUTE_ATTEMPTS; attempt++) {
                RoomRouteGenerator.Result r = RoomRouteGenerator.generate(layout, roomLibrary, def, slot.get(), worldName);
                if (r != null && r.ok()) {
                    route = r;
                    break;
                }
                // Reseed the layout and retry — a fresh (usually less dense) layout almost always routes.
                seed = seeds.nextLong();
                layout = LayoutGenerator.plan(def, difficulty, seed);
            }
            if (route == null) {
                plugin.getLogger().warning("[Dungeon] authored routing failed for '" + def.id() + "' after "
                        + AUTHORED_ROUTE_ATTEMPTS + " attempt(s)"
                        + (greyboxAllowed ? " — using greybox (dev mode '" + roomsMode + "')." : "."));
            }
        }
        boolean authored = route != null;

        // Never silently greybox in production: if authored is unavailable and greybox is not explicitly enabled, refuse
        // the run (P0 greybox policy). The family is either NOT READY (assets missing/corrupt) or this attempt failed.
        if (!authored && !greyboxAllowed) {
            slots.release(slot.get());
            return CreateResult.fail(shouldAttemptAuthored(def)
                    ? "dungeon '" + def.id() + "' could not be routed from its authored rooms right now — please try again"
                    : "dungeon '" + def.id() + "' is NOT READY: authored rooms are unavailable (the required boss arena or "
                      + "the shared authored room set is missing/corrupt). Greybox is dev-only (dungeon.rooms.mode="
                      + roomsMode + ").");
        }

        RoomPaster.Region region;
        RoomPaster.BlockPlan plan;
        double[] sp;
        if (authored) {
            region = route.union();
            plan = new AuthoredRoomPlan(region, route.rooms());   // snapshot structures → rotated, marker-stripped plan
            sp = route.spawn();
        } else {
            region = GreyboxGenerator.layoutRegion(slot.get(), worldName, layout.size());
            if (GreyboxGenerator.footprintWidth(layout.size()) > slot.get().footprint()) {
                slots.release(slot.get());
                return CreateResult.fail("layout (" + layout.size() + " rooms) does not fit the slot footprint");
            }
            plan = GreyboxGenerator.layoutPlan(layout);
            sp = GreyboxGenerator.entranceSpawn(region);
        }

        UUID id = UUID.randomUUID();
        DungeonInstance inst = new DungeonInstance(id, def.id(), difficulty, slot.get(), worldName,
                System.currentTimeMillis());
        inst.setLayout(layout);
        inst.setLives(livesFor(difficulty));
        inst.setArenaRegion(region);
        inst.setSpawn(sp[0], sp[1], sp[2]);
        if (authored) {
            // Expose the extracted markers + per-room AABBs so the combat layer drives marker-anchored spawns / AABB
            // progression on the authored path. (The code-catalog templates carry no markers, so DungeonMobManager
            // spawns mobs/boss/chest from the per-room AABBs — the greybox roomCenter is only a defensive fallback.)
            inst.setAuthored(true);
            inst.setPlacedMarkers(route.markersByRoom());
            inst.setRoomBounds(route.roomAabbs());
        }
        byId.put(id, inst);
        persistActive(inst);

        // Bind the party NOW (not in onArenaBuilt) so the "already in a dungeon" guard sees a still-CREATING run.
        if (party != null) {
            for (Player p : party) {
                if (p == null) continue;
                inst.addMember(p.getUniqueId());
                playerToInstance.put(p.getUniqueId(), id);
            }
        }
        if (onAbort != null) abortActions.put(id, onAbort);

        RoomPaster.PasteHandle handle = paster.build(world, region, plan,
                blocksPerTick, preloadChunks, result -> onArenaBuilt(inst));
        builds.put(id, handle);
        return CreateResult.ok(inst);
    }

    /** The definition for {@code dungeonId} — canon builtin for now (per-dungeon YAML overlay lands in P5). */
    @Nullable
    public DungeonDefinition definitionOf(String dungeonId) {
        return DungeonDefinition.defaultFor(dungeonId);
    }

    /** The hand-authored room library (empty families report WAITING-FOR-ROOM-ASSETS). */
    public RoomLibrary roomLibrary() {
        return roomLibrary;
    }

    /**
     * Whether an authored route should be attempted for {@code def}: not forced to greybox by config, and the family is
     * READY — it has ≥1 template for every {@link RoomType} a run could contain (its own boss arena + the shared
     * universal room set together cover every required type). When NOT ready this returns false; in production
     * ({@link #greyboxAllowed()} false) the run is then refused rather than greyboxed.
     */
    private boolean shouldAttemptAuthored(DungeonDefinition def) {
        if (roomLibrary == null || def == null) return false;
        if ("greybox".equalsIgnoreCase(roomsMode)) return false; // dev/force-fallback
        return roomLibrary.isComplete(def.id(), RoomRouteGenerator.requiredTypes(def, difficulties));
    }

    /**
     * Whether the procedural greybox fallback may be used at all. Greybox is a DEV/DEBUG aid: it is permitted only in
     * {@code dungeon.rooms.mode: greybox} (force greybox everywhere) or the legacy permissive {@code auto}
     * (authored-if-READY, else greybox). The production default {@code authored} returns false — a not-READY family or an
     * un-routable layout FAILS the run instead of silently pasting placeholder boxes.
     */
    public boolean greyboxAllowed() {
        return "greybox".equalsIgnoreCase(roomsMode) || "auto".equalsIgnoreCase(roomsMode);
    }

    /** The configured room mode ({@code authored} / {@code auto} / {@code greybox}) — surfaced by {@code validate}. */
    public String roomsMode() {
        return roomsMode;
    }

    /**
     * Headless route generation for {@code /tricore dungeon preview|validate}: builds a synthetic slot from the
     * configured slot size and runs the route generator without acquiring a real slot or touching the world. Returns
     * a failure Result (never throws / never pastes) when the family is not READY or a seed cannot be routed.
     */
    public RoomRouteGenerator.Result previewRoute(DungeonDefinition def, DifficultyDef difficulty, long seed) {
        if (def == null) return RoomRouteGenerator.Result.fail("unknown dungeon");
        if (difficulty == null) return RoomRouteGenerator.Result.fail("unknown difficulty");
        if (roomLibrary == null) return RoomRouteGenerator.Result.fail("room library not initialised");
        Set<RoomType> required = RoomRouteGenerator.requiredTypes(def, difficulties);
        if (!roomLibrary.isComplete(def.id(), required)) {
            return RoomRouteGenerator.Result.fail("family '" + def.id() + "' is not READY (missing authored templates for "
                    + roomLibrary.missingTypes(def.id(), required) + ")");
        }
        DungeonLayout layout = LayoutGenerator.plan(def, difficulty, seed);
        int size = Math.max(1, plugin.getConfig().getInt("dungeon.slot.size", 512));
        InstanceSlot synthetic = new InstanceSlot(0, 0, 0, SLOT_BASE_Y, 0, size, SLOT_HEIGHT);
        return RoomRouteGenerator.generate(layout, roomLibrary, def, synthetic, worldName);
    }

    /** Shared-lives pool for a run: {@code dungeon.death.lives.<difficulty>}, defaulting to the canon value. */
    private int livesFor(DifficultyDef d) {
        return Math.max(1, plugin.getConfig().getInt("dungeon.death.lives." + d.id(), d.lives()));
    }

    /** After the greybox paste completes: WAITING → teleport the party in + confine → ACTIVE. */
    private void onArenaBuilt(DungeonInstance inst) {
        builds.remove(inst.id()); // the build is finished — its cancel handle is spent
        if (byId.get(inst.id()) != inst || inst.state() != InstanceState.CREATING) return; // aborted/torn down mid-paste
        World world = world();
        if (world == null) {
            teardown(inst, true); // world unloaded mid-paste — abort (teardown runs the key-refund action)
            return;
        }
        inst.transitionTo(InstanceState.WAITING);
        Location spawn = inst.spawnLocation(world);
        boolean anyOnline = false;
        for (UUID pid : inst.members()) {
            Player p = Bukkit.getPlayer(pid);
            if (p == null || !p.isOnline()) continue;
            anyOnline = true;
            playerToInstance.put(pid, inst.id()); // re-assert the create-time reservation
            if (spawn != null) managedTeleport(p, spawn);
        }
        if (!anyOnline) { // everyone disconnected during the paste — don't leak the slot on an empty run
            teardown(inst, false);
            return;
        }
        abortActions.remove(inst.id()); // reached ACTIVE — the key stays consumed (no refund)
        inst.transitionTo(InstanceState.ACTIVE);
    }

    /** Force a run to the boss room/state (admin harness). Returns false if the transition is illegal. */
    public boolean forceBoss(DungeonInstance inst) {
        return inst != null && inst.transitionTo(InstanceState.BOSS);
    }

    /** Mark a run COMPLETED (must be in BOSS) — award commit hooks land here in P5/P6. */
    public boolean complete(DungeonInstance inst) {
        return inst != null && inst.transitionTo(InstanceState.COMPLETED);
    }

    /**
     * Tear a run down: fail it if it is still live, teleport members out + unregister, purge instance-tagged
     * entities, then air-fill the arena and return the slot to the pool (→ DESTROYED). Idempotent — a second call
     * on an already-cleaning/destroyed instance is a no-op.
     */
    public void teardown(DungeonInstance inst, boolean failed) {
        if (inst == null) return;
        InstanceState s = inst.state();
        if (s == InstanceState.CLEANING || s == InstanceState.DESTROYED) return;
        // Cancel any in-flight greybox build FIRST, so it can never write blocks into a slot we are about to free.
        RoomPaster.PasteHandle build = builds.remove(inst.id());
        if (build != null) build.cancel();
        // If this run never reached ACTIVE, run the caller's abort action exactly once (e.g. refund the key).
        Runnable abort = abortActions.remove(inst.id());
        if (abort != null) {
            try {
                abort.run();
            } catch (Throwable t) {
                plugin.getLogger().warning("[Dungeon] abort action for instance " + inst.id() + " threw: " + t);
            }
        }
        if (failed && s.isLive()) inst.transitionTo(InstanceState.FAILED);
        if (!inst.transitionTo(InstanceState.CLEANING)) {
            // COMPLETED→CLEANING and FAILED→CLEANING are legal; if we somehow can't, force-log and bail safely.
            plugin.getLogger().warning("[Dungeon] cannot CLEAN instance " + inst.id() + " from state " + inst.state());
            return;
        }
        if (mobs != null) mobs.forgetInstance(inst); // despawn the boss (room mobs go via the tagged-entity purge)
        if (hud != null) hud.remove(inst);
        evictMembers(inst);
        purgeEntities(inst.id());

        World world = world();
        RoomPaster.Region arena = inst.arenaRegion();
        Runnable finish = () -> {
            slots.release(inst.slot());
            byId.remove(inst.id());
            removeActive(inst.id());
            inst.transitionTo(InstanceState.DESTROYED);
        };
        if (world != null && arena != null) {
            paster.clear(world, arena, blocksPerTick, preloadChunks, r -> finish.run());
        } else {
            finish.run();
        }
    }

    /**
     * A single player leaves their run (sanctioned exit): unregister + teleport them out, and tear the run down if
     * no members remain. Returns false if they were not in a run.
     */
    public boolean leaveInstance(Player player) {
        DungeonInstance inst = instanceOf(player);
        if (inst == null) return false;
        UUID id = player.getUniqueId();
        playerToInstance.remove(id, inst.id());
        inst.removeMember(id);
        inst.reviveFromDowned(id);
        if (deathCore != null) deathCore.clear(player);
        Location exit = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0).getSpawnLocation();
        if (exit != null && isDungeonWorld(player.getWorld())) managedTeleport(player, exit);
        if (inst.members().isEmpty()) teardown(inst, false);
        return true;
    }

    /**
     * A member disconnects mid-run (not via {@code /dungeon leave}): reset their downed/invulnerable state (so they
     * can never relog with persisted god-mode), drop them from the run, and tear the run down if no online member
     * remains — so an abandoned run never pins its slot until the max-lifetime backstop. Called on PlayerQuit.
     */
    public void handleQuit(Player player) {
        if (player == null) return;
        DungeonInstance inst = instanceOf(player);
        if (inst == null) return;
        UUID id = player.getUniqueId();
        if (deathCore != null) deathCore.clear(player); // clears invulnerable + downed effects before the save
        inst.reviveFromDowned(id);
        inst.removeMember(id);
        playerToInstance.remove(id, inst.id());
        if (inst.state().isLive() && onlineMemberCount(inst) == 0) teardown(inst, false);
    }

    /**
     * A player logs in inside the dungeon world with no live run bound to them (e.g. their run ended while they were
     * offline): relocate them to the main-world spawn and clear any leaked downed/invulnerable state, so they never
     * spawn into an air-filled arena and fall into the void, or return with persisted invulnerability.
     */
    public void handleJoin(Player player) {
        if (player == null) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || !isDungeonWorld(player.getWorld()) || instanceOf(player) != null) return;
            if (player.hasPermission("tricore.dungeon.bypass")) return; // admins may be running a spike test here
            if (deathCore != null) deathCore.clear(player);
            Location exit = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0).getSpawnLocation();
            if (exit != null) managedTeleport(player, exit);
            player.sendMessage("§c[Dungeon] Your dungeon run has ended — returning you to spawn.");
        });
    }

    /** Teleport every member of {@code inst} back to the main-world spawn and drop the player→instance mapping. */
    private void evictMembers(DungeonInstance inst) {
        Location exit = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0).getSpawnLocation();
        for (UUID pid : inst.members()) {
            playerToInstance.remove(pid, inst.id());
            Player p = Bukkit.getPlayer(pid);
            if (p == null) continue;
            if (deathCore != null) deathCore.clear(p); // strip any downed effects/invuln before they leave
            if (p.isOnline() && exit != null && isDungeonWorld(p.getWorld())) managedTeleport(p, exit);
        }
    }

    /** Number of still-online, not-OUT members of {@code inst} (used to decide teardown-on-abandon). */
    private int onlineMemberCount(DungeonInstance inst) {
        int n = 0;
        for (UUID pid : inst.members()) {
            Player p = Bukkit.getPlayer(pid);
            if (p != null && p.isOnline() && !inst.isOut(pid)) n++;
        }
        return n;
    }

    /**
     * Perform a teleport the lockdown layer must treat as sanctioned (spawn-in / eviction / leave / relocate). The
     * player's id is flagged only for the duration of the synchronous {@code teleport} call — the lockdown
     * {@code PlayerTeleportEvent} handler fires inside it and checks {@link #isManagedTeleport}, so no other plugin's
     * teleport is ever exempted (that was the containment hole where a menu-GUI warp could smuggle a player out).
     */
    private void managedTeleport(Player p, Location to) {
        UUID id = p.getUniqueId();
        managedTeleports.add(id);
        try {
            p.teleport(to);
        } finally {
            managedTeleports.remove(id);
        }
    }

    /** True while the engine itself is teleporting this player — the only teleport the lockdown layer allows out. */
    public boolean isManagedTeleport(UUID playerId) {
        return playerId != null && managedTeleports.contains(playerId);
    }

    // ------------------------------------------------------------------ entity tagging / purge

    /** The PDC key stamped on instance-spawned entities (mobs/boss/adds) — shared with the boss + mob manager. */
    public NamespacedKey instanceKey() {
        return instanceKey;
    }

    /** Stamp {@code entity} as belonging to {@code inst} so teardown/reconcile can purge it (used by P5 mob spawns). */
    public void tagEntity(DungeonInstance inst, Entity entity) {
        if (inst == null || entity == null) return;
        entity.getPersistentDataContainer().set(instanceKey, PersistentDataType.STRING, inst.id().toString());
    }

    /** Remove every entity in the dungeon world tagged for {@code instanceId} (null = every tagged entity — reconcile). */
    private void purgeEntities(@Nullable UUID instanceId) {
        World world = world();
        if (world == null) return;
        String match = instanceId == null ? null : instanceId.toString();
        for (Entity e : world.getEntities()) {
            if (e instanceof Player) continue;
            String tag = e.getPersistentDataContainer().get(instanceKey, PersistentDataType.STRING);
            if (tag == null) continue;
            if (match == null || match.equals(tag)) e.remove();
        }
    }

    // ------------------------------------------------------------------ reconcile (boot orphan purge)

    /**
     * Boot recovery: air-fill every arena recorded in {@code data/dungeons-active.yml} (runs a crash left behind),
     * purge all instance-tagged entities in the dungeon world, then clear the record + free every slot. With the
     * RAM registry empty at boot this leaves the void world clean — no orphan blocks/mobs, no leaked slots.
     */
    public void reconcile() {
        World world = world();
        if (world == null) {
            plugin.getLogger().info("[Dungeon] reconcile skipped — dungeon world not loaded yet.");
            return;
        }
        purgeEntities(null);
        int cleaned = 0;
        if (activeFile.exists()) {
            YamlConfiguration yml = YamlConfiguration.loadConfiguration(activeFile);
            var section = yml.getConfigurationSection("instances");
            if (section != null) {
                for (String key : section.getKeys(false)) {
                    var s = section.getConfigurationSection(key);
                    if (s == null || !worldName.equals(s.getString("world"))) continue;
                    RoomPaster.Region r = new RoomPaster.Region(worldName,
                            s.getInt("minX"), s.getInt("minY"), s.getInt("minZ"),
                            s.getInt("maxX"), s.getInt("maxY"), s.getInt("maxZ"));
                    // Reserve the orphan's slot cell for the whole air-fill so a new run can't acquire it and paste
                    // into a region still being cleared. The record + slot survive until THIS clear completes.
                    int gx = s.getInt("gridX", -1), gz = s.getInt("gridZ", -1);
                    final InstanceSlot claimed = (gx >= 0 && gz >= 0) ? slots.claim(gx, gz).orElse(null) : null;
                    final String recordKey = key;
                    paster.clear(world, r, blocksPerTick, preloadChunks, res -> {
                        if (claimed != null) slots.release(claimed);
                        removeActive(recordKey); // drop the record only once the arena is actually air-filled
                    });
                    cleaned++;
                }
            }
        }
        if (cleaned > 0) plugin.getLogger().info("[Dungeon] reconcile: air-filling " + cleaned + " orphaned arena(s).");
    }

    // ------------------------------------------------------------------ active-instance persistence (crash safety)

    private void persistActive(DungeonInstance inst) {
        YamlConfiguration yml = activeFile.exists() ? YamlConfiguration.loadConfiguration(activeFile) : new YamlConfiguration();
        RoomPaster.Region r = inst.arenaRegion();
        if (r == null) return;
        String base = "instances." + inst.id();
        yml.set(base + ".world", r.world());
        yml.set(base + ".dungeon", inst.dungeonId());
        yml.set(base + ".gridX", inst.slot().gridX()); // so reconcile can re-claim the exact slot cell during air-fill
        yml.set(base + ".gridZ", inst.slot().gridZ());
        yml.set(base + ".minX", r.minX());
        yml.set(base + ".minY", r.minY());
        yml.set(base + ".minZ", r.minZ());
        yml.set(base + ".maxX", r.maxX());
        yml.set(base + ".maxY", r.maxY());
        yml.set(base + ".maxZ", r.maxZ());
        writeActive(yml);
    }

    private void removeActive(UUID id) {
        removeActive(id.toString());
    }

    private void removeActive(String key) {
        if (!activeFile.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(activeFile);
        yml.set("instances." + key, null);
        writeActive(yml);
    }

    private void writeActive(YamlConfiguration yml) {
        try {
            File dir = activeFile.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            yml.save(activeFile);
        } catch (IOException e) {
            plugin.getLogger().warning("[Dungeon] could not save " + activeFile.getName() + ": " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ shutdown

    /** On module disable: stop the ticker, evict everyone, purge tagged entities. Blocks are left for boot reconcile. */
    public void shutdown() {
        stop();
        for (DungeonInstance inst : new ArrayList<>(byId.values())) {
            if (mobs != null) mobs.forgetInstance(inst); // despawn bosses + their bars
            if (hud != null) hud.remove(inst);
            evictMembers(inst);
        }
        purgeEntities(null);
        // byId + the active-file are intentionally kept so boot reconcile air-fills any arenas we did not clean.
    }

    // ------------------------------------------------------------------ lookups

    public List<DungeonInstance> activeInstances() {
        return new ArrayList<>(byId.values());
    }

    @Nullable
    public DungeonInstance instanceById(UUID id) {
        return id == null ? null : byId.get(id);
    }

    /** Snapshot of every currently-live run (state {@code isLive()}). Used by the central room-mob geofence tick. */
    public java.util.List<DungeonInstance> liveInstances() {
        java.util.List<DungeonInstance> out = new ArrayList<>();
        for (DungeonInstance inst : byId.values()) {
            if (inst.state().isLive()) out.add(inst);
        }
        return out;
    }

    @Nullable
    public DungeonInstance instanceOf(@Nullable Player player) {
        if (player == null) return null;
        UUID iid = playerToInstance.get(player.getUniqueId());
        return iid == null ? null : byId.get(iid);
    }

    /** The instance a tagged (non-player) entity belongs to — used by the geofence to contain mobs. */
    @Nullable
    public DungeonInstance instanceOfEntity(@Nullable Entity entity) {
        if (entity == null) return null;
        String tag = entity.getPersistentDataContainer().get(instanceKey, PersistentDataType.STRING);
        if (tag == null) return null;
        try {
            return byId.get(UUID.fromString(tag));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ DungeonService

    @Override
    public boolean isDungeonWorld(@Nullable World world) {
        return world != null && world.getName().equals(worldName);
    }

    @Override
    public boolean isInDungeon(@Nullable Player player) {
        DungeonInstance inst = instanceOf(player);
        return inst != null && inst.state().isLive();
    }

    @Override
    @Nullable
    public String dungeonIdOf(@Nullable Player player) {
        DungeonInstance inst = instanceOf(player);
        return inst == null ? null : inst.dungeonId();
    }

    @Override
    @Nullable
    public String difficultyOf(@Nullable Player player) {
        DungeonInstance inst = instanceOf(player);
        return inst == null || inst.difficulty() == null ? null : inst.difficulty().id();
    }
}
