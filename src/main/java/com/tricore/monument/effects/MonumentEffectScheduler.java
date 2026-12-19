package com.tricore.monument.effects;

import com.tricore.monument.MonumentManager;
import com.tricore.monument.config.CoreSettings;
import com.tricore.monument.config.MonumentConfig;
import com.tricore.monument.config.Pedestal;
import com.tricore.monument.config.RelicDefinition;
import com.tricore.monument.display.CoreDisplayManager;
import com.tricore.monument.display.RelicDisplayManager;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Set;

/**
 * The <b>single</b> Monument effects loop (no per-relic tasks). Once per tick it advances two cadences: the
 * display bob/rotation ({@code effects.animation-period-ticks}) and the ambient relic/Core particles
 * ({@code effects.ambient-period-ticks}). Everything is gated by {@link ParticleManager#shouldRender} so a
 * pedestal in an unloaded chunk, or with no player nearby, costs nothing.
 */
public final class MonumentEffectScheduler {

    private final Plugin plugin;
    private volatile MonumentConfig config;
    private final MonumentManager manager;
    private final ParticleManager particles;
    private final RelicDisplayManager displays;
    private final CoreDisplayManager coreDisplay;
    private final BeaconBeamPackets beacon;

    private BukkitTask task;
    private long tick;

    public MonumentEffectScheduler(Plugin plugin, MonumentConfig config, MonumentManager manager,
                                   ParticleManager particles, RelicDisplayManager displays,
                                   CoreDisplayManager coreDisplay, BeaconBeamPackets beacon) {
        this.plugin = plugin;
        this.config = config;
        this.manager = manager;
        this.particles = particles;
        this.displays = displays;
        this.coreDisplay = coreDisplay;
        this.beacon = beacon;
    }

    public void applyConfig(MonumentConfig config) {
        this.config = config;
    }

