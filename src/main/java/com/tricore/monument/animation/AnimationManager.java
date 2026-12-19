package com.tricore.monument.animation;

import com.tricore.monument.config.CoreSettings;
import com.tricore.monument.config.MonumentConfig;
import com.tricore.monument.config.Pedestal;
import com.tricore.monument.config.RelicDefinition;
import com.tricore.monument.display.RelicDisplayManager;
import com.tricore.monument.effects.ParticleManager;
import com.tricore.monument.effects.SoundManager;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Orchestrates the one-shot Monument cinematics — relic insertion, energy travelling to the Core, per-stage
 * Core pulses, and the 12/12 completion finale. Each is a short, bounded scheduled sequence (never a
 * persistent loop; ambient effects live in {@link com.tricore.monument.effects.MonumentEffectScheduler}).
 *
 * <p>Pedestals are "locked" for the duration of their insertion animation so a burst of clicks can't
 * re-trigger the sequence (functional double-insertion is already prevented by immediate persistence).
 */
public final class AnimationManager {

    private final Plugin plugin;
    private volatile MonumentConfig config;
    private final ParticleManager particles;
    private final SoundManager sounds;
    private final RelicDisplayManager displays;
    private final MiniMessage mm = MiniMessage.miniMessage();

    private final Set<String> locked = ConcurrentHashMap.newKeySet();

    public AnimationManager(Plugin plugin, MonumentConfig config, ParticleManager particles, SoundManager sounds,
                            RelicDisplayManager displays) {
        this.plugin = plugin;
        this.config = config;
        this.particles = particles;
        this.sounds = sounds;
        this.displays = displays;
    }

    public void applyConfig(MonumentConfig config) {
        this.config = config;
    }

    public boolean isLocked(String relicId) {
        return locked.contains(relicId);
    }

    /** Cancels all lock state (on reload/disable) — running tasks finish harmlessly. */
    public void clearLocks() {
        locked.clear();
    }

    // ------------------------------------------------------------------ insertion

    /** The 3–5s insertion sequence: spiral inward → relic appears → energy travels to the Core. */
    public void playInsertion(Pedestal pedestal, RelicDefinition def) {
        String relicId = pedestal.relicId();
        Location display = pedestal.displayLocation();
        Location particleLoc = pedestal.particleLocation();
        if (display == null || display.getWorld() == null) return;
        final Location center = particleLoc != null ? particleLoc : display;
        final Particle primary = def != null && def.primary() != null ? def.primary() : Particle.END_ROD;
        final int spiral = config.insertSpiralTicks;
        final int total = Math.max(spiral + 1, config.insertLockTicks);

        locked.add(relicId);
        sounds.play("insert-start", display);

        new BukkitRunnable() {
            int t = 0;
            boolean appeared = false;

            @Override
            public void run() {
                if (center.getWorld() == null) {
                    locked.remove(relicId);
                    cancel();
                    return;
                }
                if (t <= spiral) {
                    double p = spiral == 0 ? 1.0 : (double) t / spiral;
                    particles.spiralIn(center, primary, p);
                }
                if (!appeared && t >= spiral) {
                    appeared = true;
                    displays.ensureDisplay(relicId, true); // the relic materialises in sync with the burst
                    particles.burst(display, primary, 20, 0.3);
                    sounds.play("relic-appear", display);
                    sounds.play("insert-complete", display);
                    playEnergyPath(pedestal, primary);
                }
                if (t >= total) {
                    locked.remove(relicId);
                    cancel();
                    return;
                }
                t++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    // ------------------------------------------------------------------ energy path

    /** Animates a particle stream from a pedestal to the Core along its configured waypoints. */
    public void playEnergyPath(Pedestal pedestal, Particle particle) {
        List<Location> pts = new ArrayList<>(pedestal.energyPath());
        if (pts.size() < 2) {
            // Fall back to a straight line from the pedestal to the Core.
            pts.clear();
            Location start = pedestal.particleLocation();
            Location core = config.core().location();
            if (start != null) pts.add(start);
            if (core != null) pts.add(core);
        }
        if (pts.size() < 2) return;
        final World w = pts.get(0).getWorld();
        if (w == null) return;
        final Particle p = particle != null ? particle : Particle.END_ROD;
        final int seg = config.energySegmentTicks;
        final int steps = (pts.size() - 1) * seg;
        final List<Location> path = pts;

        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (t > steps) {
                    Location end = path.get(path.size() - 1);
                    particles.pulse(end, p, 12, 0.8);
                    sounds.play("energy-arrive", end);
                    cancel();
                    return;
                }
                double global = (double) t / seg;
                int idx = Math.min((int) global, path.size() - 2);
                double frac = global - idx;
                Location a = path.get(idx), b = path.get(idx + 1);
                double x = a.getX() + (b.getX() - a.getX()) * frac;
                double y = a.getY() + (b.getY() - a.getY()) * frac;
                double z = a.getZ() + (b.getZ() - a.getZ()) * frac;
                for (int i = 0; i < config.energyParticlesPerStep; i++) {
                    w.spawnParticle(p, x, y, z, 1, 0.02, 0.02, 0.02, 0);
                }
                t++;
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    // ------------------------------------------------------------------ core stage pulse

    /** A quick Core reaction when a milestone stage is reached. */
    public void playCoreStagePulse(int stage) {
        Location core = config.core().location();
        if (core == null || core.getWorld() == null) return;
        CoreSettings.Stage s = config.core().stage(stage);
        Particle particle = s != null ? s.particle() : Particle.END_ROD;
        particles.pulse(core, particle, 16, 1.4);
        particles.burst(core, particle, 24, 0.5);
        if (s != null && s.beacon()) particles.beam(core, particle, 24);
    }

    // ------------------------------------------------------------------ completion finale

    /** The 12/12 cinematic: every pedestal fires energy inward, then the Core erupts and titles show. */
    public void playCompletion(Set<String> activatedRelics) {
        for (String relicId : activatedRelics) {
            Pedestal p = config.pedestal(relicId);
            if (p == null || !p.isSetUp()) continue;
            RelicDefinition def = config.relic(relicId);
            playEnergyPath(p, def != null ? def.primary() : Particle.END_ROD);
        }

        final Location core = config.core().location();
        // Give the energy streams a moment to converge before the Core erupts.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (core != null && core.getWorld() != null) {
                sounds.play("complete", core);
                particles.pulse(core, Particle.END_ROD, 32, 2.0);
                particles.burst(core, Particle.FIREWORK, 40, 0.6);
                particles.burst(core, Particle.END_ROD, 30, 0.5);
                particles.beam(core, Particle.END_ROD, 40);
                core.getWorld().strikeLightningEffect(core); // visual only, no damage/fire
            }
            String sub = config.msgCompleteSubtitle;
            Title title = Title.title(
                    mm.deserialize(config.msgCompleteTitle),
                    mm.deserialize(sub,
                            Placeholder.unparsed("count", String.valueOf(activatedRelics.size())),
                            Placeholder.unparsed("total", String.valueOf(config.relicCount()))),
                    Title.Times.times(Duration.ofMillis(500), Duration.ofMillis(3500), Duration.ofMillis(1000)));
            for (Player pl : Bukkit.getOnlinePlayers()) pl.showTitle(title);
        }, Math.max(20L, (long) config.energySegmentTicks * 3));
    }
}
