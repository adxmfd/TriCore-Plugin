package com.tricore.monument.effects;

import com.tricore.monument.config.MonumentConfig;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Renders the Monument's particle effects with strict performance gates: nothing is emitted unless the
 * target location's chunk is loaded and at least one player is within the configured render radius. All
 * effects run on the main thread from the single {@link MonumentEffectScheduler}.
 */
public final class ParticleManager {

    private volatile MonumentConfig config;

    public ParticleManager(MonumentConfig config) {
        this.config = config;
    }

    public void applyConfig(MonumentConfig config) {
        this.config = config;
    }

    /** True if effects at {@code loc} would actually be seen (loaded chunk + a nearby player). */
    public boolean shouldRender(Location loc) {
        if (loc == null) return false;
        World w = loc.getWorld();
        if (w == null) return false;
        if (!w.isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) return false;
        // Allocation-free nearby-player check (getNearbyPlayers builds a whole collection just to test empty).
        double r2 = config.renderRadius * config.renderRadius;
        for (Player p : w.getPlayers()) {
            if (p.getLocation().distanceSquared(loc) <= r2) return true;
        }
        return false;
    }

    /** True if the particle needs no extra data, so it's safe for these data-less spawn helpers. */
    private static boolean dataless(Particle p) {
        if (p == null) return false;
        try {
            return p.getDataType() == Void.class;
        } catch (Throwable t) {
            return true;
        }
    }

    /** A couple of particles orbiting {@code center} at {@code radius}, advanced by {@code phase} radians. */
    public void orbit(Location center, Particle particle, int count, double radius, double phase) {
        if (!dataless(particle) || center == null) return;
        World w = center.getWorld();
        if (w == null) return;
        int n = Math.max(1, count);
        for (int i = 0; i < n; i++) {
            double a = phase + (2 * Math.PI * i / n);
            double x = center.getX() + Math.cos(a) * radius;
            double z = center.getZ() + Math.sin(a) * radius;
            double y = center.getY() + Math.sin(phase * 1.7 + i) * 0.06;
            w.spawnParticle(particle, x, y, z, 1, 0, 0, 0, 0);
        }
    }

    /** One particle drifting upward from {@code center}. */
    public void rising(Location center, Particle particle) {
        if (!dataless(particle) || center == null) return;
        World w = center.getWorld();
        if (w == null) return;
        w.spawnParticle(particle, center.getX(), center.getY() + 0.1, center.getZ(), 1, 0.05, 0.15, 0.05, 0.01);
    }

