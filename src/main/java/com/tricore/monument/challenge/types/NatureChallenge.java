package com.tricore.monument.challenge.types;

import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.challenge.RelicChallenge;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import io.papermc.paper.event.entity.EntityMoveEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Relic of Nature — <b>The Living World</b>. Admins configure a Sanctuary region; the server must bring a set
 * of living creatures into it. Each required species is marked (stickily) the first time a living one is seen
 * inside the Sanctuary; when all species have been gathered the relic is awarded. Efficient: a slow timer does
 * one bounded entity scan of the region, and stops once complete.
 */
public final class NatureChallenge implements RelicChallenge, Listener {

    public static final String RELIC = "nature";
    private static final String KEY = "species";

    private static final List<String> DEFAULT_SPECIES = List.of(
            "FROG", "AXOLOTL", "CAMEL", "SNIFFER", "PANDA", "GOAT", "FOX", "TURTLE", "ALLAY");

    private final ChallengeManager cm;
    private final NamespacedKey residentKey;
    private final Set<UUID> residents = new HashSet<>(); // pacified sanctuary animals (in-memory; PDC-tagged too)
    private BukkitTask task;
    private BukkitTask containTask;
    private boolean registered;
    private RegionResolution cachedRegion; // region memo for the per-move hot path; refreshed by contain()/adopt

    public NatureChallenge(ChallengeManager cm) {
        this.cm = cm;
        this.residentKey = new NamespacedKey(cm.plugin(), "nature_resident");
    }

    @Override
    public String relicId() {
        return RELIC;
    }

    @Override
    public String displayName() {
        return "Nature";
    }

    @Override
    public void enable() {
        boolean pacify = cfgBool("pacify-residents", true);
        if (pacify && !registered) {
            // Containment listeners: EntityMoveEvent (boundary block), EntityRemoveEvent (prune dead residents),
            // EntitiesLoadEvent (re-adopt residents whose chunk loads after boot). Only when containment is on.
            Bukkit.getPluginManager().registerEvents(this, cm.plugin());
            registered = true;
        }
        if (pacify && containTask == null) {
            adoptExistingResidents(); // re-track animals gathered in a previous server session so containment resumes
            int cInterval = Math.max(5, cfgInt("containment-interval-ticks", 20));
            // Containment runs for the LIFE of the challenge — including AFTER completion — so gathered animals
            // never wander off once the relic is won. Only the (heavier) species scan stops on completion.
            containTask = Bukkit.getScheduler().runTaskTimer(cm.plugin(), this::contain, cInterval, cInterval);
        }
        if (!isObjectiveComplete() && task == null) {
            int interval = Math.max(20, cfgInt("check-interval-ticks", 60));
            task = Bukkit.getScheduler().runTaskTimer(cm.plugin(), this::sample, interval, interval);
        }
    }

