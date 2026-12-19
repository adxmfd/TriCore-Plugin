package com.tricore.rpg.vfx;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The centralized ability presentation layer (REDESIGN §R2.6 §10). Every Tome ability draws its spectacle through
 * these reusable primitives instead of spawning particles ad-hoc, so effects share a house style and a single set of
 * cost controls: bounded particle counts, short-lived scheduled tasks (each cancels itself after N ticks), and one
 * scheduler. Big-<em>looking</em>, not big-<em>cost</em>.
 *
 * <p>The <b>geometry</b> helpers ({@link #ringOffsets}/{@link #arcOffsets}) are pure and unit-tested; the effect
 * methods are thin Bukkit calls (verified in-game). Particle visibility/distance is handled by the server (it only
 * relays a spawnParticle to players in view range), so no manual distance check is needed here.
 */
public final class AbilityVfxService {

    private final JavaPlugin plugin;

    public AbilityVfxService(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    // =========================================================================================================
    //  Pure geometry (unit-tested) — no Bukkit calls, no side effects.
    // =========================================================================================================

    /** {@code count} evenly-spaced offsets on a horizontal circle of {@code radius} (xz-plane, y = 0). */
    public static List<Vector> ringOffsets(double radius, int count) {
        List<Vector> out = new ArrayList<>(Math.max(0, count));
        if (count <= 0 || radius < 0) return out;
        for (int i = 0; i < count; i++) {
            double a = (2 * Math.PI * i) / count;
            out.add(new Vector(Math.cos(a) * radius, 0, Math.sin(a) * radius));
        }
        return out;
    }

    /**
     * {@code count} offsets on a horizontal arc of {@code radius}, centred on the yaw of {@code dir} and spanning
     * {@code arcDeg} total degrees (xz-plane, y = 0). A crescent/sweep footprint.
     */
    public static List<Vector> arcOffsets(Vector dir, double radius, double arcDeg, int count) {
        List<Vector> out = new ArrayList<>(Math.max(0, count));
        if (count <= 0 || radius < 0 || dir == null) return out;
        double base = Math.atan2(dir.getZ(), dir.getX());
        double half = Math.toRadians(arcDeg) / 2.0;
        if (count == 1) {
            out.add(new Vector(Math.cos(base) * radius, 0, Math.sin(base) * radius));
            return out;
        }
        for (int i = 0; i < count; i++) {
            double t = (double) i / (count - 1);          // 0..1 across the arc
            double a = base - half + (2 * half) * t;
            out.add(new Vector(Math.cos(a) * radius, 0, Math.sin(a) * radius));
        }
        return out;
    }

    // =========================================================================================================
    //  One-shot effects.
    // =========================================================================================================

    /** A dense one-shot particle burst at {@code at} (impact flash). */
    public void impactBurst(Location at, Particle particle, int count, double spread, double speed) {
        World w = at.getWorld();
        if (w == null) return;
        w.spawnParticle(particle, at, Math.max(0, count), spread, spread, spread, speed);
    }

    /** A one-shot burst of coloured dust at {@code at}. */
    public void dustBurst(Location at, Color color, float size, int count, double spread) {
        World w = at.getWorld();
        if (w == null) return;
        w.spawnParticle(Particle.DUST, at, Math.max(0, count), spread, spread, spread, 0, new Particle.DustOptions(color, size));
    }

    /** A one-shot ring of coloured dust hugging the given y (a snapshot of a shockwave edge). */
    public void ring(Location center, double radius, int points, Color color, float size) {
        World w = center.getWorld();
        if (w == null) return;
        Particle.DustOptions dust = new Particle.DustOptions(color, size);
        for (Vector o : ringOffsets(radius, points)) {
            w.spawnParticle(Particle.DUST, center.clone().add(o), 1, 0, 0, 0, 0, dust);
        }
    }

    /** A straight dust beam from {@code from} to {@code to}, one dust every {@code step} blocks. */
    public void beam(Location from, Location to, Color color, float size, double step) {
        World w = from.getWorld();
        if (w == null || to.getWorld() != w) return;
        Vector delta = to.toVector().subtract(from.toVector());
        double len = delta.length();
        if (len < 1.0e-4) return;
        Vector unit = delta.multiply(1.0 / len);
        Particle.DustOptions dust = new Particle.DustOptions(color, size);
        for (double d = 0; d <= len; d += Math.max(0.1, step)) {
            w.spawnParticle(Particle.DUST, from.clone().add(unit.clone().multiply(d)), 1, 0, 0, 0, 0, dust);
        }
    }

    /**
     * A one-shot "wall/crest of water": a line of splashing water particles laid perpendicular to {@code dir},
     * spanning {@code width} blocks laterally and rising up to {@code height} blocks, centred at {@code at}. Call it
     * once per tick as a wave-front advances and it reads as a moving crest of water. <b>Particle-only</b> — it never
     * places or edits water blocks, so nothing needs reverting. All counts are bounded ({@code width}-scaled).
     *
     * <p>Uses the standard air-visible water splash set — {@code SPLASH} + {@code BUBBLE} + {@code FALLING_WATER} +
     * {@code DRIPPING_WATER} — plus a little {@code BUBBLE_COLUMN_UP} froth at the base. (Note: {@code WATER_WAKE} does
     * not exist in the Paper 26.2 {@link Particle} enum, so {@code BUBBLE_COLUMN_UP} stands in for the wake froth.)
     */
    public void waterCrest(Location at, Vector dir, double width, double height) {
        World w = at.getWorld();
        if (w == null || dir == null) return;
        Vector d = dir.clone().setY(0);
        if (d.lengthSquared() < 1.0e-6) return;
        d.normalize();
        Vector perp = new Vector(-d.getZ(), 0, d.getX()); // perpendicular in the xz-plane
        if (perp.lengthSquared() < 1.0e-6) return;
        perp.normalize();
        double half = width / 2.0;
        int points = Math.min(28, Math.max(4, (int) (width * 2)));
        for (int i = 0; i < points; i++) {
            double t = points == 1 ? 0.5 : (double) i / (points - 1); // 0..1 across the crest
            double off = -half + width * t;
            double edge = 1.0 - (Math.abs(off) / (half + 1.0e-3));    // 1 at centre → 0 at the edges
            double h = height * (0.35 + 0.65 * edge);                 // rounded crest, tallest at the middle
            Location base = at.clone().add(perp.clone().multiply(off));
            w.spawnParticle(Particle.SPLASH, base.clone().add(0, h * 0.5, 0), 2, 0.15, h * 0.35, 0.15, 0.02);
            w.spawnParticle(Particle.BUBBLE, base.clone().add(0, h * 0.4, 0), 1, 0.10, h * 0.30, 0.10, 0.02);
            if ((i & 1) == 0) w.spawnParticle(Particle.FALLING_WATER, base.clone().add(0, h, 0), 1, 0.12, 0.05, 0.12, 0);
            if ((i % 3) == 0) w.spawnParticle(Particle.DRIPPING_WATER, base.clone().add(0, h * 0.75, 0), 1, 0.10, 0.10, 0.10, 0);
        }
        w.spawnParticle(Particle.BUBBLE_COLUMN_UP, at, 3, half * 0.5, 0.05, 0.20, 0.02); // froth "wake" at the base
    }

    // =========================================================================================================
    //  Scheduled (animated) effects — each self-cancels; all counts bounded.
    // =========================================================================================================

    /**
     * An expanding ground shockwave: a ring of coloured dust + block-crack debris that grows from {@code startR} to
     * {@code endR} over {@code ticks}, hugging {@code center}'s y. The showcase primitive for Groundbreaker.
     */
    public void groundShockwave(Location center, double startR, double endR, int ticks, Color color, BlockData crack) {
        World w = center.getWorld();
        if (w == null || ticks <= 0) return;
        final Location c = center.clone();
        final Particle.DustOptions dust = new Particle.DustOptions(color, 1.6f);
        new BukkitRunnable() {
            int t = 0;
            @Override public void run() {
                double p = (double) t / ticks;
                double r = startR + (endR - startR) * p;
                int points = Math.min(64, Math.max(10, (int) (r * 6)));
                for (Vector o : ringOffsets(r, points)) {
                    Location at = c.clone().add(o.getX(), 0.15, o.getZ());
                    w.spawnParticle(Particle.DUST, at, 1, 0.05, 0.05, 0.05, 0, dust);
                    if (crack != null && (t % 2 == 0)) {
                        w.spawnParticle(Particle.BLOCK, at, 2, 0.15, 0.1, 0.15, 0.02, crack);
                    }
                }
                if (++t >= ticks) cancel();
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    /**
     * A crescent/arc that travels forward from {@code origin} along {@code dir} out to {@code reach} over
     * {@code ticks}, drawing a dust arc each tick. {@code onFront} (nullable) is invoked with the arc's leading
     * centre each tick — callers may use it for light passive VFX; damage/targeting is done separately by the
     * ability (never here) so combat stays deterministic.
     */
    public void travelingCrescent(Location origin, Vector dir, double reach, double arcDeg, int ticks,
                                  Color color, float size, Consumer<Location> onFront) {
        World w = origin.getWorld();
        if (w == null || ticks <= 0 || dir.lengthSquared() < 1.0e-6) return;
        final Vector d = dir.clone().setY(0).normalize();
        final Location start = origin.clone();
        final Particle.DustOptions dust = new Particle.DustOptions(color, size);
        new BukkitRunnable() {
            int t = 0;
            @Override public void run() {
                double p = (double) (t + 1) / ticks;
                double dist = 0.8 + (reach - 0.8) * p;
                Location front = start.clone().add(d.clone().multiply(dist));
                double arcR = Math.max(0.6, arcDeg / 90.0);           // wider arc → wider crescent
                int points = Math.min(24, Math.max(6, (int) (arcR * 6)));
                for (Vector o : arcOffsets(d, arcR, arcDeg, points)) {
                    w.spawnParticle(Particle.DUST, front.clone().add(o.getX(), 0.0, o.getZ()), 1, 0, 0, 0, 0, dust);
                }
                if (onFront != null) onFront.accept(front);
                if (++t >= ticks) cancel();
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    /** A static telegraph ring that pulses in place for {@code ticks} (windup anticipation). */
    public void telegraphRing(Location center, double radius, int ticks, Color color) {
        World w = center.getWorld();
        if (w == null || ticks <= 0) return;
        final Location c = center.clone();
        final Particle.DustOptions dust = new Particle.DustOptions(color, 1.0f);
        new BukkitRunnable() {
            int t = 0;
            @Override public void run() {
                int points = Math.min(40, Math.max(10, (int) (radius * 8)));
                for (Vector o : ringOffsets(radius, points)) {
                    w.spawnParticle(Particle.DUST, c.clone().add(o.getX(), 0.12, o.getZ()), 1, 0, 0, 0, 0, dust);
                }
                if (++t >= ticks) cancel();
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    /** Radial ground cracks from {@code center} out to {@code radius} along {@code spokes} directions (slam debris). */
    public void crackedGround(Location center, double radius, int spokes, BlockData crack) {
        World w = center.getWorld();
        if (w == null || crack == null || spokes <= 0) return;
        for (int s = 0; s < spokes; s++) {
            double a = (2 * Math.PI * s) / spokes;
            double cs = Math.cos(a), sn = Math.sin(a);
            for (double d = 1.0; d <= radius; d += 0.8) {
                w.spawnParticle(Particle.BLOCK, center.clone().add(cs * d, 0.1, sn * d), 2, 0.1, 0.05, 0.1, 0.02, crack);
            }
        }
    }

    /** A windup "charge": a dust ring that shrinks inward and rises over {@code ticks} (anticipation). */
    public void chargeUp(Location center, double radius, int ticks, Color color) {
        World w = center.getWorld();
        if (w == null || ticks <= 0) return;
        final Location c = center.clone();
        final Particle.DustOptions dust = new Particle.DustOptions(color, 1.0f);
        new BukkitRunnable() {
            int t = 0;
            @Override public void run() {
                double p = 1.0 - ((double) t / ticks);
                double r = Math.max(0.2, radius * p);
                int pts = Math.min(16, Math.max(6, (int) (r * 6)));
                for (Vector o : ringOffsets(r, pts)) {
                    w.spawnParticle(Particle.DUST, c.clone().add(o.getX(), 0.2 + (1.0 - p) * 1.2, o.getZ()), 1, 0, 0, 0, 0, dust);
                }
                if (++t >= ticks) cancel();
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    /** A telegraph that descends from {@code height} onto {@code target} over {@code ticks} (Sunder's incoming crush). */
    public void fallingMarker(Location target, double height, int ticks, Color color) {
        World w = target.getWorld();
        if (w == null || ticks <= 0) return;
        final Location base = target.clone();
        final Particle.DustOptions dust = new Particle.DustOptions(color, 1.2f);
        new BukkitRunnable() {
            int t = 0;
            @Override public void run() {
                double y = height * (1.0 - ((double) t / ticks));
                w.spawnParticle(Particle.DUST, base.clone().add(0, y, 0), 2, 0.05, 0.1, 0.05, 0, dust);
                if (++t >= ticks) cancel();
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    /** A vertical column burst at {@code at} (a "slam down"/"crush" pillar). */
    public void column(Location at, double height, int steps, Particle particle) {
        World w = at.getWorld();
        if (w == null) return;
        for (int i = 0; i <= steps; i++) {
            double y = height * ((double) i / Math.max(1, steps));
            w.spawnParticle(particle, at.clone().add(0, y, 0), 2, 0.08, 0.05, 0.08, 0.01);
        }
    }

    /**
     * Attach a coloured dust trail to {@code entity} (e.g. a Volley arrow) for up to {@code maxTicks}, cancelling
     * early when the entity dies/despawns. A cheap way to make a projectile's trajectory readable.
     */
    public void projectileTrail(Entity entity, Color color, float size, int maxTicks) {
        if (entity == null) return;
        final Particle.DustOptions dust = new Particle.DustOptions(color, size);
        new BukkitRunnable() {
            int t = 0;
            @Override public void run() {
                if (!entity.isValid() || entity.isDead() || ++t > maxTicks) { cancel(); return; }
                World w = entity.getWorld();
                w.spawnParticle(Particle.DUST, entity.getLocation(), 2, 0.02, 0.02, 0.02, 0, dust);
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    // =========================================================================================================
    //  Layered audio — a signature is several sounds fired with tick offsets.
    // =========================================================================================================

    /** One sound in a layered signature. */
    public record SoundLayer(Sound sound, float volume, float pitch, int delayTicks) {}

    /** Play a layered sound signature at {@code at} (delays scheduled on the main thread). */
    public void playSignature(Location at, SoundLayer... layers) {
        World w = at.getWorld();
        if (w == null || layers == null) return;
        for (SoundLayer l : layers) {
            if (l == null || l.sound() == null) continue;
            if (l.delayTicks() <= 0) {
                w.playSound(at, l.sound(), l.volume(), l.pitch());
            } else {
                final Location loc = at.clone();
                new BukkitRunnable() {
                    @Override public void run() {
                        loc.getWorld().playSound(loc, l.sound(), l.volume(), l.pitch());
                    }
                }.runTaskLater(plugin, l.delayTicks());
            }
        }
    }

    /** Run {@code body} after {@code delayTicks} on the main thread (for the anticipation → impact gap). */
    public void later(int delayTicks, Runnable body) {
        if (body == null) return;
        if (delayTicks <= 0) { body.run(); return; }
        new BukkitRunnable() {
            @Override public void run() { body.run(); }
        }.runTaskLater(plugin, delayTicks);
    }
}
