package com.tricore.monument.effects;

import com.tricore.monument.config.CoreSettings;
import com.tricore.monument.config.InteractionRegion;
import com.tricore.monument.config.LightBlock;
import com.tricore.monument.config.MonumentConfig;
import com.tricore.monument.config.Pedestal;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;

/**
 * A temporary setup aid ({@code /tricore monument debug on}) that outlines every configured Monument
 * component with particles: interaction regions, display/particle points, light blocks, energy-path lines
 * and the Core. Its task only runs while debug is enabled — it is off by default and not part of the 24/7
 * effect loop.
 */
public final class DebugRenderer {

    private final Plugin plugin;
    private volatile MonumentConfig config;
    private BukkitTask task;

    public DebugRenderer(Plugin plugin, MonumentConfig config) {
        this.plugin = plugin;
        this.config = config;
    }

    public void applyConfig(MonumentConfig config) {
        this.config = config;
    }

    public boolean isEnabled() {
        return task != null;
    }

    public void setEnabled(boolean enabled) {
        if (enabled && task == null) {
            task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::render, 1L, 10L);
        } else if (!enabled && task != null) {
            task.cancel();
            task = null;
        }
    }

    private void render() {
        for (Pedestal p : config.pedestals().values()) {
            InteractionRegion r = p.region();
            if (r != null && anyPlayerNear(r.center(worldOf(r)))) {
                drawRegion(r);
            }
            Location display = p.displayLocation();
            if (display != null) point(display, Particle.HAPPY_VILLAGER);
            Location particle = p.particleLocation();
            if (particle != null) point(particle, Particle.ENCHANT);
            for (LightBlock lb : p.lights()) {
                Location l = lb.location();
                if (l != null) point(l, Particle.FLAME);
            }
            drawPath(p.energyPath());
        }
        CoreSettings core = config.core();
        Location coreLoc = core.location();
        if (coreLoc != null) point(coreLoc, Particle.SOUL_FIRE_FLAME);
    }

    private World worldOf(InteractionRegion r) {
        return org.bukkit.Bukkit.getWorld(r.world());
    }

    private boolean anyPlayerNear(Location loc) {
        if (loc == null || loc.getWorld() == null) return false;
        return !loc.getWorld().getNearbyPlayers(loc, 64).isEmpty();
    }

    private void drawRegion(InteractionRegion r) {
        World w = worldOf(r);
        if (w == null) return;
        double x0 = r.minX(), y0 = r.minY(), z0 = r.minZ();
        double x1 = r.maxX() + 1, y1 = r.maxY() + 1, z1 = r.maxZ() + 1;
        // 12 edges of the cuboid.
        edge(w, x0, y0, z0, x1, y0, z0);
        edge(w, x0, y0, z1, x1, y0, z1);
        edge(w, x0, y1, z0, x1, y1, z0);
        edge(w, x0, y1, z1, x1, y1, z1);
        edge(w, x0, y0, z0, x0, y0, z1);
        edge(w, x1, y0, z0, x1, y0, z1);
        edge(w, x0, y1, z0, x0, y1, z1);
        edge(w, x1, y1, z0, x1, y1, z1);
        edge(w, x0, y0, z0, x0, y1, z0);
        edge(w, x1, y0, z0, x1, y1, z0);
        edge(w, x0, y0, z1, x0, y1, z1);
        edge(w, x1, y0, z1, x1, y1, z1);
    }

    private void edge(World w, double x0, double y0, double z0, double x1, double y1, double z1) {
        double dist = Math.sqrt(sq(x1 - x0) + sq(y1 - y0) + sq(z1 - z0));
        int steps = Math.max(1, (int) (dist * 2));
        for (int i = 0; i <= steps; i++) {
            double f = (double) i / steps;
            w.spawnParticle(Particle.END_ROD,
                    x0 + (x1 - x0) * f, y0 + (y1 - y0) * f, z0 + (z1 - z0) * f, 1, 0, 0, 0, 0);
        }
    }

    private void drawPath(List<Location> path) {
        for (int i = 0; i < path.size(); i++) {
            Location a = path.get(i);
            point(a, Particle.WAX_ON);
            if (i + 1 < path.size()) {
                Location b = path.get(i + 1);
                if (a.getWorld() == null || !a.getWorld().equals(b.getWorld())) continue;
                double dist = a.distance(b);
                int steps = Math.max(1, (int) (dist * 2));
                for (int s = 0; s <= steps; s++) {
                    double f = (double) s / steps;
                    a.getWorld().spawnParticle(Particle.CRIT,
                            a.getX() + (b.getX() - a.getX()) * f,
                            a.getY() + (b.getY() - a.getY()) * f,
                            a.getZ() + (b.getZ() - a.getZ()) * f, 1, 0, 0, 0, 0);
                }
            }
        }
    }

    private void point(Location loc, Particle particle) {
        if (loc == null || loc.getWorld() == null) return;
        if (!anyPlayerNear(loc)) return;
        loc.getWorld().spawnParticle(particle, loc.getX(), loc.getY(), loc.getZ(), 3, 0.05, 0.05, 0.05, 0);
    }

    private static double sq(double v) {
        return v * v;
    }
}
