package com.tricore.monument.config;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Immutable snapshot of {@code monument.yml}. Rebuilt on load/reload; managers read from the current
 * snapshot. Geometry (regions, display points, lights, energy paths) is normally filled in by the in-game
 * setup commands rather than by hand, so any unset field simply leaves that pedestal "not set up" and the
 * module logs/handles it gracefully.
 */
public final class MonumentConfig {

    private static final Logger LOG = Logger.getLogger("TriCore-Monument");

    // Config is re-parsed on every reload (and a reload can be triggered repeatedly, e.g. by a WorldLoadEvent from
    // another plugin that keeps loading/unloading a world). Remember which invalid material/particle paths we've
    // already warned about so the console isn't spammed with the same message every few seconds.
    private static final java.util.Set<String> WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    // --- relics / pedestals (insertion order = slot order) ---
    private final Map<String, RelicDefinition> relics = new LinkedHashMap<>();
    private final Map<String, Pedestal> pedestals = new LinkedHashMap<>();

    /** World names referenced by geometry that weren't loaded at parse time (so a WorldLoadEvent can re-parse). */
    private final java.util.Set<String> unresolvedWorlds = new java.util.HashSet<>();

    // --- progression ---
    public final int[] thresholds;   // length 4: relic counts entering stages I..IV
    private final CoreSettings core;

    // --- animation / display timings (ticks unless noted) ---
    public final int insertLockTicks;
    public final int insertSpiralTicks;
    public final int energySegmentTicks;
    public final int energyParticlesPerStep;

    public final boolean useItemModels;   // apply resource-pack item_model keys (turn on once a pack exists)
    public final double displayScale;     // default; per-relic scale overrides
    public final int displayBrightness;   // 0..15 block light shown on the display
    public final float displayViewRange;
    public final double bobAmplitude;
    public final int bobCycleTicks;
    public final int rotationTicks;       // ticks for one full spin

    public final int animationPeriodTicks; // display transform update cadence
    public final int ambientPeriodTicks;   // ambient particle cadence
    public final double renderRadius;       // only render effects within this many blocks of a player

    // --- protection ---
    public final boolean protectDisplays;
    public final boolean protectLights;
    public final boolean protectCore;
    public final boolean protectExplosions;
    public final String bypassPermission;

    // --- messages (MiniMessage) ---
    public final String msgBroadcast;
    public final String msgAlreadyPlaced;
    public final String msgWrongPedestal;
    public final String msgNotSetUp;
    public final String msgCompleteTitle;
    public final String msgCompleteSubtitle;

    // --- sounds (by event name) ---
    private final Map<String, SoundSpec> sounds = new LinkedHashMap<>();

