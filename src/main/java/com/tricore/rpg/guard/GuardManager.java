package com.tricore.rpg.guard;

import com.tricore.item.CustomItemFactory;
import com.tricore.item.ItemKeys;
import com.tricore.rpg.combat.PvpPolicy;
import com.tricore.rpg.feedback.CombatFeedback;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The owner-keyed <b>Soul Guard</b> service — the Summoning Ring's mechanic ({@code docs/dungeons/boss-uniques.md}
 * §8). It owns the cap, the target logic, and — most importantly — the guards' <b>lifecycle</b>, mirroring the
 * Monument boss tracked/capped-adds + {@code reconcile()} safety so <b>no guard entity is ever leaked or orphaned</b>.
 *
 * <p><b>Model (owner 2026-09-26): PASSIVE auto-maintain.</b> The Ring is not activated. While its owner simply
 * <b>carries</b> it (it sits anywhere in their inventory), the central {@link #tick()} keeps exactly {@link #HARD_CAP}
 * owner-bound guards alive at the owner's side. A player who no longer holds the Ring (or logs out / dies / changes
 * world) has their set cleaned up. When a guard falls, its slot refills after {@code respawn-delay-ms} — never instantly.
 * The Ring carries no {@code ability_id}/{@code baked_ability_id} (it never consumes a Tome slot); {@link
 * SummoningRingListener} routes its right-click to a harmless flavour cue, not a summon.
 *
 * <p><b>Base entity: {@link Zombie}</b> — 70 HP by default, owner-bound, non-persistent, no item pickup, no daylight
 * burn, no reinforcement calls, non-collidable, no XP/drops. Identity is PDC ({@code bound_owner} + the {@code
 * soul_guard} marker), never name/model — so {@link PvpPolicy} and {@link #reconcile()} keep working.
 *
 * <p><b>Targeting — clean Paper AI + events (NO brute per-tick scanner, NO NMS brain hacks):</b> the owner attacking a
 * hostile mob makes guards assist it; a hostile mob attacking the owner makes guards defend; otherwise the guard
 * follows the owner and leash-teleports if stranded. Guards NEVER target/damage the owner, any player, or another
 * owned summon (a target veto + a HIGHEST-priority damage cancel).
 *
 * <p><b>Performance:</b> capped at {@link #HARD_CAP}/owner, ONE central ticker (never per-guard schedulers), bounded
 * queries around the owner only, and the maintain pass only walks online players + the (few) owners with a set.
 * Everything runs on the main thread.
 */
public final class GuardManager implements Listener {

    /** Feedback/label id for the mechanic. */
    public static final String ABILITY_ID = "soul_guard";
    /** LOCKED strict per-owner cap (§8.2). The manager never spawns/keeps more than this many guards per owner. */
    private static final int HARD_CAP = 3;

    private final JavaPlugin plugin;
    private final ItemKeys keys;
    private final CombatFeedback feedback;
    private final MiniMessage mm = MiniMessage.miniMessage();

    /** PDC item matcher, handed in post-construction by {@link SummoningRingListener} (both live in this package). */
    private CustomItemFactory factory;

    /** BYTE(1) marker stamped on every guard entity: {@code tricore:soul_guard}. Identity is PDC, never name/model. */
    private final NamespacedKey guardKey;

    /** owner UUID → their live guard entities (≤ {@link #HARD_CAP}). Main-thread only. */
    private final Map<UUID, List<Zombie>> guardsByOwner = new HashMap<>();
    /** owner UUID → epoch-ms before which a fallen slot may NOT refill (the {@code respawn-delay-ms} gate). Main-thread only. */
    private final Map<UUID, Long> respawnAt = new HashMap<>();
    private BukkitTask task;

    public GuardManager(JavaPlugin plugin, ItemKeys keys, CombatFeedback feedback) {
        this.plugin = plugin;
        this.keys = keys;
        this.feedback = feedback;
        this.guardKey = new NamespacedKey(plugin, "soul_guard");
        startTicker(); // single central ticker (maintain + follow/target upkeep); idles when nothing is held/summoned
    }

    /**
     * Hand this service the PDC item matcher so {@link #tick()} can detect Ring holders. Called once by
     * {@link SummoningRingListener}'s constructor (built right after this one in {@code RpgModule}, before any tick runs).
     */
    public void attachFactory(CustomItemFactory factory) {
        this.factory = factory;
    }

    /** Right-click flavour cue ({@link SummoningRingListener}). The Ring is passive — this only reassures the owner. */
    public void notifyPassive(Player owner) {
        if (owner == null) return;
        owner.sendActionBar(mm.deserialize("<color:#8FE0FF>The Summoning Ring hums — your Soul Guards stand with you.</color>"));
        feedback.cue(owner, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.2f);
    }

    // ------------------------------------------------------------------ central upkeep ticker (maintain + follow + target)

    private void startTicker() {
        if (task != null) return;
        int interval = Math.max(1, plugin.getConfig().getInt("dungeon.rpg.soul_guard.upkeep-interval-ticks", 4));
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, interval, interval);
    }

    private void stopTicker() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /**
     * The throttled central loop. <b>Pass 1 — maintain:</b> every online player who is alive and currently CARRIES the
     * Ring has their set reconciled toward the cap (spawning missing guards near them, honouring the respawn delay).
     * <b>Pass 2 — sweep:</b> despawn any tracked set whose owner went offline/dead or no longer holds the Ring, prune
     * dead guards, and run the per-guard follow/target upkeep. Idles cheaply when nobody holds a Ring and nothing is
     * tracked.
     */
    private void tick() {
        // Pass 1 — maintain: keep the cap for every online Ring holder (needs the matcher; skip until attached).
        if (factory != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.isDead()) continue;
                if (holdsRing(p)) ensureGuards(p);
            }
        }

        if (guardsByOwner.isEmpty()) return; // nothing tracked → no sweep to run

        double defendR = plugin.getConfig().getDouble("dungeon.rpg.soul_guard.defend-radius", 16);
        double tpDist = plugin.getConfig().getDouble("dungeon.rpg.soul_guard.teleport-distance", 24);
        double tp2 = tpDist * tpDist;
        double followMin = plugin.getConfig().getDouble("dungeon.rpg.soul_guard.follow-distance", 4.0);
        double followMin2 = followMin * followMin;
        double followSpeed = plugin.getConfig().getDouble("dungeon.rpg.soul_guard.follow-speed", 1.15);

        // Pass 2 — sweep: despawn sets whose owner is gone/no-longer-holding; upkeep the rest.
        Iterator<Map.Entry<UUID, List<Zombie>>> it = guardsByOwner.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, List<Zombie>> en = it.next();
            UUID id = en.getKey();
            List<Zombie> guards = en.getValue();
            guards.removeIf(g -> g == null || g.isDead() || !g.isValid());

            Player owner = Bukkit.getPlayer(id);
            boolean gone = owner == null || !owner.isOnline() || owner.isDead() || !holdsRing(owner);
            if (gone) {
                for (Zombie g : guards) if (g != null && !g.isDead()) g.remove();
                respawnAt.remove(id);
                it.remove();
                continue;
            }
            if (guards.isEmpty()) continue; // whole set fell → waiting out the respawn delay (Pass 1 refills it)
            upkeep(owner, guards, defendR, tp2, followMin2, followSpeed);
        }
    }

    /**
     * Reconcile one Ring holder's set toward {@link #targetCount()}: spawn missing guards near the owner, but never
     * before their {@code respawn-delay-ms} gate elapses (a fallen slot refills on a delay, never instantly). A brand-new
     * holder — no gate armed — fills immediately.
     */
    private void ensureGuards(Player owner) {
        UUID id = owner.getUniqueId();
        List<Zombie> guards = guardsByOwner.computeIfAbsent(id, k -> new ArrayList<>(HARD_CAP));
        guards.removeIf(g -> g == null || g.isDead() || !g.isValid());

        int deficit = targetCount() - guards.size();
        if (deficit <= 0) {
            respawnAt.remove(id); // at cap → clear any stale gate
            return;
        }
        Long gate = respawnAt.get(id);
        if (gate != null && System.currentTimeMillis() < gate) return; // still cooling — leave the slot(s) empty

        spawnGuards(owner, id, guards, deficit);
        respawnAt.remove(id); // filled (or attempted) → gate consumed
    }

    /** True if {@code p} carries the Summoning Ring anywhere in their inventory (PDC identity, not name/model). */
    private boolean holdsRing(Player p) {
        if (factory == null) return false;
        for (ItemStack stack : p.getInventory().getContents()) {
            if (factory.matches(stack, SummoningRingItem.ID)) return true;
        }
        return false;
    }

    /** Spawn up to {@code toSpawn} guards near the owner, never letting the tracked set exceed {@link #HARD_CAP}. */
    private void spawnGuards(Player owner, UUID id, List<Zombie> guards, int toSpawn) {
        World w = owner.getWorld();
        for (int i = 0; i < toSpawn && guards.size() < HARD_CAP; i++) {
            Location at = jitter(owner.getLocation(), 3.0);
            try {
                // The consumer runs BEFORE the entity is added to the world, so identity + non-persistence + stats are
                // set before the guard can tick or be saved.
                Zombie g = w.spawn(at, Zombie.class, s -> configure(s, id));
                guards.add(g);
            } catch (Throwable t) {
                plugin.getLogger().warning("[SoulGuard] failed to spawn a guard: " + t);
            }
        }
    }

    /** One-time pre-add configuration of a freshly-spawned guard (identity, lifecycle safety, hardening, reskin, stats). */
    private void configure(Zombie z, UUID ownerId) {
        // Identity — PDC only (pack-independent). bound_owner = owner UUID (§8.3); guardKey = the guard marker.
        // These two keys are load-bearing: PvpPolicy excludes bound_owner summons, reconcile() sweeps guardKey.
        z.getPersistentDataContainer().set(keys.boundOwner, PersistentDataType.STRING, ownerId.toString());
        z.getPersistentDataContainer().set(guardKey, PersistentDataType.BYTE, (byte) 1);

        // Lifecycle safety — the load-bearing anti-orphan settings.
        z.setPersistent(false);        // never written to disk → cannot survive a server restart
        z.setRemoveWhenFarAway(false); // don't vanish mid-combat; orphans are handled by quit/death/world-change/reconcile

        // Hardening.
        z.setShouldBurnInDay(false);   // Zombies would otherwise cook in daylight — a Soul Guard never burns
        z.setAdult();                  // never a baby zombie (odd look + speed boost)
        z.setCanPickupItems(false);    // §8.3 — never pick up items (also stops it arming/armouring itself)
        z.setCollidable(false);        // don't shove the owner around
        z.setTarget(null);             // start idle — targets are only ever hostile mobs, assigned by events / the ticker
        AttributeInstance reinf = z.getAttribute(Attribute.SPAWN_REINFORCEMENTS);
        if (reinf != null) reinf.setBaseValue(0); // never call zombie reinforcements

        // Reskin — spectral-aqua name + (optional) glow; base Zombie model kept (no resource-pack dependency).
        try {
            z.customName(mm.deserialize("<color:#8FE0FF>Soul Guard</color>"));
            z.setCustomNameVisible(true);
        } catch (Throwable ignored) {
        }
        z.setGlowing(plugin.getConfig().getBoolean("dungeon.rpg.soul_guard.glow", true));

        // Stats — 70 HP by default; config-tunable, Minecraft-scale.
        AttributeInstance hp = z.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) {
            double max = Math.max(1, plugin.getConfig().getDouble("dungeon.rpg.soul_guard.health", 70));
            hp.setBaseValue(max);
            try {
                z.setHealth(max);
            } catch (Throwable ignored) {
            }
        }
        AttributeInstance atk = z.getAttribute(Attribute.ATTACK_DAMAGE);
        if (atk != null) {
            atk.setBaseValue(Math.max(0, plugin.getConfig().getDouble("dungeon.rpg.soul_guard.damage", 6)));
        }
    }

    /** Per-guard follow + retarget upkeep for one owner's set. Bounded: at most ONE hostile query per owner. */
    private void upkeep(Player owner, List<Zombie> guards, double defendR, double tp2, double followMin2, double followSpeed) {
        World ow = owner.getWorld();
        Location oLoc = owner.getLocation();
        LivingEntity defend = null;
        boolean scanned = false;
        for (Zombie g : guards) {
            // Follow leash — recover if in another world or too far behind (never stranded, §8.3).
            if (!g.getWorld().equals(ow) || g.getLocation().distanceSquared(oLoc) > tp2) {
                g.teleport(jitter(oLoc, 2.0));
                g.setTarget(null); // dropped whatever it was chasing across the leash
                continue;          // teleported this tick; resume behaviour next tick
            }
            // Target hygiene — a valid target is a living, non-player, hostile (Enemy) mob, not a guard, in-world.
            LivingEntity cur = g.getTarget();
            boolean valid = cur != null && !cur.isDead() && cur.isValid()
                    && !(cur instanceof Player) && (cur instanceof Enemy) && !isGuard(cur)
                    && cur.getWorld().equals(ow);
            if (valid) continue; // chasing/attacking a mob → let the vanilla zombie AI handle movement + the hit

            // No valid target: acquire the nearest hostile (ONE bounded query per owner), else follow the owner.
            if (!scanned) {
                defend = nearestHostile(owner, defendR);
                scanned = true;
            }
            if (defend != null) {
                g.setTarget(defend);
            } else if (g.getLocation().distanceSquared(oLoc) > followMin2) {
                try {
                    g.getPathfinder().moveTo(oLoc, followSpeed); // clean Paper AI follow (no NMS brain hacks)
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Nearest living hostile ({@link Enemy}) mob within {@code radius} of the owner — a bounded query, no global scan. */
    private LivingEntity nearestHostile(Player owner, double radius) {
        LivingEntity best = null;
        double bd2 = Double.MAX_VALUE;
        Location oLoc = owner.getLocation();
        for (Entity ent : owner.getWorld().getNearbyEntities(oLoc, radius, radius, radius)) {
            if (!(ent instanceof Enemy) || !(ent instanceof LivingEntity le)) continue; // hostile only → ignore passives
            if (le.isDead() || !le.isValid()) continue;
            if (isGuard(ent) || isBoundSummon(ent)) continue; // never our own guards / any owner-bound summon (all Enemy too)
            double d2 = ent.getLocation().distanceSquared(oLoc);
            if (d2 < bd2) {
                bd2 = d2;
                best = le;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ PvE-only enforcement + owner-driven targeting

    /**
     * HARD guarantee (§8.3, spine §5): a guard can NEVER damage a player (owner or anyone else) or another owned
     * summon (guard→guard friendly fire). Runs at HIGHEST so it overrides anything that re-enabled the hit; the
     * guard also drops the offending target.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onGuardHarmProtected(EntityDamageByEntityEvent e) {
        if (!isGuard(e.getDamager())) return;
        Entity victim = e.getEntity();
        if (victim instanceof Player || isBoundSummon(victim)) {
            e.setCancelled(true);
            if (e.getDamager() instanceof Zombie z) z.setTarget(null);
        }
    }

    /**
     * Owner-driven targeting (§8.3), MONITOR = only real, uncancelled hits:
     * (1) the owner attacks a hostile mob → their guards assist that mob;
     * (2) a hostile mob attacks the owner → their guards defend (target that mob).
     * Passive mobs and PvP are ignored — guards only ever engage hostile ({@link Enemy}) mobs.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCombat(EntityDamageByEntityEvent e) {
        // (1) Owner attacks a mob → assist. resolvePlayer handles a projectile the owner shot.
        Player attacker = PvpPolicy.resolvePlayer(e.getDamager());
        if (attacker != null) {
            List<Zombie> guards = guardsByOwner.get(attacker.getUniqueId());
            if (guards == null || guards.isEmpty()) return;
            Entity victim = e.getEntity();
            if (victim instanceof LivingEntity mob && (victim instanceof Enemy)
                    && !isGuard(victim) && PvpPolicy.eligibleTarget(victim)) {
                assignTarget(guards, mob);
            }
            return; // a player damager is never also a "hostile attacking the owner"
        }
        // (2) A hostile mob attacks the owner → defend.
        if (e.getEntity() instanceof Player owner) {
            List<Zombie> guards = guardsByOwner.get(owner.getUniqueId());
            if (guards == null || guards.isEmpty()) return;
            LivingEntity hostile = resolveHostile(e.getDamager());
            if (hostile != null) assignTarget(guards, hostile);
        }
    }

    /**
     * Guards NEVER acquire an illegal target (§8.3): veto the vanilla zombie targeting goals from locking onto any
     * player, any owner-bound summon (another guard), or any passive (non-{@link Enemy}) mob. Our own assignments only
     * ever set an {@link Enemy} target (or null), so this never blocks legitimate assist/defend routing.
     */
    @EventHandler(ignoreCancelled = true)
    public void onGuardTarget(EntityTargetLivingEntityEvent e) {
        if (!isGuard(e.getEntity())) return;
        LivingEntity target = e.getTarget();
        if (target == null) return; // clearing a target is always fine
        if (target instanceof Player || isBoundSummon(target) || !(target instanceof Enemy)) {
            e.setCancelled(true);
        }
    }

    /** The hostile ({@link Enemy}) mob behind {@code damager} — direct or via a projectile it shot; else null. */
    private LivingEntity resolveHostile(Entity damager) {
        Entity src = damager;
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Entity shooter) src = shooter;
        if (src instanceof LivingEntity le && (src instanceof Enemy) && !(src instanceof Player) && !isGuard(src)) {
            return le;
        }
        return null;
    }

    /** Point every live guard in the set at {@code mob}. */
    private void assignTarget(List<Zombie> guards, LivingEntity mob) {
        for (Zombie g : guards) {
            if (g != null && !g.isDead() && g.isValid()) g.setTarget(mob);
        }
    }

    // ------------------------------------------------------------------ lifecycle: transform / death / quit / owner-death / world

    /**
     * A guard must never mutate into another form — the new entity would lose our PDC identity ({@code bound_owner} +
     * guard marker) and orphan from tracking and the cap. Veto any transform of a managed guard.
     */
    @EventHandler(ignoreCancelled = true)
    public void onGuardTransform(EntityTransformEvent e) {
        if (isGuard(e.getEntity())) e.setCancelled(true);
    }

    /**
     * A guard died — clear its drops + XP (all causes), drop it from tracking, and arm the owner's respawn gate so the
     * emptied slot refills after {@code respawn-delay-ms} (not instantly). {@code putIfAbsent} makes the first death of a
     * wave govern the delay; the whole deficit then refills together once the gate elapses.
     */
    @EventHandler
    public void onGuardDeath(EntityDeathEvent e) {
        if (!isGuard(e.getEntity())) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        String owner = e.getEntity().getPersistentDataContainer().get(keys.boundOwner, PersistentDataType.STRING);
        if (owner == null) return;
        try {
            UUID id = UUID.fromString(owner);
            List<Zombie> guards = guardsByOwner.get(id);
            if (guards != null) guards.remove(e.getEntity());
            respawnAt.putIfAbsent(id, System.currentTimeMillis() + respawnDelayMs());
        } catch (IllegalArgumentException ignored) {
        }
    }

    /** Owner logout (§8.1) — despawn their whole set. */
    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        despawn(e.getPlayer().getUniqueId());
    }

    /** Owner death (§8.1) — despawn their whole set. */
    @EventHandler
    public void onOwnerDeath(PlayerDeathEvent e) {
        despawn(e.getEntity().getUniqueId());
    }

    /** Owner changed world — despawn the old-world set (the maintain pass re-raises guards in the new world). */
    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent e) {
        despawn(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ teardown

    /** Remove one owner's whole guard set from the world + tracking (and its respawn gate). Idempotent. */
    private void despawn(UUID ownerId) {
        List<Zombie> guards = guardsByOwner.remove(ownerId);
        respawnAt.remove(ownerId);
        if (guards == null) return;
        for (Zombie g : guards) {
            if (g != null && !g.isDead()) g.remove();
        }
    }

    /**
     * Full teardown for {@code RpgModule.disable()} (module disable / server shutdown, §8.1): stops the ticker,
     * removes EVERY tracked guard, then does a defensive one-time world sweep for the guard PDC marker so even a set
     * whose tracking drifted cannot leak. This is the ONLY place a world scan runs — at disable, never per-tick.
     */
    public void reconcile() {
        stopTicker();
        for (List<Zombie> guards : guardsByOwner.values()) {
            for (Zombie g : guards) {
                if (g != null && !g.isDead()) g.remove();
            }
        }
        guardsByOwner.clear();
        respawnAt.clear();
        for (World w : Bukkit.getWorlds()) {
            for (Entity ent : w.getEntities()) {
                if (isGuard(ent)) ent.remove();
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    /** True if {@code e} is one of our guard entities (by the {@code tricore:soul_guard} PDC marker). */
    private boolean isGuard(Entity e) {
        if (e == null) return false;
        Byte b = e.getPersistentDataContainer().get(guardKey, PersistentDataType.BYTE);
        return b != null && b == (byte) 1;
    }

    /** True if {@code e} is any owner-bound summon (carries the {@code tricore:bound_owner} PDC) — never a valid guard target. */
    private boolean isBoundSummon(Entity e) {
        return e != null && e.getPersistentDataContainer().has(keys.boundOwner, PersistentDataType.STRING);
    }

    /** The auto-maintained guard count — a config dial, hard-clamped to [1, {@link #HARD_CAP}]. */
    private int targetCount() {
        int c = plugin.getConfig().getInt("dungeon.rpg.soul_guard.count", HARD_CAP);
        return Math.max(1, Math.min(HARD_CAP, c));
    }

    /** Delay before a fallen guard's slot refills, in ms (default 8s). Never below 0. */
    private long respawnDelayMs() {
        return Math.max(0L, plugin.getConfig().getLong("dungeon.rpg.soul_guard.respawn-delay-ms", 8_000L));
    }

    /** A location jittered horizontally around {@code base} (small vertical lift), for a natural spread. */
    private static Location jitter(Location base, double spread) {
        return base.clone().add(
                (ThreadLocalRandom.current().nextDouble() - 0.5) * spread, 0.2,
                (ThreadLocalRandom.current().nextDouble() - 0.5) * spread);
    }

    /** Total live guards tracked across all owners — for tests/introspection. */
    int trackedGuardCount() {
        int n = 0;
        for (List<Zombie> guards : guardsByOwner.values()) n += guards.size();
        return n;
    }
}
