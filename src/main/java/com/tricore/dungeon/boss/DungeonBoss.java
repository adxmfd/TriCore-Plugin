package com.tricore.dungeon.boss;

import com.tricore.dungeon.DungeonManager;
import com.tricore.dungeon.def.BossSpec;
import com.tricore.dungeon.def.DifficultyDef;
import com.tricore.dungeon.instance.DungeonInstance;
import com.tricore.dungeon.mob.DungeonMobFactory;
import com.tricore.dungeon.mob.DungeonMobType;
import com.tricore.dungeon.mob.ThreatTable;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * A dungeon boss — a self-contained, central-ticker-driven encounter. This is the shared CONTROLLER
 * ({@code same-day} Phase 6): participant-scaled HP with effective-HP past the 1024 cap, a boss bar, an arena leash,
 * threat retargeting, tracked/capped adds, a one-time award, and a small telegraphed pending + zone system — all
 * family-agnostic. The family-specific mechanic set is supplied by an injected {@link BossBehavior}, and this class
 * exposes the shared toolbox to it via {@link BossContext} (which it implements). No own scheduler — {@link
 * DungeonManager} drives {@link #tick}. Every heavy hit stays ≤18 and is telegraphed/avoidable ({@code spine.md} §3.8).
 */
public final class DungeonBoss implements BossContext {

    /** Hard cap on simultaneous boss adds (mechanical density, not a swarm). */
    private static final int ADD_CAP = 8;
    private static final double HEAVY_CAP = 18.0;

    private final JavaPlugin plugin;
    private final DungeonManager manager;
    private final DungeonMobFactory factory;
    private final DungeonInstance inst;
    private final BossSpec spec;
    private final DifficultyDef difficulty;
    private final NamespacedKey instanceKey;
    private final NamespacedKey ehpKey;
    private final BossBehavior behavior;
    private final ThreatTable threat = new ThreatTable();
    private final List<Mob> adds = new ArrayList<>();
    private final List<Pending> pendings = new ArrayList<>();
    private final List<Zone> zones = new ArrayList<>();
    private final Set<String> firedOnce = new HashSet<>();

    private Mob entity;
    private BossBar bar;
    private Location arena;
    private int participants = 1;
    private double maxHp = 1;
    private int ticks;
    private boolean awarded;

    public DungeonBoss(JavaPlugin plugin, DungeonManager manager, DungeonMobFactory factory, DungeonInstance inst,
                       BossSpec spec, DifficultyDef difficulty, NamespacedKey instanceKey, BossBehavior behavior) {
        this.plugin = plugin;
        this.manager = manager;
        this.factory = factory;
        this.inst = inst;
        this.spec = spec;
        this.difficulty = difficulty;
        this.instanceKey = instanceKey;
        this.ehpKey = new NamespacedKey(plugin, "dungeon_ehp_factor");
        this.behavior = behavior;
    }

    public Mob entity() {
        return entity;
    }

    public boolean isEntity(Entity e) {
        return entity != null && e != null && entity.getUniqueId().equals(e.getUniqueId());
    }

    public boolean isAdd(Entity e) {
        if (e == null) return false;
        for (Mob m : adds) if (m != null && m.getUniqueId().equals(e.getUniqueId())) return true;
        return false;
    }

    // ------------------------------------------------------------------ lifecycle

    public boolean spawn(Location loc, int participants) {
        if (loc == null || loc.getWorld() == null) return false;
        this.arena = loc.clone();
        this.participants = Math.max(1, participants);
        World w = loc.getWorld();
        Entity e = w.spawnEntity(loc, behavior.entityType());
        if (!(e instanceof Mob mob)) {
            e.remove();
            return false;
        }
        this.entity = mob;
        mob.setRemoveWhenFarAway(false);
        mob.setPersistent(false); // instance-scoped; reconcile/teardown removes it, never a save-file orphan
        mob.getPersistentDataContainer().set(instanceKey, PersistentDataType.STRING, inst.id().toString());
        try {
            mob.customName(Component.text(spec.displayName()));
            mob.setCustomNameVisible(true);
        } catch (Throwable ignored) {
        }
        double intended = Math.max(1, spec.hp(difficulty, this.participants));
        maxHp = intended;
        AttributeInstance hp = mob.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) {
            hp.setBaseValue(intended);
            // The MAX_HEALTH attribute clamps to its own range (vanilla cap 1024); a full party's scaled HP can exceed
            // it, and setHealth(> getMaxHealth) throws — which would abort the spawn and stall the run forever. Set
            // health to the EFFECTIVE (clamped) max, drive the boss bar off it, and preserve scaling past the cap as
            // EFFECTIVE health via the same factor key the mob factory uses (the damage listener scales incoming hits).
            maxHp = hp.getValue();
            try {
                mob.setHealth(Math.min(maxHp, hp.getValue()));
            } catch (Throwable ignored) {
            }
            if (intended > maxHp + 0.5) {
                mob.getPersistentDataContainer().set(ehpKey, PersistentDataType.DOUBLE, maxHp / intended);
            }
        }
        bar = BossBar.bossBar(Component.text(spec.displayName()), 1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        showBar();
        try {
            behavior.onSpawn(this);
        } catch (Throwable t) {
            plugin.getLogger().warning("[Dungeon] boss onSpawn threw: " + t);
        }
        return true;
    }

    /** Called every server tick by {@link DungeonManager}. Returns false once the boss is gone (manager forgets it). */
    public boolean tick() {
        if (entity == null || entity.isDead() || !entity.isValid()) return false;
        ticks++;
        float frac = (float) frac();
        if (bar != null) bar.progress(Math.max(0, Math.min(1, frac)));
        if (ticks % 10 == 0) showBar();

        // Arena leash — never let the boss be dragged out of its room.
        if (arena != null && entity.getWorld().equals(arena.getWorld())
                && entity.getLocation().distanceSquared(arena) > 40 * 40) {
            entity.teleport(arena);
        }
        if (ticks % 20 == 0) retarget();

        processPendings();
        processZones();
        try {
            behavior.tick(this);
        } catch (Throwable t) {
            plugin.getLogger().warning("[Dungeon] boss behavior " + behavior.getClass().getSimpleName() + " threw: " + t);
        }
        pruneAdds();
        return true;
    }

    public void addThreat(Player p, double amount) {
        threat.add(p.getUniqueId(), amount);
    }

    /** One-time completion: mark handled and hand off to the manager's award path. */
    public boolean onDeath() {
        if (awarded) return false;
        awarded = true;
        despawnBar();
        clearAdds();
        return true; // manager runs the actual award + teardown-after-victory
    }

    public void despawn() {
        despawnBar();
        clearAdds();
        pendings.clear();
        zones.clear();
        if (entity != null && !entity.isDead()) entity.remove();
        entity = null;
    }

    // ------------------------------------------------------------------ BossContext toolbox

    @Override
    public int order() {
        return difficulty != null ? difficulty.order() : 0;
    }

    @Override
    public int ticks() {
        return ticks;
    }

    @Override
    public double frac() {
        return entity == null ? 0 : Math.max(0, Math.min(1, entity.getHealth() / maxHp));
    }

    @Override
    public Mob boss() {
        return entity;
    }

    @Override
    public DifficultyDef difficulty() {
        return difficulty;
    }

    @Override
    public double heavyDamage(double base) {
        double mult = difficulty != null ? difficulty.damageMult() : 1.0;
        return Math.min(HEAVY_CAP, base * mult);
    }

    @Override
    public void telegraphedSlam(double radius, double baseDamage, int telegraphTicks, boolean knockup) {
        if (entity == null) return;
        World w = entity.getWorld();
        w.playSound(entity.getLocation(), Sound.ENTITY_WITHER_SHOOT, 1.0f, 0.5f);
        w.spawnParticle(Particle.FLAME, entity.getLocation().add(0, 0.2, 0), 40, radius * 0.6, 0.1, radius * 0.6, 0.01);
        pendings.add(new Pending(ticks + Math.max(1, telegraphTicks), null, radius, heavyDamage(baseDamage),
                List.of(), true, knockup));
    }

    @Override
    public void telegraphedAoeAt(Location center, double radius, double baseDamage, List<PotionEffect> effects,
                                 boolean knockback, int telegraphTicks) {
        if (center == null || center.getWorld() == null) return;
        World w = center.getWorld();
        w.spawnParticle(Particle.CRIT, center.clone().add(0, 0.2, 0), 40, radius * 0.7, 0.1, radius * 0.7, 0.02);
        pendings.add(new Pending(ticks + Math.max(1, telegraphTicks), center.clone(), radius,
                baseDamage > 0 ? heavyDamage(baseDamage) : 0, effects == null ? List.of() : effects, knockback, false));
    }

    @Override
    public void groundBoltsAtMembers(int count, double radius, double baseDamage, List<PotionEffect> effects, int telegraphTicks) {
        List<Player> present = membersNear(30);
        present.sort((a, b) -> Double.compare(dist2(a), dist2(b)));
        int n = Math.min(Math.max(1, count), present.size());
        for (int i = 0; i < n; i++) {
            telegraphedAoeAt(present.get(i).getLocation(), radius, baseDamage, effects, false, telegraphTicks);
        }
        if (entity != null) entity.getWorld().playSound(entity.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 1.0f, 0.8f);
    }

    @Override
    public void zone(Location center, double radius, int durationTicks, PotionEffectType effect, int amp, double dps) {
        if (center == null || center.getWorld() == null) return;
        zones.add(new Zone(center.clone(), radius, ticks + Math.max(1, durationTicks), effect, amp, Math.min(HEAVY_CAP, dps)));
    }

    @Override
    public void summonAdds(int count, DungeonMobType type) {
        if (entity == null || type == null) return;
        int room = ADD_CAP - aliveAdds();
        int spawn = Math.max(0, Math.min(count, room));
        if (spawn <= 0) return;
        World w = entity.getWorld();
        w.playSound(entity.getLocation(), Sound.ENTITY_ZOMBIE_VILLAGER_CONVERTED, 1.0f, 0.6f);
        for (int i = 0; i < spawn; i++) {
            Location at = entity.getLocation().add((Math.random() - 0.5) * 4, 0, (Math.random() - 0.5) * 4);
            Mob m = factory.spawnBossAdd(inst, type, at, participants);
            if (m != null) adds.add(m);
        }
    }

    @Override
    public void selfBuff(PotionEffectType type, int amp, int durationTicks) {
        if (entity == null) return;
        entity.addPotionEffect(new PotionEffect(type, durationTicks, amp, true, true));
        entity.getWorld().spawnParticle(Particle.WAX_ON, entity.getLocation().add(0, 1.2, 0), 24, 0.6, 0.8, 0.6, 0.02);
    }

    @Override
    public void pullMembers(double radius, double strength) {
        if (entity == null) return;
        Location c = entity.getLocation();
        double s = Math.max(0, Math.min(1.2, strength)); // capped — gravity, never a void-fling
        for (Player p : membersNear(radius)) {
            Vector dir = c.toVector().subtract(p.getLocation().toVector());
            dir.setY(0);
            if (dir.lengthSquared() < 1.0e-4) continue;
            dir.normalize().multiply(s);
            p.setVelocity(p.getVelocity().add(new Vector(dir.getX(), 0.05, dir.getZ())));
        }
        entity.getWorld().spawnParticle(Particle.PORTAL, c.clone().add(0, 1, 0), 40, radius * 0.5, 0.6, radius * 0.5, 0.4);
    }

    @Override
    public void blinkNearMember() {
        if (entity == null) return;
        List<Player> present = membersNear(40);
        if (present.isEmpty()) return;
        Player anchor = present.get((int) (Math.random() * present.size()));
        Location dest = anchor.getLocation().clone().add((Math.random() - 0.5) * 4, 0, (Math.random() - 0.5) * 4);
        // Keep within the leash so the boss never blinks into the void or out of the arena.
        if (arena != null && dest.getWorld() != null && dest.getWorld().equals(arena.getWorld())
                && dest.distanceSquared(arena) > 36 * 36) {
            dest = arena.clone();
        }
        World w = entity.getWorld();
        w.spawnParticle(Particle.PORTAL, entity.getLocation().add(0, 1, 0), 24, 0.4, 0.6, 0.4, 0.4);
        w.playSound(entity.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.9f);
        entity.teleport(dest);
        entity.setTarget(anchor);
    }

    @Override
    public void say(Sound sound, float volume, float pitch) {
        if (entity != null) entity.getWorld().playSound(entity.getLocation(), sound, volume, pitch);
    }

    @Override
    public void particle(Particle particle, Location at, int count, double spread) {
        if (at != null && at.getWorld() != null) at.getWorld().spawnParticle(particle, at, count, spread, spread, spread, 0.02);
    }

    @Override
    public boolean once(String key) {
        return firedOnce.add(key);
    }

    // ------------------------------------------------------------------ pending / zone resolution

    private void processPendings() {
        if (pendings.isEmpty()) return;
        for (Pending p : new ArrayList<>(pendings)) {
            if (ticks < p.impactTick) continue;
            pendings.remove(p);
            try {
                if (entity == null || entity.isDead()) continue;
                Location at = p.center != null ? p.center : entity.getLocation();
                World w = at.getWorld();
                if (w == null) continue;
                w.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 0.7f);
                w.spawnParticle(Particle.EXPLOSION, at.clone().add(0, 0.5, 0), 3, 1, 0.2, 1, 0);
                for (Player pl : membersNear(at, p.radius)) {
                    if (p.damage > 0) pl.damage(p.damage, entity);
                    for (PotionEffect ef : p.effects) pl.addPotionEffect(ef);
                    if (p.knockup) pl.setVelocity(pl.getVelocity().setY(0.5));
                    if (p.knockback) {
                        Vector kb = pl.getLocation().toVector().subtract(at.toVector());
                        kb.setY(0);
                        if (kb.lengthSquared() < 1.0e-4) kb = new Vector((Math.random() - 0.5), 0, (Math.random() - 0.5));
                        kb.normalize();
                        pl.setVelocity(kb.multiply(0.9).setY(0.5));
                    }
                }
            } catch (Throwable t) {
                plugin.getLogger().warning("[Dungeon] boss pending threw: " + t);
            }
        }
    }

    private void processZones() {
        if (zones.isEmpty()) return;
        boolean effectTick = ticks % 20 == 0;
        boolean particleTick = ticks % 6 == 0;
        for (Zone z : new ArrayList<>(zones)) {
            try {
                if (ticks > z.expireTick || z.center.getWorld() == null) {
                    zones.remove(z);
                    continue;
                }
                if (particleTick) {
                    z.center.getWorld().spawnParticle(Particle.SPORE_BLOSSOM_AIR, z.center.clone().add(0, 0.3, 0),
                            18, z.radius * 0.8, 0.1, z.radius * 0.8, 0.0);
                }
                if (effectTick) {
                    for (Player p : membersNear(z.center, z.radius)) {
                        if (z.effect != null) p.addPotionEffect(new PotionEffect(z.effect, 45, z.amp, true, true));
                        if (z.dps > 0 && entity != null) p.damage(Math.min(HEAVY_CAP, z.dps), entity);
                    }
                }
            } catch (Throwable t) {
                plugin.getLogger().warning("[Dungeon] boss zone threw: " + t);
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private double dist2(Player p) {
        return entity == null ? Double.MAX_VALUE : p.getLocation().distanceSquared(entity.getLocation());
    }

    private int aliveAdds() {
        int n = 0;
        for (Mob m : adds) if (m != null && !m.isDead() && m.isValid()) n++;
        return n;
    }

    private void retarget() {
        List<Player> present = membersNear(48);
        if (present.isEmpty()) return;
        Player pick = threat.pick(present);
        if (pick == null) {
            double best = Double.MAX_VALUE;
            for (Player p : present) {
                double d = dist2(p);
                if (d < best) {
                    best = d;
                    pick = p;
                }
            }
        }
        if (pick != null) entity.setTarget(pick);
    }

    @Override
    public List<Player> membersNear(double radius) {
        return entity == null ? new ArrayList<>() : membersNear(entity.getLocation(), radius);
    }

    private List<Player> membersNear(Location center, double radius) {
        List<Player> out = new ArrayList<>();
        if (center == null || center.getWorld() == null) return out;
        double r2 = radius * radius;
        for (UUID id : inst.members()) {
            Player p = org.bukkit.Bukkit.getPlayer(id);
            if (p == null || !p.isOnline() || p.isDead()) continue;
            if (inst.isDowned(id) || inst.isOut(id)) continue;
            if (!p.getWorld().equals(center.getWorld())) continue;
            if (p.getLocation().distanceSquared(center) <= r2) out.add(p);
        }
        return out;
    }

    @Override
    public Player nearestMember(double radius) {
        Player best = null;
        double bestD = Double.MAX_VALUE;
        for (Player p : membersNear(radius)) {
            double d = dist2(p);
            if (d < bestD) {
                bestD = d;
                best = p;
            }
        }
        return best;
    }

    private void showBar() {
        if (bar == null || entity == null) return;
        for (UUID id : inst.members()) {
            Player p = org.bukkit.Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) p.showBossBar(bar);
        }
    }

    private void despawnBar() {
        if (bar == null) return;
        for (Player p : org.bukkit.Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
        bar = null;
    }

    private void pruneAdds() {
        adds.removeIf(m -> m == null || m.isDead() || !m.isValid());
    }

    private void clearAdds() {
        for (Mob m : adds) if (m != null && !m.isDead()) m.remove();
        adds.clear();
    }

    /** True if {@code target} is a valid living victim (kept for parity with the shared PvE filter). */
    public static boolean isLiving(Entity target) {
        return target instanceof LivingEntity && !(target instanceof Player);
    }

    // ------------------------------------------------------------------ state records

    /** A telegraphed impact awaiting its resolution tick (centre null ⇒ resolve at the boss). */
    private static final class Pending {
        final int impactTick;
        final Location center;
        final double radius;
        final double damage;
        final List<PotionEffect> effects;
        final boolean knockback;
        final boolean knockup;

        Pending(int impactTick, Location center, double radius, double damage, List<PotionEffect> effects,
                boolean knockback, boolean knockup) {
            this.impactTick = impactTick;
            this.center = center;
            this.radius = radius;
            this.damage = damage;
            this.effects = effects == null ? List.of() : effects;
            this.knockback = knockback;
            this.knockup = knockup;
        }
    }

    /** A persistent field zone (particles + a per-second effect / capped damage to members inside). */
    private static final class Zone {
        final Location center;
        final double radius;
        final int expireTick;
        final PotionEffectType effect;
        final int amp;
        final double dps;

        Zone(Location center, double radius, int expireTick, PotionEffectType effect, int amp, double dps) {
            this.center = center;
            this.radius = radius;
            this.expireTick = expireTick;
            this.effect = effect;
            this.amp = amp;
            this.dps = dps;
        }
    }
}