    private MonumentConfig(FileConfiguration c) {
        // ---------- progression thresholds ----------
        List<Integer> th = c.getIntegerList("stage-thresholds");
        int[] def = {3, 6, 9, 12};
        thresholds = new int[4];
        for (int i = 0; i < 4; i++) thresholds[i] = i < th.size() ? th.get(i) : def[i];

        // ---------- timings / display ----------
        insertLockTicks = c.getInt("animation.insert-lock-ticks", 100);
        insertSpiralTicks = c.getInt("animation.insert-spiral-ticks", 40);
        energySegmentTicks = Math.max(1, c.getInt("animation.energy-segment-ticks", 12));
        energyParticlesPerStep = Math.max(1, c.getInt("animation.energy-particles-per-step", 1));

        // Off by default: without a resource pack, a custom item_model renders as the missing-texture model.
        useItemModels = c.getBoolean("use-item-models", false);
        displayScale = c.getDouble("display.scale", 0.5);
        displayBrightness = clampInt(c.getInt("display.brightness", 15), 0, 15);
        displayViewRange = (float) c.getDouble("display.view-range", 1.0);
        bobAmplitude = c.getDouble("display.bob-amplitude", 0.14);
        bobCycleTicks = Math.max(20, c.getInt("display.bob-cycle-ticks", 70));
        rotationTicks = Math.max(20, c.getInt("display.rotation-ticks", 300));

        animationPeriodTicks = Math.max(1, c.getInt("effects.animation-period-ticks", 10));
        ambientPeriodTicks = Math.max(1, c.getInt("effects.ambient-period-ticks", 15));
        renderRadius = Math.max(8, c.getDouble("effects.render-radius", 48));

        protectDisplays = c.getBoolean("protection.displays", true);
        protectLights = c.getBoolean("protection.lights", true);
        protectCore = c.getBoolean("protection.core", true);
        protectExplosions = c.getBoolean("protection.explosions", true);
        bypassPermission = c.getString("protection.bypass-permission", "tricore.monument.admin");

        msgBroadcast = c.getString("messages.broadcast",
                "<gold>✦ THE MONUMENT ✦</gold><newline><white><player></white> <gray>has placed the</gray> "
                        + "<relic><gray>.</gray><newline><yellow>Monument Progress: "
                        + "<white><count></white>/<white><total></white>");
        msgAlreadyPlaced = c.getString("messages.already-placed", "<red>This relic has already been placed.");
        msgWrongPedestal = c.getString("messages.wrong-pedestal", "<red>This relic does not belong here.");
        msgNotSetUp = c.getString("messages.not-set-up", "<red>This pedestal isn't configured yet.");
        msgCompleteTitle = c.getString("messages.complete-title",
                "<gradient:#FFD700:#FFFFFF><bold>THE MONUMENT IS COMPLETE</bold></gradient>");
        msgCompleteSubtitle = c.getString("messages.complete-subtitle",
                "<yellow><count> / <total> RELICS");

        // ---------- sounds ----------
        loadSound(c, "insert-start", "minecraft:block.respawn_anchor.charge", 1f, 0.7f);
        loadSound(c, "insert-complete", "minecraft:block.beacon.activate", 1f, 1f);
        loadSound(c, "relic-appear", "minecraft:block.amethyst_block.resonate", 1f, 1.2f);
        loadSound(c, "energy-arrive", "minecraft:block.beacon.power_select", 1f, 1f);
        loadSound(c, "stage-up", "minecraft:entity.player.levelup", 1f, 1f);
        loadSound(c, "complete", "minecraft:block.beacon.activate", 1f, 0.6f);
        loadSound(c, "core-pulse", "minecraft:block.amethyst_block.chime", 0.8f, 0.8f);

        // ---------- core (needs no earlier fields) ----------
        core = loadCore(c.getConfigurationSection("core"));

        // ---------- relics + pedestals (loaded last so per-relic scale can fall back to display.scale) ----------
        ConfigurationSection relicSec = c.getConfigurationSection("relics");
        if (relicSec != null) {
            for (String id : relicSec.getKeys(false)) {
                ConfigurationSection r = relicSec.getConfigurationSection(id);
                if (r == null) continue;
                loadRelic(id, r);
            }
        }
    }

    public static MonumentConfig load(FileConfiguration c) {
        return new MonumentConfig(c);
    }

    // ------------------------------------------------------------------ relic loading

