package com.tricore.pickmeup;

import com.tricore.monument.boss.MonumentBoss;
import com.tricore.region.PvpRegions;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "Pick me up" — a player can sneak + right-click an eligible entity (empty hand) to carry it on their head as a
 * passenger, walk around with it, then set it down or wind up and throw it. A remake of fulcanelly/PickMeUp using
 * only stock Bukkit API (addPassenger/setVelocity), plus the lifecycle cleanup and per-player opt-out the original
 * left as TODOs. Owns the carry state machine, the throw charge bar, and all config.
 */
public final class PickMeUpManager {

    /** Per-carrier state: just mounted (still sneaking), walking with it, or winding up to throw. */
    public enum MountState { SNEAK_MOUNT, WALKING, SNEAK_THROW }

    private static final int CHARGE_CYCLE = 60;   // ticks for a full 0->1->0 charge oscillation
    private static final int BAR_SEGMENTS = 30;

    private final JavaPlugin plugin;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private final PvpRegions pvpRegions = new PvpRegions();       // no-PvP "safe zone" lookups (soft-dep WorldGuard)
    private final NamespacedKey bossKey;                          // Monument-boss PDC tag — never carry a boss

    private final Map<UUID, MountState> mountStates = new ConcurrentHashMap<>(); // carrier -> state
    private final Set<UUID> blocked = ConcurrentHashMap.newKeySet();             // entities just dropped (briefly un-pickable)
    private final Set<UUID> optedOut = ConcurrentHashMap.newKeySet();            // players who disabled being picked up (session)
    private final Map<UUID, Integer> chargeTick = new ConcurrentHashMap<>();     // carrier -> charge counter
    private final Map<UUID, BukkitTask> chargeTasks = new ConcurrentHashMap<>(); // carrier -> action-bar animation task

    // ---- config ----
    private boolean enabled;
    private double throwForce;
    private boolean allowStacking;
    private boolean allowPlayers;
    private boolean allowPeaceful;
    private boolean allowHostile;
    private boolean requirePermission;
    private final Set<org.bukkit.entity.EntityType> allowedMobs = EnumSet.noneOf(org.bukkit.entity.EntityType.class);
    private final Set<org.bukkit.entity.EntityType> blacklistedMobs = EnumSet.noneOf(org.bukkit.entity.EntityType.class);
    private boolean restrictWorlds;
    private boolean worldBlacklist;
    private Set<String> worlds = Set.of();

