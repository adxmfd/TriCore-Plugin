package com.tricore.dungeon.mob;

import com.tricore.dungeon.DungeonManager;
import com.tricore.dungeon.instance.DungeonInstance;
import com.tricore.dungeon.world.RoomPaster;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runs authored dungeon-mob abilities ({@code dungeon-combat} spec Part 2/10/11) off the {@link DungeonManager} single
 * ticker — no per-mob schedulers, no global entity scans. Each registered ability-bearing mob acts only on its own
 * strict cooldown; telegraphed mechanics (lunge/slam) resolve via a small pending list, and area denial via a small
 * zone list. Everything is bounded by the live mob set and self-heals: a mob that dies/despawns is dropped on the
 * next tick, and {@link #forgetInstance} clears a whole run on teardown so nothing leaks.
 *
 * <p>All mob→player damage goes through {@code player.damage(amount, mob)} (ordinary PvE routed through the death
 * core), so it never trips PvP or synthetic-kill systems. Ability damage scales with the difficulty damage
 * multiplier only (never party size) and every heavy hit is capped so nothing one-shots.
 */
public final class DungeonMobAbilities {

    /** Hard cap on simultaneous plague zones per run (spec Part 2: "limited radius/duration", no spam). */
    private static final int MAX_ZONES_PER_INSTANCE = 4;
    /** Heavy-hit damage ceiling — no ability ever exceeds this (spine §3.8 telegraph law). */
    private static final double HEAVY_DAMAGE_CAP = 18.0;

    private final JavaPlugin plugin;
    private final DungeonManager manager;
    private final DungeonMobFactory factory; // to identify factory-spawned mobs for priest healing (excludes boss/adds)
    private final Random rng = new Random();

    private final Map<UUID, Active> registry = new ConcurrentHashMap<>(); // mob uuid → its ability state
    private final List<Pending> pendings = new ArrayList<>();             // telegraphed impacts awaiting their tick
    private final List<Zone> zones = new ArrayList<>();                   // active plague zones
    private int tick;

    public DungeonMobAbilities(JavaPlugin plugin, DungeonManager manager, DungeonMobFactory factory) {
        this.plugin = plugin;
        this.manager = manager;
        this.factory = factory;
    }

    // ------------------------------------------------------------------ registration / cleanup

    /** Register a freshly-spawned mob for ability ticking (no-op for {@link MobAbility#NONE} mobs). */
    public void register(DungeonInstance inst, int roomIndex, DungeonMobType type, Mob mob) {
        if (inst == null || type == null || mob == null || type.ability() == MobAbility.NONE) return;
        int cd = type.ability().cooldownTicks();
        Active a = new Active(mob.getUniqueId(), mob, inst.id(), roomIndex, type);
        // Desync initial readiness across the pack so a room's abilities don't all fire on the same tick.
        a.nextReadyTick = tick + (cd / 2) + rng.nextInt(Math.max(1, cd / 2));
        registry.put(a.uuid, a);
    }

    /** Drop a single mob (called on its death) — also cancels any pending impact it owned. */
    public void forget(UUID mobId) {
        if (mobId == null) return;
        registry.remove(mobId);
        pendings.removeIf(p -> mobId.equals(p.mobId));
    }

    /** Drop everything for a whole run on teardown so no ability state, pending, or zone leaks. */
    public void forgetInstance(UUID instanceId) {
        if (instanceId == null) return;
        registry.values().removeIf(a -> instanceId.equals(a.instanceId));
        pendings.removeIf(p -> instanceId.equals(p.instanceId));
        zones.removeIf(z -> instanceId.equals(z.instanceId));
    }

    // ------------------------------------------------------------------ central tick

    /** Advance all ability state one tick (called every server tick by {@link DungeonManager#tick}). */
    public void tick() {
        tick++;
        processPendings();
        processZones();
        if (registry.isEmpty()) return; // avoid the per-tick snapshot copy when nothing is registered
        for (Active a : new ArrayList<>(registry.values())) {
            Mob mob = a.mob;
            if (mob == null || mob.isDead() || !mob.isValid()) {
                registry.remove(a.uuid);
                continue;
            }
            if (tick < a.nextReadyTick) continue;
            DungeonInstance inst = manager.instanceById(a.instanceId);
            if (inst == null || !inst.state().isLive()) continue; // run gone/paused — purge/teardown removes the mob
            boolean executed;
            try {
                executed = execute(a, inst, mob);
            } catch (Throwable t) {
                plugin.getLogger().warning("[Dungeon] mob ability " + a.type.ability() + " threw: " + t);
                executed = false;
            }
            // Full cooldown on a successful cast; a short retry when there was simply no valid target this tick.
            a.nextReadyTick = tick + (executed ? a.type.ability().cooldownTicks() : 20);
        }
    }

    private boolean execute(Active a, DungeonInstance inst, Mob mob) {
        double dmgMult = inst.difficulty() != null ? inst.difficulty().damageMult() : 1.0;
        return switch (a.type.ability()) {
            case CURSED_ARROW -> cursedArrow(mob, inst, dmgMult);
            case LUNGE -> lunge(a, mob, inst);
            case BLINK -> blink(mob, inst);
            case PLAGUE_ZONE -> plague(mob, inst);
            case MEND -> mend(mob, inst);
            case BRUTE_SLAM -> slam(mob, inst, dmgMult, false);
            case GUARD_SLAM -> slam(mob, inst, dmgMult, true);
            case MINIBOSS_KIT -> minibossKit(a, mob, inst, dmgMult);
            case WEB_SNARE -> groundBurst(mob, inst, 20, 3.5, 0.0,
                    List.of(new PotionEffect(PotionEffectType.SLOWNESS, 100, 1, true, true)),
                    false, Particle.CRIT, Sound.ENTITY_SPIDER_AMBIENT);
            case SONIC_BURST -> groundBurst(mob, inst, 18, 5.0, Math.min(HEAVY_DAMAGE_CAP, 8.0 * dmgMult),
                    List.of(new PotionEffect(PotionEffectType.DARKNESS, 120, 0, true, true)),
                    true, Particle.SONIC_BOOM, Sound.ENTITY_WARDEN_SONIC_BOOM);
            case GRAVITY_LIFT -> groundBurst(mob, inst, 20, 4.5, 0.0,
                    List.of(new PotionEffect(PotionEffectType.LEVITATION, 30, 0, true, true),
                            new PotionEffect(PotionEffectType.SLOWNESS, 80, 0, true, true)),
                    false, Particle.PORTAL, Sound.BLOCK_BEACON_POWER_SELECT);
            case NONE -> false;
        };
    }

    // ------------------------------------------------------------------ abilities

    private boolean cursedArrow(Mob mob, DungeonInstance inst, double dmgMult) {
        Player target = nearestMember(inst, mob, 22);
        if (target == null) return false;
        World w = mob.getWorld();
        Location eye = mob.getEyeLocation();
        Vector dir = target.getEyeLocation().toVector().subtract(eye.toVector());
        if (dir.lengthSquared() < 1.0e-4) return false;
        dir.normalize();
        Arrow arrow = w.spawnArrow(eye.add(dir.clone().multiply(0.8)), dir, 1.9f, 6f);
        arrow.setShooter(mob);
        arrow.setPersistent(false);
        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        arrow.setDamage(Math.min(8.0, 3.0 * dmgMult));
        // Alternate a short Slow / Weakness — never both, never every shot (this fires only on the ability cooldown).
        if (rng.nextBoolean()) arrow.addCustomEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 0, true, true), true);
        else arrow.addCustomEffect(new PotionEffect(PotionEffectType.WEAKNESS, 80, 0, true, true), true);
        w.playSound(mob.getLocation(), Sound.ENTITY_SKELETON_SHOOT, 1.0f, 0.75f);
        return true;
    }

    private boolean lunge(Active a, Mob mob, DungeonInstance inst) {
        Player target = nearestMember(inst, mob, 10);
        if (target == null) return false;
        World w = mob.getWorld();
        Vector dir = target.getLocation().toVector().subtract(mob.getLocation().toVector());
        dir.setY(0);
        if (dir.lengthSquared() < 1.0e-4) return false;
        dir.normalize();
        w.playSound(mob.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 0.8f, 1.4f);
        w.spawnParticle(Particle.CRIT, mob.getLocation().add(0, 1, 0), 16, 0.3, 0.4, 0.3, 0.1);
        // Snapshot the direction NOW; the dash fires ~0.6s later so a player can sidestep it (never homing).
        pendings.add(Pending.lunge(mob, inst.id(), tick + 12, dir));
        return true;
    }

    private boolean blink(Mob mob, DungeonInstance inst) {
        // Anchor only on a member inside the mob's OWN room, and clamp the destination to the room's AABB, so a blink can
        // never teleport the mob into another room (hotfix Part 5). Boss adds / greybox (null bounds) keep the old behaviour.
        RoomPaster.Region bounds = roomBoundsOf(inst, mob);
        List<Player> present = new ArrayList<>();
        for (Player p : membersNear(inst, mob.getLocation(), 26)) {
            if (bounds == null || RoomFence.insideStrict(bounds, p.getLocation().getX(), p.getLocation().getY(), p.getLocation().getZ())) present.add(p);
        }
        if (present.isEmpty()) return false;
        Player anchor = present.get(rng.nextInt(present.size()));
        Location base = anchor.getLocation();
        Vector off = randomHorizontal(2.5, 4.5);
        Location dest = base.clone().add(off.getX(), 1.0, off.getZ());
        // Never blink into another room OR a solid perimeter block: if the offset would leave the mob's room, land ON the
        // anchor player instead (they're strictly inside the room and standable) — not a clamped wall-edge cell.
        if (bounds != null && !RoomFence.insideStrict(bounds, dest.getX(), dest.getY(), dest.getZ())) {
            dest = base.clone().add(0, 1.0, 0);
        }
        if (!inst.contains(dest)) dest = base.clone().add(0, 1.0, 0); // always land ON a player — never into the void
        World w = mob.getWorld();
        w.spawnParticle(Particle.PORTAL, mob.getLocation().add(0, 1, 0), 24, 0.4, 0.6, 0.4, 0.4);
        w.playSound(mob.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 1.3f);
        mob.teleport(dest);
        w.spawnParticle(Particle.PORTAL, dest.clone().add(0, 1, 0), 24, 0.4, 0.6, 0.4, 0.4);
        mob.setTarget(anchor);
        return true;
    }

    private boolean plague(Mob mob, DungeonInstance inst) {
        long here = zones.stream().filter(z -> inst.id().equals(z.instanceId)).count();
        if (here >= MAX_ZONES_PER_INSTANCE) return false;
        if (nearestMember(inst, mob, 24) == null) return false; // don't seed zones with nobody around
        Location center = mob.getLocation().clone();
        zones.add(new Zone(inst.id(), center, 3.0, tick + 120)); // ~6s, radius 3, no blocks
        World w = mob.getWorld();
        w.playSound(center, Sound.ENTITY_WITCH_THROW, 1.0f, 0.7f);
        w.spawnParticle(Particle.SPORE_BLOSSOM_AIR, center.clone().add(0, 0.3, 0), 30, 3.0, 0.1, 3.0, 0.0);
        return true;
    }

    private boolean mend(Mob mob, DungeonInstance inst) {
        World w = mob.getWorld();
        List<Entity> near = mob.getNearbyEntities(8, 6, 8); // bounded local scan, gated by the MEND cooldown
        int healed = 0;
        for (Entity e : near) {
            if (!(e instanceof Mob other) || other.getUniqueId().equals(mob.getUniqueId())) continue;
            if (!factory.isDungeonMob(other)) continue;                 // excludes the boss + boss adds (untagged)
            if (manager.instanceOfEntity(other) != inst) continue;      // only THIS run's mobs
            AttributeInstance hp = other.getAttribute(Attribute.MAX_HEALTH);
            if (hp == null) continue;
            double max = hp.getValue();
            double cur = other.getHealth();
            if (cur >= max * 0.95) continue;                            // don't waste on near-full mobs
            double heal = Math.max(16, 0.12 * max);
            other.setHealth(Math.min(max, cur + heal));                 // capped — no runaway even with many priests
            w.spawnParticle(Particle.HEART, other.getLocation().add(0, 1.2, 0), 4, 0.3, 0.3, 0.3, 0.0);
            healed++;
        }
        if (healed == 0) return false;
        // Obvious cast tell so players learn to kill the priest first (spec Part 2).
        w.spawnParticle(Particle.WITCH, mob.getLocation().add(0, 1.4, 0), 30, 0.5, 0.6, 0.5, 0.1);
        w.playSound(mob.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1.0f, 1.6f);
        return true; // healing is a direct setHealth — it never fires an event that could re-trigger a cast
    }

    private boolean slam(Mob mob, DungeonInstance inst, double dmgMult, boolean guard) {
        double trigger = guard ? 5.0 : 6.0;
        if (nearestMember(inst, mob, trigger) == null) return false;
        World w = mob.getWorld();
        w.playSound(mob.getLocation(), Sound.ENTITY_WITHER_SHOOT, 1.0f, 0.5f);
        w.spawnParticle(Particle.FLAME, mob.getLocation().add(0, 0.2, 0), 40, guard ? 2.4 : 3.0, 0.1, guard ? 2.4 : 3.0, 0.01);
        double radius = guard ? 4.5 : 5.0;
        double dmg = Math.min(HEAVY_DAMAGE_CAP, (guard ? 12.0 : 14.0) * dmgMult);
        pendings.add(Pending.slam(mob, inst.id(), tick + (guard ? 16 : 20), radius, dmg, guard));
        return true;
    }

    private boolean minibossKit(Active a, Mob mob, DungeonInstance inst, double dmgMult) {
        if (nearestMember(inst, mob, 12) == null) return false;
        World w = mob.getWorld();
        if (a.stage++ % 2 == 0) {
            // Cleave — telegraph NOW (sweep tell), AoE resolves ~0.6s later so a player has a reaction window.
            w.playSound(mob.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.2f, 0.6f);
            w.spawnParticle(Particle.SWEEP_ATTACK, mob.getLocation().add(0, 1, 0), 8, 1.8, 0.5, 1.8, 0);
            double dmg = Math.min(HEAVY_DAMAGE_CAP, 10.0 * dmgMult);
            pendings.add(Pending.slam(mob, inst.id(), tick + 12, 4.5, dmg, false));
        } else {
            // Charge — a stronger telegraphed lunge toward the current target.
            Player target = nearestMember(inst, mob, 12);
            if (target != null) {
                Vector dir = target.getLocation().toVector().subtract(mob.getLocation().toVector());
                dir.setY(0);
                if (dir.lengthSquared() > 1.0e-4) {
                    dir.normalize();
                    w.playSound(mob.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 1.0f, 0.9f);
                    w.spawnParticle(Particle.CRIT, mob.getLocation().add(0, 1, 0), 24, 0.4, 0.5, 0.4, 0.2);
                    pendings.add(Pending.lunge(mob, inst.id(), tick + 12, dir.multiply(1.25)));
                }
            }
        }
        return true;
    }

    /**
     * A telegraphed ground-targeted AoE ({@code WEB_SNARE} / {@code SONIC_BURST} / {@code GRAVITY_LIFT}). Snapshots
     * the nearest member's ground position NOW, draws a telegraph ring there, and resolves {@code delay} ticks later
     * so a player can walk out of it (fair, dodgeable — never homing). Applies capped {@code damage} (0 = pure
     * control) + the given effects to members still inside on resolution. No blocks, PvE only, and applying the
     * effects/damage fires no event that could re-seed the ability (recursion-safe).
     */
    private boolean groundBurst(Mob mob, DungeonInstance inst, int delay, double radius, double damage,
                                List<PotionEffect> effects, boolean knockback, Particle telegraph, Sound sound) {
        Player target = nearestMember(inst, mob, 22);
        if (target == null) return false;
        Location center = target.getLocation().clone();
        if (!inst.contains(center)) return false; // never seed a burst outside the arena
        World w = mob.getWorld();
        w.playSound(mob.getLocation(), sound, 1.0f, 0.9f);
        w.spawnParticle(telegraph, center.clone().add(0, 0.2, 0), 44, radius * 0.8, 0.1, radius * 0.8, 0.02);
        pendings.add(Pending.burst(mob, inst.id(), tick + delay, center, radius, damage,
                effects == null ? List.of() : effects, knockback));
        return true;
    }

    // ------------------------------------------------------------------ pending impacts / zones

    private void processPendings() {
        if (pendings.isEmpty()) return;
        for (Pending p : new ArrayList<>(pendings)) {
            if (tick < p.impactTick) continue;
            pendings.remove(p);
            try {
                Mob mob = p.mob;
                if (mob == null || mob.isDead() || !mob.isValid()) continue;
                DungeonInstance inst = manager.instanceById(p.instanceId);
                if (inst == null || !inst.state().isLive()) continue;
                World w = mob.getWorld();
                if (p.kind == Pending.Kind.LUNGE) {
                    mob.setVelocity(p.dir.clone().multiply(1.45).setY(0.42));
                    w.playSound(mob.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.7f, 1.6f);
                } else if (p.kind == Pending.Kind.SLAM) {
                    w.playSound(mob.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 1.3f, 0.7f);
                    w.spawnParticle(Particle.EXPLOSION, mob.getLocation().add(0, 0.5, 0), 3, 1, 0.2, 1, 0);
                    for (Player pl : membersNear(inst, mob.getLocation(), p.radius)) {
                        pl.damage(p.damage, mob);
                        Vector kb = pl.getLocation().toVector().subtract(mob.getLocation().toVector());
                        kb.setY(0);
                        if (kb.lengthSquared() < 1.0e-4) kb = randomHorizontal(1, 1);
                        else kb.normalize();
                        pl.setVelocity(kb.multiply(0.95).setY(0.55));
                    }
                    if (p.shieldSelf) mob.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 60, 1, true, true));
                } else { // BURST — ground-targeted AoE at a snapshot center (control/sonic/gravity)
                    Location at = p.center != null ? p.center : mob.getLocation();
                    w.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 1.3f);
                    w.spawnParticle(Particle.EXPLOSION, at.clone().add(0, 0.4, 0), 2, 0.6, 0.2, 0.6, 0);
                    for (Player pl : membersNear(inst, at, p.radius)) {
                        if (p.damage > 0) pl.damage(p.damage, mob);
                        for (PotionEffect ef : p.effects) pl.addPotionEffect(ef);
                        if (p.knockback) {
                            Vector kb = pl.getLocation().toVector().subtract(at.toVector());
                            kb.setY(0);
                            if (kb.lengthSquared() < 1.0e-4) kb = randomHorizontal(1, 1);
                            else kb.normalize();
                            pl.setVelocity(kb.multiply(0.5).setY(0.35));
                        }
                    }
                }
            } catch (Throwable t) {
                plugin.getLogger().warning("[Dungeon] pending impact threw: " + t); // one bad impact never stalls the rest
            }
        }
    }

    private void processZones() {
        if (zones.isEmpty()) return;
        boolean poisonTick = tick % 20 == 0;
        boolean particleTick = tick % 4 == 0;
        for (Zone z : new ArrayList<>(zones)) {
            try {
                if (tick > z.expireTick) {
                    zones.remove(z);
                    continue;
                }
                World w = z.center.getWorld();
                if (w == null) {
                    zones.remove(z);
                    continue;
                }
                if (particleTick) {
                    w.spawnParticle(Particle.SPORE_BLOSSOM_AIR, z.center.clone().add(0, 0.3, 0),
                            18, z.radius * 0.8, 0.1, z.radius * 0.8, 0.0);
                }
                if (poisonTick) {
                    DungeonInstance inst = manager.instanceById(z.instanceId);
                    if (inst == null || !inst.state().isLive()) {
                        zones.remove(z);
                        continue;
                    }
                    for (Player p : membersNear(inst, z.center, z.radius)) {
                        // Poison can never kill (caps at half a heart) — combined with mob pressure it's area denial, not
                        // a death trap. Applying it fires no event that could re-seed a zone (recursion-safe).
                        p.addPotionEffect(new PotionEffect(PotionEffectType.POISON, 45, 0, true, true));
                    }
                }
            } catch (Throwable t) {
                plugin.getLogger().warning("[Dungeon] plague zone threw: " + t); // one bad zone never stalls the rest
            }
        }
    }

    // ------------------------------------------------------------------ member helpers

    private List<Player> membersNear(DungeonInstance inst, Location center, double radius) {
        List<Player> out = new ArrayList<>();
        if (center == null || center.getWorld() == null) return out;
        double r2 = radius * radius;
        for (UUID id : inst.members()) {
            if (inst.isDowned(id) || inst.isOut(id)) continue;
            Player p = org.bukkit.Bukkit.getPlayer(id);
            if (p == null || !p.isOnline() || p.isDead()) continue;
            if (!p.getWorld().equals(center.getWorld())) continue;
            if (p.getLocation().distanceSquared(center) <= r2) out.add(p);
        }
        return out;
    }

    private Player nearestMember(DungeonInstance inst, Mob mob, double radius) {
        // Room ownership (hotfix Part 4/5): a room mob only acts on a member inside its OWN room. A boss add (roomIndex
        // -1) or a mob whose room has no authored AABB is not room-bound, so it falls back to plain radius targeting.
        RoomPaster.Region bounds = roomBoundsOf(inst, mob);
        Player best = null;
        double bestD = Double.MAX_VALUE;
        for (Player p : membersNear(inst, mob.getLocation(), radius)) {
            // STRICT same-room ownership: a room mob only acts on a member inside its own room (no cross-doorway aggro).
            if (bounds != null && !RoomFence.insideStrict(bounds, p.getLocation().getX(), p.getLocation().getY(), p.getLocation().getZ())) continue;
            double d = p.getLocation().distanceSquared(mob.getLocation());
            if (d < bestD) {
                bestD = d;
                best = p;
            }
        }
        return best;
    }

    /** The authored AABB of {@code mob}'s assigned room, or null (boss add / greybox / no bounds → not room-bound). */
    private RoomPaster.Region roomBoundsOf(DungeonInstance inst, Mob mob) {
        int room = factory.roomIndex(mob);
        return room >= 0 ? inst.roomBounds(room) : null;
    }

    private Vector randomHorizontal(double min, double max) {
        double angle = rng.nextDouble() * Math.PI * 2;
        double r = min + rng.nextDouble() * Math.max(0, max - min);
        return new Vector(Math.cos(angle) * r, 0, Math.sin(angle) * r);
    }

    // ------------------------------------------------------------------ state records

    /** Per-mob ability state (mutable: cooldown clock + a two-move toggle for the miniboss). */
    private static final class Active {
        final UUID uuid;
        final Mob mob;
        final UUID instanceId;
        final int roomIndex;
        final DungeonMobType type;
        int nextReadyTick;
        int stage;

        Active(UUID uuid, Mob mob, UUID instanceId, int roomIndex, DungeonMobType type) {
            this.uuid = uuid;
            this.mob = mob;
            this.instanceId = instanceId;
            this.roomIndex = roomIndex;
            this.type = type;
        }
    }

    /** A telegraphed impact awaiting its resolution tick. */
    private static final class Pending {
        enum Kind {LUNGE, SLAM, BURST}

        final Mob mob;
        final UUID mobId;
        final UUID instanceId;
        final Kind kind;
        final int impactTick;
        final Vector dir;
        final double radius;
        final double damage;
        final boolean shieldSelf;
        final Location center;             // BURST only — the snapshot ground target (null ⇒ resolve at the mob)
        final List<PotionEffect> effects;  // BURST only — effects applied to members inside on resolution
        final boolean knockback;           // BURST only — whether to knock members back from the center

        private Pending(Mob mob, UUID instanceId, Kind kind, int impactTick, Vector dir, double radius,
                        double damage, boolean shieldSelf, Location center, List<PotionEffect> effects,
                        boolean knockback) {
            this.mob = mob;
            this.mobId = mob.getUniqueId();
            this.instanceId = instanceId;
            this.kind = kind;
            this.impactTick = impactTick;
            this.dir = dir;
            this.radius = radius;
            this.damage = damage;
            this.shieldSelf = shieldSelf;
            this.center = center;
            this.effects = effects == null ? List.of() : effects;
            this.knockback = knockback;
        }

        static Pending lunge(Mob mob, UUID instanceId, int impactTick, Vector dir) {
            return new Pending(mob, instanceId, Kind.LUNGE, impactTick, dir, 0, 0, false, null, List.of(), false);
        }

        static Pending slam(Mob mob, UUID instanceId, int impactTick, double radius, double damage, boolean shieldSelf) {
            return new Pending(mob, instanceId, Kind.SLAM, impactTick, null, radius, damage, shieldSelf, null, List.of(), false);
        }

        static Pending burst(Mob mob, UUID instanceId, int impactTick, Location center, double radius, double damage,
                             List<PotionEffect> effects, boolean knockback) {
            return new Pending(mob, instanceId, Kind.BURST, impactTick, null, radius, damage, false, center, effects, knockback);
        }
    }

    /** A temporary poison zone (no blocks — particles + periodic Poison to members inside). */
    private static final class Zone {
        final UUID instanceId;
        final Location center;
        final double radius;
        final int expireTick;

        Zone(UUID instanceId, Location center, double radius, int expireTick) {
            this.instanceId = instanceId;
            this.center = center;
            this.radius = radius;
            this.expireTick = expireTick;
        }
    }
}