    private void loadRelic(String id, ConfigurationSection r) {
        int slot = r.getInt("slot", relics.size() + 1);

        ConfigurationSection item = r.getConfigurationSection("item");
        Material material = Material.NAME_TAG;
        String name = id;
        String model = null;
        Integer cmd = null;
        List<String> lore = new ArrayList<>();
        if (item != null) {
            material = material(item.getString("material"), Material.NAME_TAG, "relics." + id + ".item.material");
            name = item.getString("name", "<white>Relic of " + capitalize(id) + "</white>");
            model = item.getString("model");
            if (item.contains("custom-model-data")) cmd = item.getInt("custom-model-data");
            lore = item.getStringList("lore");
        }

        Particle primary = Particle.END_ROD, secondary = null;
        double pr = 0.55;
        int pa = 2;
        ConfigurationSection parts = r.getConfigurationSection("particles");
        if (parts != null) {
            primary = particle(parts.getString("primary"), Particle.END_ROD, "relics." + id + ".particles.primary");
            secondary = particle(parts.getString("secondary"), null, "relics." + id + ".particles.secondary");
            pr = parts.getDouble("radius", 0.55);
            pa = parts.getInt("amount", 2);
        }
        float scale = (float) r.getDouble("display-scale", displayScale);
        org.bukkit.Color beam = color(r.getString("beam-color"), org.bukkit.Color.AQUA);

        relics.put(id, new RelicDefinition(id, slot, material, name, lore, model, cmd,
                primary, secondary, pr, pa, scale, beam));

        // pedestal geometry
        InteractionRegion region = region(r.getConfigurationSection("interaction-region"), id);
        Location display = location(r.getConfigurationSection("display-location"));
        Location particleLoc = location(r.getConfigurationSection("particle-location"));
        List<LightBlock> lights = lights(r.getMapList("lights"));
        List<Location> path = locations(r.getMapList("energy-path"));
        pedestals.put(id, new Pedestal(id, slot, region, display, particleLoc, lights, path));
    }

    // ------------------------------------------------------------------ core loading

    private CoreSettings loadCore(ConfigurationSection core) {
        if (core == null) return new CoreSettings(null, null, Map.of(), null, defaultBeam());
        Location loc = location(core.getConfigurationSection("location"));
        Location particleLoc = location(core.getConfigurationSection("particle-location"));
        Map<Integer, CoreSettings.Stage> stages = new LinkedHashMap<>();
        for (int i = 1; i <= 4; i++) {
            ConfigurationSection s = core.getConfigurationSection("stage-" + i);
            if (s == null) continue;
            List<LightBlock> lights = lights(s.getMapList("lights"));
            Particle particle = particle(s.getString("particle"), Particle.END_ROD, "core.stage-" + i + ".particle");
            int amount = s.getInt("particle-amount", 6);
            double radius = s.getDouble("particle-radius", 1.5);
            boolean beacon = s.getBoolean("beacon", false);
            String announce = s.getString("announce");
            SoundSpec sound = SoundSpec.parse(s.getString("sound"),
                    (float) s.getDouble("sound-volume", 1.0), (float) s.getDouble("sound-pitch", 1.0));
            stages.put(i, new CoreSettings.Stage(i, lights, particle, amount, radius, beacon, announce, sound));
        }
        CoreSettings.DisplaySpec display = null;
        ConfigurationSection d = core.getConfigurationSection("display");
        if (d != null && d.getString("material") != null) {
            Material mat = material(d.getString("material"), null, "core.display.material");
            if (mat != null) {
                Integer cmd = d.contains("custom-model-data") ? d.getInt("custom-model-data") : null;
                display = new CoreSettings.DisplaySpec(mat, d.getString("model"), cmd,
                        (float) d.getDouble("scale", 1.0), d.getInt("appear-stage", 2));
            }
        }
        return new CoreSettings(loc, particleLoc, stages, display, loadBeam(core.getConfigurationSection("beam")));
    }

    private CoreSettings.BeamSpec defaultBeam() {
        // min-stage 4: the color-changing beam appears once every relic is placed (the finale). Default style is
        // "beacon" (a real beacon beam faked via ProtocolLib packets, colour-cycled); falls back to "display"
        // (a glowing BlockDisplay column) when ProtocolLib is absent.
        return new CoreSettings.BeamSpec(true, 4, 60, 200, 3, 0.2, null, 0, 0, 0, false, 8,
                "beacon", Material.WHITE_STAINED_GLASS, 0.4, Material.CRYING_OBSIDIAN);
    }