    public PickMeUpManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.bossKey = new NamespacedKey(plugin, MonumentBoss.BOSS_PDC_KEY);
        reload();
    }

    public void reload() {
        pvpRegions.reload();
        var c = plugin.getConfig();
        enabled = c.getBoolean("pickmeup.enabled", true);
        throwForce = c.getDouble("pickmeup.throw-force", 2.0);
        allowStacking = c.getBoolean("pickmeup.allow-stacking", false);
        allowPlayers = c.getBoolean("pickmeup.allow-players", true);
        allowPeaceful = c.getBoolean("pickmeup.allow-peaceful-mobs", true);
        allowHostile = c.getBoolean("pickmeup.allow-hostile-mobs", false);
        requirePermission = c.getBoolean("pickmeup.require-permission", false);
        allowedMobs.clear();
        allowedMobs.addAll(parseTypes(c.getStringList("pickmeup.allowed-mobs")));
        blacklistedMobs.clear();
        blacklistedMobs.addAll(parseTypes(c.getStringList("pickmeup.blacklisted-mobs")));
        restrictWorlds = c.getBoolean("pickmeup.worlds.restrict", false);
        worldBlacklist = c.getBoolean("pickmeup.worlds.blacklist", false);
        worlds = Set.copyOf(c.getStringList("pickmeup.worlds.list"));
    }

    private Set<org.bukkit.entity.EntityType> parseTypes(List<String> raw) {
        Set<org.bukkit.entity.EntityType> out = EnumSet.noneOf(org.bukkit.entity.EntityType.class);
        for (String s : raw) {
            try {
                out.add(org.bukkit.entity.EntityType.valueOf(s.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("pickmeup: unknown entity type '" + s + "' — ignoring.");
            }
        }
        return out;
    }

    public boolean enabled() {
        return enabled;
    }

    public boolean allowedInWorld(org.bukkit.World world) {
        if (!restrictWorlds || world == null) return true;
        boolean listed = worlds.contains(world.getName());
        return worldBlacklist != listed; // blacklist: allowed if NOT listed; whitelist: allowed if listed
    }

    // ------------------------------------------------------------------ eligibility

    /** Whether {@code carrier} may pick up {@code target} right now (world/permission/opt-out/category rules). */
    public boolean canPickUp(Player carrier, Entity target) {
        if (isMonumentBoss(target)) return false; // never carry a Monument boss (would trivialize/break the fight)
        if (target instanceof Player tp) {
            if (!allowPlayers) return false;
            if (optedOut.contains(tp.getUniqueId())) return false; // they've toggled off being carried
            if (tp.equals(carrier)) return false;
            // Don't let a player be grabbed in (or by someone standing in) a no-PvP safe zone — that would let a
            // carrier haul/throw them out, bypassing the zone. Environmental death from a throw isn't PvP-gated.
            if (pvpRegions.isPvpDenied(tp.getLocation()) || pvpRegions.isPvpDenied(carrier.getLocation())) return false;
        }
        org.bukkit.entity.EntityType type = target.getType();
        if (requirePermission && !carrier.hasPermission("tricore.pickmeup.pickup." + type.name().toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (blacklistedMobs.contains(type)) return false;
        if (allowedMobs.contains(type)) return true;
        if (target instanceof Player) return allowPlayers;
        if (target instanceof Monster) return allowHostile;
        if (target instanceof Mob) return allowPeaceful; // peaceful/neutral AI mob (non-Monster)
        return false; // armor stands, vehicles, item frames, etc. only via the explicit allowed list
    }

    /** True if this entity is a Monument boss (PDC-tagged at spawn) — protected from being carried at all times. */
    private boolean isMonumentBoss(Entity e) {
        try {
            return e.getPersistentDataContainer().has(bossKey, PersistentDataType.BYTE);
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------------ carry state

    public MountState stateOf(Player p) {
        return mountStates.get(p.getUniqueId());
    }

    public void setState(Player p, MountState state) {
        mountStates.put(p.getUniqueId(), state);
    }

    public void clearState(Player p) {
        mountStates.remove(p.getUniqueId());
    }

    public boolean isBlocked(Entity e) {
        return blocked.contains(e.getUniqueId());
    }

    public boolean allowStacking() {
        return allowStacking;
    }

    /** Puts every passenger down gently (no velocity) and briefly blocks re-pickup of them. */
    public void dropAll(Player carrier) {
        for (Entity passenger : List.copyOf(carrier.getPassengers())) {
            carrier.removePassenger(passenger);
            block(passenger);
        }
    }

    private void block(Entity e) {
        UUID id = e.getUniqueId();
        blocked.add(id);
        Bukkit.getScheduler().runTaskLater(plugin, () -> blocked.remove(id), 20L); // 1s un-pickable
    }

    /** Throws every passenger along the carrier's look direction, scaled by the current charge (0..1). */
    public void throwAll(Player carrier) {
        double force = chargeValue(chargeTick.getOrDefault(carrier.getUniqueId(), 0)) * throwForce;
        Vector vec = carrier.getEyeLocation().getDirection().normalize().multiply(force);
        boolean carrierSafe = pvpRegions.isPvpDenied(carrier.getLocation());
        boolean threw = false;
        for (Entity passenger : List.copyOf(carrier.getPassengers())) {
            carrier.removePassenger(passenger);
            // Never fling a player out of / from within a no-PvP safe zone — set them down gently instead, so a
            // throw can't be used to void-kill someone across a protected boundary (unattributed environmental death).
            if (passenger instanceof Player && (carrierSafe || pvpRegions.isPvpDenied(passenger.getLocation()))) {
                block(passenger);
                continue;
            }
            passenger.setVelocity(vec);
            threw = true;
        }
        if (threw) {
            carrier.getWorld().playSound(carrier.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1f, 1f);
        }
    }

    // ------------------------------------------------------------------ throw charge bar

    /** Begins the action-bar charge animation for a carrier who held sneak in throw mode. */
    public void startCharge(Player carrier) {
        UUID id = carrier.getUniqueId();
        if (chargeTasks.containsKey(id)) return;
        chargeTick.put(id, 0);
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isSneaking() || stateOf(p) != MountState.SNEAK_THROW) {
                stopCharge(id);
                return;
            }
            int tick = chargeTick.merge(id, 1, Integer::sum);
            p.sendActionBar(chargeBar(chargeValue(tick)));
        }, 1L, 1L);
        chargeTasks.put(id, task);
    }

    public boolean isCharging(Player carrier) {
        return chargeTasks.containsKey(carrier.getUniqueId());
    }

    public void stopCharge(Player carrier) {
        stopCharge(carrier.getUniqueId());
    }

    private void stopCharge(UUID id) {
        BukkitTask t = chargeTasks.remove(id);
        if (t != null) t.cancel();
        chargeTick.remove(id);
        Player p = Bukkit.getPlayer(id);
        if (p != null) p.sendActionBar(Component.empty());
    }

    /** A 0..1 value that oscillates 0 -> 1 -> 0 over {@link #CHARGE_CYCLE} ticks (linear, predictable). */
    private double chargeValue(int tick) {
        int r = tick % CHARGE_CYCLE;
        int half = CHARGE_CYCLE / 2;
        return r < half ? (double) r / half : 1.0 - (double) (r - half) / half;
    }

    private Component chargeBar(double value) {
        int filled = (int) Math.round(Math.max(0, Math.min(1, value)) * BAR_SEGMENTS);
        String bar = "<gradient:#55FF55:#FFFF55:#FF5555>" + "█".repeat(filled) + "</gradient>"
                + "<dark_gray>" + "█".repeat(BAR_SEGMENTS - filled);
        return mm.deserialize("<gray>Throw power  " + bar);
    }

    // ------------------------------------------------------------------ per-player opt-out + lifecycle

    /** Toggles whether this player can be picked up by others. @return the new state (true = can be carried). */
    public boolean toggleCarryable(Player p) {
        if (optedOut.remove(p.getUniqueId())) return true;   // was off -> now on
        optedOut.add(p.getUniqueId());
        return false;                                        // now off
    }

    public boolean canBeCarried(Player p) {
        return !optedOut.contains(p.getUniqueId());
    }

    /** Full cleanup for a player on quit/death: drop anything they carry and forget their state + charge. */
    public void cleanup(Player p) {
        dropAll(p);
        clearState(p);
        stopCharge(p.getUniqueId());
    }

    public void shutdown() {
        for (BukkitTask t : chargeTasks.values()) t.cancel();
        chargeTasks.clear();
        chargeTick.clear();
    }

    public Component msg(String mini) {
        return mm.deserialize(mini);
    }
}