    @Override
    public void disable() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (containTask != null) {
            containTask.cancel();
            containTask = null;
        }
        if (registered) {
            HandlerList.unregisterAll(this);
            registered = false;
        }
        cachedRegion = null;
        residents.clear();
    }

    private void sample() {
        if (isObjectiveComplete()) {
            // Stop the species scan, but KEEP containment (containTask + EntityMoveEvent) alive so the gathered
            // animals stay in the Sanctuary forever. (Previously this called disable(), which halted containment
            // and let every resident wander off the instant the relic was completed — the reported bug.)
            if (task != null) {
                task.cancel();
                task = null;
            }
            return;
        }
        RegionResolution rr = resolveRegion();
        if (rr == null) return;

        List<String> required = requiredSpecies();
        String regionId = wgRegionId();
        boolean pacify = cfgBool("pacify-residents", true);
        Player nearby = null;
        boolean changed = false;
        for (Entity e : rr.world().getNearbyEntities(rr.box())) {
            if (!(e instanceof LivingEntity) || e.isDead()) continue;
            if (e instanceof Player p) {
                if (!ChallengeManager.ignore(p)) nearby = p; // spectators don't get completion credit
                continue;
            }
            if (rr.worldguard()) {
                var l = e.getLocation(); // refine the bounding-box scan to the exact WorldGuard region shape
                if (!com.tricore.region.WorldGuardRegions.contains(rr.world(), regionId,
                        l.getBlockX(), l.getBlockY(), l.getBlockZ())) continue;
            }
            String type = e.getType().name();
            if (!required.contains(type)) continue;
            if (pacify) pacify(e); // this required animal now lives here: keep it, calm it, don't let it wander off
            if (cm.progress().addToSet(RELIC, KEY, type)) {
                changed = true;
                cm.announce("<green>✦ The Sanctuary welcomes a <white>" + pretty(type) + "</white>! <gray>("
                        + cm.progress().setSize(RELIC, KEY) + "/" + required.size() + ")");
            }
        }
        if (changed) cm.refreshDisplay(RELIC);
        if (cm.progress().setSize(RELIC, KEY) >= required.size()) {
            cm.onObjectiveComplete(RELIC, nearby);
        }
    }

    // ------------------------------------------------------------------ sanctuary residents (keep them in, calm)

    /** Marks a required animal as a permanent Sanctuary resident: it never despawns and stays here, roaming. */
    private void pacify(Entity e) {
        if (!(e instanceof LivingEntity le)) return;
        le.setPersistent(true);
        le.setRemoveWhenFarAway(false);
        e.getPersistentDataContainer().set(residentKey, PersistentDataType.BYTE, (byte) 1);
        residents.add(e.getUniqueId());
        if (e instanceof Mob mob) mob.setAware(true); // keep it walking around (contained), never frozen
    }

    /** Undoes {@link #pacify}: drops the resident tag and restores normal despawn behaviour. */
    private void unpacify(LivingEntity le) {
        try {
            le.getPersistentDataContainer().remove(residentKey);
            le.setRemoveWhenFarAway(true);
            le.setPersistent(false);
        } catch (Throwable ignored) {
        }
    }

    /** Re-tracks residents left over from a previous server session (PDC-tagged, persisted) so they get contained. */
    private void adoptExistingResidents() {
        RegionResolution rr = resolveRegion();
        if (rr == null) return;
        cachedRegion = rr;
        for (Entity e : rr.world().getEntities()) {
            if (!(e instanceof LivingEntity) || e.isDead()) continue;
            if (e.getPersistentDataContainer().has(residentKey, PersistentDataType.BYTE)) {
                residents.add(e.getUniqueId());
                if (e instanceof Mob mob) mob.setAware(true);
            }
        }
    }

    /** Releases every pacified resident (by PDC tag, not just the in-memory set) so none is left orphaned/immortal. */
    private void unpacifyAll() {
        RegionResolution rr = resolveRegion();
        List<World> worlds = (rr != null) ? List.of(rr.world()) : Bukkit.getWorlds();
        for (World w : worlds) {
            for (Entity e : w.getEntities()) {
                if (e instanceof LivingEntity le
                        && e.getPersistentDataContainer().has(residentKey, PersistentDataType.BYTE)) {
                    unpacify(le);
                }
            }
        }
        residents.clear();
    }

    /**
     * Backstop recall: any resident found fully outside the Sanctuary is deterministically teleported back to a
     * safe in-region point (momentum zeroed so it can't immediately re-cross). The <i>primary</i> containment is
     * {@link #onResidentMove}, which blocks the boundary crossing before it happens; this timer catches what a
     * move event can't — teleports, knockback/pushes, or a chunk reload that left an animal outside.
     */
    private void contain() {
        if (residents.isEmpty()) return;
        RegionResolution rr = resolveRegion();
        cachedRegion = rr; // refresh the memo the per-move handler reads (picks up a region defined after enable)
        if (rr == null) return;
        String regionId = wgRegionId();
        Location home = null;      // resolved lazily — only when a resident actually needs recalling
        boolean homeResolved = false;
        for (UUID id : new ArrayList<>(residents)) {
            Entity e = Bukkit.getEntity(id);
            if (e == null) continue; // in an unloaded chunk — keep tracking; it can't move while unloaded
            if (e.isDead() || !(e instanceof LivingEntity le)) {
                residents.remove(id);
                continue;
            }
            if (le.isLeashed() || le.isInsideVehicle() || !le.getPassengers().isEmpty()) continue; // don't fight players
            if (inRegion(rr, regionId, e.getLocation())) continue;
            if (!homeResolved) { home = homePoint(rr); homeResolved = true; }
            if (home != null) {
                e.teleport(home);
                e.setVelocity(new org.bukkit.util.Vector(0, 0, 0)); // stop it launching straight back out
            }
        }
    }

    /** True when {@code loc} is inside the Sanctuary (the AABB and, for a WorldGuard region, the exact polygon). */
    private boolean inRegion(RegionResolution rr, String regionId, Location loc) {
        return loc.getWorld() != null && loc.getWorld().equals(rr.world())
                && rr.box().contains(loc.getX(), loc.getY(), loc.getZ())
                && (!rr.worldguard() || com.tricore.region.WorldGuardRegions.contains(
                        rr.world(), regionId, loc.getBlockX(), loc.getBlockY(), loc.getBlockZ()));
    }

    /**
     * Primary containment — hard-blocks a resident's step that would take it out of the Sanctuary, so it can never
     * physically leave. This beats random-stroll, tempt-follow, panic and knockback, none of which the old 1 Hz
     * pathfinder nudge could stop. Leashed / ridden animals are exempt so players can still relocate them.
     */
    @EventHandler(ignoreCancelled = true)
    public void onResidentMove(EntityMoveEvent event) {
        if (residents.isEmpty() || !event.hasChangedBlock()) return;
        Entity e = event.getEntity();
        if (!residents.contains(e.getUniqueId())) return;
        if (e instanceof LivingEntity le
                && (le.isLeashed() || le.isInsideVehicle() || !le.getPassengers().isEmpty())) return;
        RegionResolution rr = cachedRegion != null ? cachedRegion : resolveRegion(); // memoised; avoids a WG scan per move
        if (rr == null) return;
        if (!inRegion(rr, wgRegionId(), event.getTo())) event.setCancelled(true);
    }

    /**
     * Prune a resident that is genuinely gone (killed, despawned, discarded, removed by a plugin) — but NOT one
     * whose chunk merely unloaded, which must stay tracked so containment resumes when the chunk reloads. Without
     * this, {@link #contain}'s {@code Bukkit.getEntity(id)==null -> continue} (kept for unloaded chunks) would
     * leak dead residents' UUIDs into the set for the life of the challenge.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onResidentRemoved(EntityRemoveEvent event) {
        if (residents.isEmpty() || event.getCause() == EntityRemoveEvent.Cause.UNLOAD) return;
        residents.remove(event.getEntity().getUniqueId());
    }

    /**
     * Re-adopt PDC-tagged residents when their chunk loads <i>after</i> {@link #enable()} — e.g. after a restart
     * where the Sanctuary sat in unloaded chunks at boot (so the one-shot {@link #adoptExistingResidents} found
     * nothing). Without this, a completed Sanctuary's animals reactivate untracked and wander out. Idempotent
     * (residents is a Set); an AABB chunk-reject keeps it off the hot path for unrelated chunk loads.
     */
    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        if (!cfgBool("pacify-residents", true)) return;
        RegionResolution rr = cachedRegion != null ? cachedRegion : resolveRegion();
        if (rr == null || !event.getWorld().equals(rr.world())) return;
        BoundingBox box = rr.box();
        int cxMin = event.getChunk().getX() << 4, cxMax = cxMin + 15;
        int czMin = event.getChunk().getZ() << 4, czMax = czMin + 15;
        if (cxMax < box.getMinX() || cxMin > box.getMaxX() || czMax < box.getMinZ() || czMin > box.getMaxZ()) return;
        for (Entity e : event.getEntities()) {
            if (!(e instanceof LivingEntity) || e.isDead()) continue;
            if (!e.getPersistentDataContainer().has(residentKey, PersistentDataType.BYTE)) continue;
            residents.add(e.getUniqueId());
            if (e instanceof Mob mob) mob.setAware(true);
        }
    }

    /**
     * A recall point guaranteed to be <b>inside</b> the Sanctuary and on <b>non-suffocating</b> ground. Uses the
     * AABB centre when it is genuinely inside the region, otherwise spirals outward for a contained column (matters
     * for non-cuboid WorldGuard regions whose bounding-box centre falls outside the polygon), then scans that column
     * top-down for a stand-able gap. Returns null when no safe in-region point exists — callers then leave the
     * animal where it is rather than teleporting it into rock or outside the region (which would loop forever).
     */
    private Location homePoint(RegionResolution rr) {
        World w = rr.world();
        BoundingBox box = rr.box();
        String regionId = wgRegionId();
        int minX = (int) box.getMinX(), maxX = (int) box.getMaxX() - 1;
        int minZ = (int) box.getMinZ(), maxZ = (int) box.getMaxZ() - 1;
        int minY = (int) box.getMinY(), maxY = (int) box.getMaxY() - 1;
        int cx = (int) Math.floor(box.getCenterX());
        int cz = (int) Math.floor(box.getCenterZ());
        int[] col = interiorColumn(rr, regionId, cx, cz, minX, maxX, minZ, maxZ);
        if (col == null) return null;
        Integer y = safeY(w, col[0], col[1], minY, maxY);
        if (y == null) {
            // No clean stand-able gap in that column — fall back to the surface height clamped INTO the region's
            // Y band, so containment is never silently disabled just because the centre column is awkward
            // (water, foliage, a cliff). Guarantees a non-null recall point for any real region.
            int hy = w.getHighestBlockYAt(col[0], col[1]) + 1;
            y = Math.max(minY, Math.min(maxY, hy));
        }
        return new Location(w, col[0] + 0.5, y, col[1] + 0.5);
    }

    /** Finds an (x,z) column inside the region: the centre if contained, else the nearest contained ring block. */
    private int[] interiorColumn(RegionResolution rr, String regionId,
                                 int cx, int cz, int minX, int maxX, int minZ, int maxZ) {
        if (!rr.worldguard() || columnInside(rr, regionId, cx, cz)) return new int[]{cx, cz};
        int maxR = Math.max(maxX - minX, maxZ - minZ);
        for (int r = 1; r <= maxR; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue; // walk only the ring at radius r
                    int x = cx + dx, z = cz + dz;
                    if (x < minX || x > maxX || z < minZ || z > maxZ) continue;
                    if (columnInside(rr, regionId, x, z)) return new int[]{x, z};
                }
            }
        }
        return null;
    }

    private boolean columnInside(RegionResolution rr, String regionId, int x, int z) {
        if (!rr.worldguard()) return true; // cuboid region: the AABB centre is always inside
        int midY = (int) ((rr.box().getMinY() + rr.box().getMaxY()) / 2);
        return com.tricore.region.WorldGuardRegions.contains(rr.world(), regionId, x, midY, z);
    }

    /** Scans a column top-down for a spot with two passable blocks over a solid floor, within [minY, maxY]. */
    private Integer safeY(World w, int x, int z, int minY, int maxY) {
        int top = Math.min(maxY, w.getMaxHeight() - 2);
        // Scan DOWN TO the region's own floor row (minY), not minY+1: a ground-level Sanctuary whose floor block
        // sits at minY-1 (animals standing at minY) otherwise finds no spot and homePoint() would return null.
        int bottom = Math.max(minY, w.getMinHeight() + 1);
        for (int y = top; y >= bottom; y--) {
            if (passable(w, x, y, z) && passable(w, x, y + 1, z) && !passable(w, x, y - 1, z)) {
                return y;
            }
        }
        return null;
    }

    private boolean passable(World w, int x, int y, int z) {
        var b = w.getBlockAt(x, y, z);
        return b.isPassable() && !b.getType().isSolid();
    }

    @Override
    public boolean isObjectiveComplete() {
        return cm.progress().isComplete(RELIC) || cm.progress().setSize(RELIC, KEY) >= requiredSpecies().size();
    }

    @Override
    public void forceComplete() {
        for (String s : requiredSpecies()) cm.progress().addToSet(RELIC, KEY, s);
        cm.onObjectiveComplete(RELIC, null);
    }

    @Override
    public void reset() {
        // progress is wiped by the manager; here we also release every pacified resident so a re-run (season/admin
        // reset) doesn't leave the previous batch permanently non-despawning and accumulate immortal animals.
        unpacifyAll();
    }

    @Override
    public boolean runsAfterAward() {
        // Keep containing the gathered Sanctuary animals even after the Nature relic is won/inserted (only worth
        // running while pacify/containment is enabled). The manager keeps this challenge "running" so its
        // containment survives the award; disable() still tears it down on module stop / admin reset.
        return cfgBool("pacify-residents", true);
    }

    @Override
    public int progressCurrent() {
        return Math.min(cm.progress().setSize(RELIC, KEY), requiredSpecies().size());
    }

    @Override
    public int progressTarget() {
        return Math.max(1, requiredSpecies().size());
    }

    @Override
    public List<Component> statusLines(boolean reveal) {
        List<Component> out = new ArrayList<>();
        out.add(cm.mm().deserialize("<gray>" + cm.howTo(RELIC)));
        if (resolveRegion() == null) {
            out.add(cm.mm().deserialize("<red>No Sanctuary region yet — create a WorldGuard region named '"
                    + wgRegionId() + "' (or set challenges.nature.region via /tricore monument nature pos1/pos2)."));
        }
        var found = cm.progress().getSet(RELIC, KEY);
        for (String s : requiredSpecies()) {
            boolean has = found.contains(s);
            out.add(cm.mm().deserialize((has ? "<green>✓ " : "<red>✗ ") + pretty(s)));
        }
        return out;
    }

    // ------------------------------------------------------------------ region resolution

    private record RegionResolution(World world, BoundingBox box, boolean worldguard) {
    }

    /**
     * The Sanctuary area: the WorldGuard region (default id {@code sanctuary}) if it exists, otherwise the legacy
     * {@code challenges.nature.region} pos1/pos2 cuboid. Null if neither is available yet.
     */
    private RegionResolution resolveRegion() {
        var wg = com.tricore.region.WorldGuardRegions.find(wgRegionId());
        if (wg != null && wg.world() != null && wg.box() != null) {
            return new RegionResolution(wg.world(), wg.box(), true);
        }
        World w = regionWorld();
        BoundingBox box = region();
        if (w != null && box != null) return new RegionResolution(w, box, false);
        return null;
    }

    private String wgRegionId() {
        ConfigurationSection c = cfg();
        return c == null ? "sanctuary" : c.getString("worldguard-region", "sanctuary");
    }

    // ------------------------------------------------------------------ config helpers

    private ConfigurationSection cfg() {
        return cm.challengeConfig(RELIC);
    }

    private List<String> requiredSpecies() {
        ConfigurationSection c = cfg();
        List<String> raw = (c != null && c.isList("species")) ? c.getStringList("species") : DEFAULT_SPECIES;
        List<String> out = new ArrayList<>();
        for (String s : raw) {
            String n = normalize(s);
            if (n != null && !out.contains(n)) out.add(n);
        }
        return out.isEmpty() ? DEFAULT_SPECIES : out;
    }

    /** Validates a species name against the EntityType registry; null if unknown. */
    private static String normalize(String s) {
        if (s == null) return null;
        String v = s.trim().toUpperCase(Locale.ROOT);
        int colon = v.indexOf(':');
        if (colon >= 0) v = v.substring(colon + 1);
        try {
            return EntityType.valueOf(v).name();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private World regionWorld() {
        ConfigurationSection c = cfg();
        if (c == null) return null;
        ConfigurationSection r = c.getConfigurationSection("region");
        if (r == null) return null;
        String world = r.getString("world");
        return world == null ? null : Bukkit.getWorld(world);
    }

    private BoundingBox region() {
        ConfigurationSection c = cfg();
        if (c == null) return null;
        ConfigurationSection r = c.getConfigurationSection("region");
        if (r == null || r.getString("world") == null) return null;
        ConfigurationSection min = r.getConfigurationSection("min");
        ConfigurationSection max = r.getConfigurationSection("max");
        if (min == null || max == null) return null;
        return BoundingBox.of(
                new org.bukkit.util.Vector(min.getInt("x"), min.getInt("y"), min.getInt("z")),
                new org.bukkit.util.Vector(max.getInt("x") + 1, max.getInt("y") + 1, max.getInt("z") + 1));
    }

    private int cfgInt(String key, int def) {
        ConfigurationSection c = cfg();
        return c == null ? def : c.getInt(key, def);
    }

    private boolean cfgBool(String key, boolean def) {
        ConfigurationSection c = cfg();
        return c == null ? def : c.getBoolean(key, def);
    }

    private static String pretty(String enumName) {
        String[] parts = enumName.toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }
}