    private CoreSettings.BeamSpec loadBeam(ConfigurationSection b) {
        if (b == null) return defaultBeam();
        boolean enabled = b.getBoolean("enabled", true);
        int minStage = b.getInt("min-stage", 4);
        int height = Math.max(1, b.getInt("height", 60));
        int hueCycle = Math.max(4, b.getInt("hue-cycle-ticks", 200));
        int perBlock = Math.max(1, b.getInt("particles-per-block", 3));
        double radius = Math.max(0, b.getDouble("radius", 0.2));
        ConfigurationSection g = b.getConfigurationSection("glass-block");
        String gw = g != null ? g.getString("world") : null;
        boolean hasGlass = gw != null && org.bukkit.Bukkit.getWorld(gw) != null;
        int gx = g != null ? g.getInt("x") : 0;
        int gy = g != null ? g.getInt("y") : 0;
        int gz = g != null ? g.getInt("z") : 0;
        int glassCycle = Math.max(2, b.getInt("glass-cycle-ticks", 8));
        String style = b.getString("style", "beacon").toLowerCase(Locale.ROOT);
        Material block = material(b.getString("block"), Material.WHITE_STAINED_GLASS, "core.beam.block");
        double thickness = Math.max(0.05, b.getDouble("thickness", 0.4));
        Material dormant = material(b.getString("dormant-block"), Material.CRYING_OBSIDIAN, "core.beam.dormant-block");
        return new CoreSettings.BeamSpec(enabled, minStage, height, hueCycle, perBlock, radius,
                gw, gx, gy, gz, hasGlass, glassCycle, style, block, thickness, dormant);
    }

    // ------------------------------------------------------------------ parse helpers

    private void loadSound(FileConfiguration c, String name, String def, float vol, float pitch) {
        String path = "sounds." + name;
        String raw = c.getString(path + ".sound", def);
        float v = (float) c.getDouble(path + ".volume", vol);
        float p = (float) c.getDouble(path + ".pitch", pitch);
        sounds.put(name, SoundSpec.parse(raw, v, p));
    }

    private InteractionRegion region(ConfigurationSection s, String relicId) {
        if (s == null) return null;
        ConfigurationSection min = s.getConfigurationSection("min");
        ConfigurationSection max = s.getConfigurationSection("max");
        String world = s.getString("world");
        if (world == null || min == null || max == null) return null;
        // Treat an all-zero placeholder region as "unset".
        int x1 = min.getInt("x"), y1 = min.getInt("y"), z1 = min.getInt("z");
        int x2 = max.getInt("x"), y2 = max.getInt("y"), z2 = max.getInt("z");
        if (x1 == 0 && y1 == 0 && z1 == 0 && x2 == 0 && y2 == 0 && z2 == 0) return null;
        return InteractionRegion.of(world, x1, y1, z1, x2, y2, z2);
    }