    public void start() {
        stop();
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::run, 1L, 1L);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (beacon != null) beacon.clearAll(config.core().location()); // restore any fake beacon blocks
    }

    private void run() {
        tick++;
        Set<String> activated = manager.activatedView(); // read-only, no per-tick allocation
        boolean idle = activated.isEmpty() && manager.getCurrentStage() == 0;

        if (!idle) {
            if (tick % config.animationPeriodTicks == 0) {
                displays.animate(activated, tick, particles::shouldRender);
                coreDisplay.animate(tick, particles::shouldRender);
            }
            if (tick % config.ambientPeriodTicks == 0) {
                ambientRelics(activated);
                ambientCore();
            }
        }
        // Beams render on a faster cadence so they read as solid, always-on beams rather than pulsing on the
        // slow ambient period. The pedestal -> Core beams stay lit continuously for as long as their relic is
        // inserted. The Core column runs even when idle: below the beam's min-stage it masks any REAL beacon at
        // the Core so no vanilla beam shows until completion (and its off-state clean-up restores masked/faked
        // blocks after a reset).
        if (tick % BEAM_TICKS == 0) {
            if (!idle) ambientBeams(activated);
            renderCoreBeam();
        }
    }

    private static final int BEAM_TICKS = 5;

    /** Drives the color-changing Core beam: real beacon beam via packets, a glowing BlockDisplay, or particles. */
    private void renderCoreBeam() {
        CoreSettings.BeamSpec beam = config.core().beam();
        Location core = config.core().location();
        if (beam == null || !beam.enabled()) {
            coreDisplay.removeBeam();
            beacon.clearAll(core);
            return;
        }
        int stage = manager.getCurrentStage();
        boolean useBeacon = beam.is("beacon") && beacon.isAvailable();

        if (useBeacon) {
            coreDisplay.removeBeam();
            if (core == null || core.getWorld() == null) {
                beacon.clearAll(core);
            } else if (stage >= beam.minStage()) {
                // Cycle the tint through the dye colours a beacon beam supports.
                Material glass = GLASS[(int) ((tick / Math.max(1, beam.glassCycleTicks())) % GLASS.length)];
                beacon.update(core, glass, config.renderRadius);
            } else {
                // Not complete yet: mask any real beacon at the Core so no vanilla beam shows before the finale.
                beacon.mask(core, beam.dormantBlock(), config.renderRadius);
            }
        } else if (beam.is("particle")) {
            beacon.clearAll(core);
            coreDisplay.removeBeam();
            if (stage >= beam.minStage()) {
                Location loc = config.core().particleLocation();
                if (loc != null && particles.shouldRender(loc)) {
                    org.bukkit.Color color = ParticleManager.hsvToColor((double) (tick % beam.hueCycleTicks()) / beam.hueCycleTicks());
                    particles.coloredBeam(loc, color, beam.height(), beam.particlesPerBlock(), beam.radius());
                }
            }
        } else {
            // "display" (or "beacon" with ProtocolLib missing) → glowing BlockDisplay column.
            beacon.clearAll(core);
            coreDisplay.updateBeam(stage, tick, particles::shouldRender);
        }
        if (beam.hasGlass()) cycleRealBeaconGlass(beam);
    }

    /** Persistent coloured beam from each activated relic's pedestal to the Core (each relic's own colour). */
    private void ambientBeams(Set<String> activated) {
        Location core = config.core().location();
        if (core == null || core.getWorld() == null) return;
        boolean coreVisible = particles.shouldRender(core);
        for (String relicId : activated) {
            Pedestal pedestal = config.pedestal(relicId);
            if (pedestal == null) continue;
            RelicDefinition def = config.relic(relicId);
            if (def == null) continue;
            Location start = pedestal.particleLocation();
            if (start == null) continue;
            if (!coreVisible && !particles.shouldRender(start)) continue;
            List<Location> path = pedestal.energyPath();
            if (path.size() < 2) path = List.of(start, core);
            particles.coloredPath(path, def.beamColor(), 1.5);
        }
    }

    // ------------------------------------------------------------------ ambient particles

    private void ambientRelics(Set<String> activated) {
        double phase = tick * 0.06;
        for (String relicId : activated) {
            Pedestal pedestal = config.pedestal(relicId);
            if (pedestal == null) continue;
            Location loc = pedestal.particleLocation();
            if (loc == null || !particles.shouldRender(loc)) continue;
            RelicDefinition def = config.relic(relicId);
            if (def == null) continue;

            particles.orbit(loc, def.primary(), Math.max(1, def.particleAmount()), def.particleRadius(), phase);
            // Occasional secondary flourishes so it breathes without spamming.
            if (def.secondary() != null && (tick / config.ambientPeriodTicks) % 3 == 0) {
                particles.rising(loc, def.secondary());
            }
            if ((tick / config.ambientPeriodTicks) % 8 == 0) {
                particles.pulse(loc, def.primary(), 6, def.particleRadius() * 1.3);
            }
        }
    }

    private void ambientCore() {
        int stage = manager.getCurrentStage();
        if (stage < 1) return;
        CoreSettings.Stage s = config.core().stage(stage);
        if (s == null) return;
        Location loc = config.core().particleLocation();
        if (loc == null || !particles.shouldRender(loc)) return;

        double phase = tick * 0.04;
        particles.orbit(loc, s.particle(), s.particleAmount(), s.particleRadius(), phase);
        if ((tick / config.ambientPeriodTicks) % 4 == 0) {
            particles.rising(loc, s.particle());
        }
        if (s.beacon() && (tick / config.ambientPeriodTicks) % 10 == 0) {
            particles.beam(loc, s.particle(), 20);
        }
    }

    /** If a real vanilla beacon's stained-glass block is configured, advance its colour so the beam changes hue. */
    private void cycleRealBeaconGlass(CoreSettings.BeamSpec beam) {
        if (!beam.hasGlass() || tick % beam.glassCycleTicks() != 0) return;
        org.bukkit.World w = org.bukkit.Bukkit.getWorld(beam.glassWorld());
        if (w == null || !w.isChunkLoaded(beam.glassX() >> 4, beam.glassZ() >> 4)) return;
        org.bukkit.Material glass = GLASS[(int) ((tick / beam.glassCycleTicks()) % GLASS.length)];
        w.getBlockAt(beam.glassX(), beam.glassY(), beam.glassZ()).setType(glass, false);
    }

    /** Stained-glass colours cycled to tint a real beacon beam. */
    private static final org.bukkit.Material[] GLASS = {
            org.bukkit.Material.RED_STAINED_GLASS, org.bukkit.Material.ORANGE_STAINED_GLASS,
            org.bukkit.Material.YELLOW_STAINED_GLASS, org.bukkit.Material.LIME_STAINED_GLASS,
            org.bukkit.Material.GREEN_STAINED_GLASS, org.bukkit.Material.CYAN_STAINED_GLASS,
            org.bukkit.Material.LIGHT_BLUE_STAINED_GLASS, org.bukkit.Material.BLUE_STAINED_GLASS,
            org.bukkit.Material.PURPLE_STAINED_GLASS, org.bukkit.Material.MAGENTA_STAINED_GLASS,
            org.bukkit.Material.PINK_STAINED_GLASS, org.bukkit.Material.WHITE_STAINED_GLASS,
    };
}