    /** A small outward pulse (a ring of particles) at {@code center}. */
    public void pulse(Location center, Particle particle, int count, double radius) {
        if (!dataless(particle) || center == null) return;
        World w = center.getWorld();
        if (w == null) return;
        int n = Math.max(4, count);
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n;
            double x = center.getX() + Math.cos(a) * radius;
            double z = center.getZ() + Math.sin(a) * radius;
            w.spawnParticle(particle, x, center.getY(), z, 1, 0, 0, 0, 0);
        }
    }

    /** Particles spiralling inward toward {@code center} — used during the insertion animation. */
    public void spiralIn(Location center, Particle particle, double progress) {
        if (!dataless(particle) || center == null) return;
        World w = center.getWorld();
        if (w == null) return;
        double radius = 1.4 * (1.0 - progress); // shrinks toward the centre
        double turns = 3.0;
        for (int i = 0; i < 3; i++) {
            double a = progress * turns * 2 * Math.PI + (2 * Math.PI * i / 3);
            double x = center.getX() + Math.cos(a) * radius;
            double z = center.getZ() + Math.sin(a) * radius;
            double y = center.getY() + (1.0 - progress) * 0.8;
            w.spawnParticle(particle, x, y, z, 1, 0, 0, 0, 0);
        }
    }

    /** A single burst of {@code count} particles at {@code loc} with a little spread. */
    public void burst(Location loc, Particle particle, int count, double spread) {
        if (!dataless(particle) || loc == null) return;
        World w = loc.getWorld();
        if (w == null) return;
        w.spawnParticle(particle, loc.getX(), loc.getY(), loc.getZ(), count, spread, spread, spread, 0.02);
    }

    /**
     * Draws a coloured beam of DUST particles along a polyline (pedestal → Core), one particle every
     * {@code spacing} blocks. Used for the persistent "each relic powers the Core" beams.
     */
    public void coloredPath(java.util.List<Location> path, org.bukkit.Color color, double spacing) {
        if (path == null || path.size() < 2 || color == null) return;
        World w = path.get(0).getWorld();
        if (w == null) return;
        Particle.DustOptions dust = new Particle.DustOptions(color, 1.0f);
        double step = Math.max(0.5, spacing);
        for (int i = 0; i + 1 < path.size(); i++) {
            Location a = path.get(i), b = path.get(i + 1);
            if (a.getWorld() == null || !a.getWorld().equals(b.getWorld())) continue;
            double dist = a.distance(b);
            int steps = Math.max(1, (int) (dist / step));
            for (int s = 0; s <= steps; s++) {
                double f = (double) s / steps;
                w.spawnParticle(Particle.DUST,
                        a.getX() + (b.getX() - a.getX()) * f,
                        a.getY() + (b.getY() - a.getY()) * f,
                        a.getZ() + (b.getZ() - a.getZ()) * f, 1, 0, 0, 0, 0, dust);
            }
        }
    }

    /**
     * A colour-changing "beacon" beam of DUST rising from {@code base}. Renders {@code particlesPerBlock}
     * particles per block of height, swirled by {@code radius} (0 = a straight column).
     */
    public void coloredBeam(Location base, org.bukkit.Color color, int height, int particlesPerBlock, double radius) {
        if (base == null || color == null) return;
        World w = base.getWorld();
        if (w == null) return;
        Particle.DustOptions dust = new Particle.DustOptions(color, 1.6f); // bigger = reads as a solid beam
        int ring = Math.max(1, particlesPerBlock);
        for (int y = 0; y < height; y++) {
            double yy = base.getY() + y;
            w.spawnParticle(Particle.DUST, base.getX(), yy, base.getZ(), 1, 0, 0, 0, 0, dust); // solid core line
            if (radius > 0) {
                for (int i = 0; i < ring; i++) {
                    double ang = (2 * Math.PI * i / ring) + y * 0.3; // slight twist so the ring reads as a column
                    w.spawnParticle(Particle.DUST, base.getX() + Math.cos(ang) * radius, yy,
                            base.getZ() + Math.sin(ang) * radius, 1, 0, 0, 0, 0, dust);
                }
            }
        }
    }

    /** Full-saturation hue → RGB colour ({@code hue} in [0,1)). Dependency-free (no java.awt). */
    public static org.bukkit.Color hsvToColor(double hue) {
        double h = (hue - Math.floor(hue)) * 6.0;
        double f = h - Math.floor(h);
        double q = 1 - f;
        double r, g, b;
        switch ((int) h % 6) {
            case 0 -> { r = 1; g = f; b = 0; }
            case 1 -> { r = q; g = 1; b = 0; }
            case 2 -> { r = 0; g = 1; b = f; }
            case 3 -> { r = 0; g = q; b = 1; }
            case 4 -> { r = f; g = 0; b = 1; }
            default -> { r = 1; g = 0; b = q; }
        }
        return org.bukkit.Color.fromRGB((int) (r * 255), (int) (g * 255), (int) (b * 255));
    }

    /** A vertical beam of particles rising from {@code base} (a lightweight "beacon" visual). */
    public void beam(Location base, Particle particle, int height) {
        if (!dataless(particle) || base == null) return;
        World w = base.getWorld();
        if (w == null) return;
        for (int y = 0; y < height; y++) {
            w.spawnParticle(particle, base.getX(), base.getY() + y, base.getZ(), 1, 0.02, 0, 0.02, 0);
        }
    }
}