    private Location location(ConfigurationSection s) {
        if (s == null) return null;
        String world = s.getString("world");
        if (world == null) return null;
        org.bukkit.World w = org.bukkit.Bukkit.getWorld(world);
        if (w == null) {
            unresolvedWorlds.add(world); // re-parsed when this world loads (WorldLoadEvent)
            return null;
        }
        return new Location(w, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"));
    }

    private Location locationFromMap(Map<?, ?> m) {
        Object worldO = m.get("world");
        if (worldO == null) return null;
        String world = String.valueOf(worldO);
        org.bukkit.World w = org.bukkit.Bukkit.getWorld(world);
        if (w == null) {
            unresolvedWorlds.add(world);
            return null;
        }
        return new Location(w, dbl(m, "x"), dbl(m, "y"), dbl(m, "z"));
    }

    /** World names that geometry referenced but which weren't loaded when this snapshot was parsed. */
    public java.util.Set<String> unresolvedWorlds() {
        return unresolvedWorlds;
    }

    private List<Location> locations(List<Map<?, ?>> maps) {
        List<Location> out = new ArrayList<>();
        if (maps == null) return out;
        for (Map<?, ?> m : maps) {
            Location l = locationFromMap(m);
            if (l != null) out.add(l);
        }
        return out;
    }

    private List<LightBlock> lights(List<Map<?, ?>> maps) {
        List<LightBlock> out = new ArrayList<>();
        if (maps == null) return out;
        for (Map<?, ?> m : maps) {
            Object locO = m.get("location");
            if (!(locO instanceof Map<?, ?> locM)) continue;
            Object worldO = locM.get("world");
            if (worldO == null) continue;
            int x = (int) dbl(locM, "x"), y = (int) dbl(locM, "y"), z = (int) dbl(locM, "z");
            // Unique per-light key so warnOnce surfaces EVERY distinct bad material (not just the first light's).
            String base = "light " + worldO + " " + x + "," + y + "," + z;
            Material dormant = material(str(m, "dormant"), null, base + " dormant");
            Material active = material(str(m, "active"), null, base + " active");
            int level = (int) dbl(m, "light-level");
            out.add(new LightBlock(String.valueOf(worldO), x, y, z, dormant, active, level));
        }
        return out;
    }

    private org.bukkit.Color color(String hex, org.bukkit.Color def) {
        if (hex == null || hex.isBlank()) return def;
        String s = hex.trim();
        if (s.startsWith("#")) s = s.substring(1);
        try {
            return org.bukkit.Color.fromRGB(Integer.parseInt(s, 16) & 0xFFFFFF);
        } catch (NumberFormatException e) {
            LOG.warning("Monument: invalid beam-color '" + hex + "' — using default.");
            return def;
        }
    }

    private Material material(String name, Material def, String where) {
        if (name == null || name.isBlank()) return def;
        try {
            return Material.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            warnOnce(where, "Monument: unknown material '" + name + "' at " + where + " — using " + def + ".");
            return def;
        }
    }

    /** Logs a config-warning only the first time it's seen for a given path, so repeated reloads don't spam. */
    private static void warnOnce(String where, String message) {
        if (where == null || WARNED.add(where)) LOG.warning(message);
    }

    @SuppressWarnings("deprecation")
    private Particle particle(String name, Particle def, String where) {
        if (name == null || name.isBlank()) return def;
        Particle p;
        try {
            p = Particle.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            warnOnce(where, "Monument: unknown particle '" + name + "' at " + where + " — using " + def + ".");
            return def;
        }
        // The ambient/spiral effects spawn particles without extra data, so a particle that REQUIRES data
        // (e.g. SCULK_CHARGE needs a Float, DUST needs a colour, BLOCK needs a BlockData) would throw every
        // tick. Reject those here and fall back to a safe data-less particle.
        try {
            if (p.getDataType() != Void.class) {
                warnOnce(where, "Monument: particle '" + p + "' at " + where + " needs extra data and can't be used "
                        + "for ambient effects — using " + def + ". Pick a simple particle (e.g. END_ROD, FLAME).");
                return def;
            }
        } catch (Throwable ignored) {
            // If getDataType isn't available for some reason, keep the parsed particle.
        }
        return p;
    }

    private static String str(Map<?, ?> m, String k) {
        Object v = m.get(k);
        return v == null ? null : String.valueOf(v);
    }

    private static double dbl(Map<?, ?> m, String k) {
        Object v = m.get(k);
        return v instanceof Number n ? n.doubleValue() : 0.0;
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    // ------------------------------------------------------------------ accessors

    public Map<String, RelicDefinition> relics() {
        return relics;
    }

    public RelicDefinition relic(String id) {
        return relics.get(id);
    }

    public Pedestal pedestal(String id) {
        return pedestals.get(id);
    }

    public Map<String, Pedestal> pedestals() {
        return pedestals;
    }

    public int relicCount() {
        return relics.size();
    }

    public CoreSettings core() {
        return core;
    }

    public SoundSpec sound(String name) {
        return sounds.getOrDefault(name, SoundSpec.NONE);
    }
}
