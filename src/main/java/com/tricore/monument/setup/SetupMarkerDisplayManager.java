package com.tricore.monument.setup;

import com.tricore.monument.MonumentModule;
import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.challenge.RelicChallenge;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Persistent floating {@link TextDisplay} labels for the admin-placed setup markers: each Unity spot ("Unity
 * Spot N"), each Bond Point ("Bond Point N — activate the Unity area first"), the Nature Sanctuary marker and the
 * Fortune Great-Offering Vault. The Sanctuary and Vault labels also show <b>live progress</b> (e.g. "bring the
 * required animals here (3/9)"), refreshed whenever their challenge advances. They're tagged with TriCore PDC and
 * reconciled from {@code monument.yml} (spawn the wanted ones, update text + position, remove orphans/duplicates),
 * mirroring the pedestal how-to holograms — including a {@link #reconcileChunk chunk-load hook} so a marker whose
 * chunk was unloaded during a reset/move is cleaned up (or spawned) the instant that chunk next loads.
 */
public final class SetupMarkerDisplayManager {

    private final Plugin plugin;
    private final MonumentModule module;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private final NamespacedKey entityKey;
    private final NamespacedKey idKey;

    public SetupMarkerDisplayManager(Plugin plugin, MonumentModule module) {
        this.plugin = plugin;
        this.module = module;
        this.entityKey = new NamespacedKey(plugin, "monument_setup_marker");
        this.idKey = new NamespacedKey(plugin, "monument_setup_marker_id");
    }

    private record Marker(String id, Location loc, Component text) {
    }

    /** Spawn/update every wanted marker; remove any tagged display that's orphaned, moved worlds, or duplicated. */
    public void reconcileAll() {
        Map<String, Marker> wanted = collect();
        Set<String> seen = new HashSet<>();
        for (World w : plugin.getServer().getWorlds()) {
            for (Entity e : w.getEntitiesByClass(TextDisplay.class)) {
                if (!isOurs(e)) continue;
                TextDisplay d = (TextDisplay) e;
                String id = d.getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
                Marker m = id == null ? null : wanted.get(id);
                if (m != null && m.loc().getWorld() != null && m.loc().getWorld().equals(w) && seen.add(id)) {
                    d.teleport(m.loc());
                    style(d);
                    d.text(m.text());
                } else {
                    d.remove(); // orphaned, belongs to another world, or a duplicate of one already handled
                }
            }
        }
        for (Map.Entry<String, Marker> en : wanted.entrySet()) {
            if (seen.contains(en.getKey())) continue;
            Location loc = en.getValue().loc();
            if (loc.getWorld() == null) continue;
            if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) continue; // spawns later
            spawn(en.getValue());
        }
    }

    /**
     * Reconciles only the markers whose location falls in the just-loaded chunk (and cleans up any of our tagged
     * displays that no longer belong there). Called from a ChunkLoadEvent so a marker that was removed or moved
     * while its chunk was unloaded — e.g. after {@code /tricore monument resetunity} or re-using the Sanctuary
     * wand at a new spot — is removed/spawned the moment a player returns to it, instead of lingering forever.
     */
    public void reconcileChunk(World w, int chunkX, int chunkZ) {
        if (w == null || !w.isChunkLoaded(chunkX, chunkZ)) return;
        Map<String, Marker> wanted = collect();
        Set<String> seen = new HashSet<>();
        for (Entity e : w.getChunkAt(chunkX, chunkZ).getEntities()) {
            if (!(e instanceof TextDisplay d) || !isOurs(e)) continue;
            String id = d.getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
            Marker m = id == null ? null : wanted.get(id);
            if (m != null && inChunk(m.loc(), w, chunkX, chunkZ) && seen.add(id)) {
                d.teleport(m.loc());
                style(d);
                d.text(m.text());
            } else {
                d.remove(); // orphaned, moved world/chunk, or a duplicate — this is the stale-marker self-heal
            }
        }
        for (Map.Entry<String, Marker> en : wanted.entrySet()) {
            if (seen.contains(en.getKey())) continue;
            if (inChunk(en.getValue().loc(), w, chunkX, chunkZ)) spawn(en.getValue());
        }
    }

    /** Cheap live-progress refresh: re-sets the text on already-spawned markers (no spawn/teleport/removal). */
    public void refreshText() {
        Map<String, Marker> wanted = collect();
        if (wanted.isEmpty()) return;
        for (World w : plugin.getServer().getWorlds()) {
            for (Entity e : w.getEntitiesByClass(TextDisplay.class)) {
                if (!isOurs(e)) continue;
                TextDisplay d = (TextDisplay) e;
                String id = d.getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
                Marker m = id == null ? null : wanted.get(id);
                if (m != null) d.text(m.text());
            }
        }
    }

    /** Hard-removes every setup-marker hologram from all loaded worlds. */
    public void removeAll() {
        for (World w : plugin.getServer().getWorlds()) {
            for (Entity e : w.getEntitiesByClass(TextDisplay.class)) {
                if (isOurs(e)) e.remove();
            }
        }
    }

    // ------------------------------------------------------------------ wanted set

    private Map<String, Marker> collect() {
        Map<String, Marker> out = new LinkedHashMap<>();
        YamlConfiguration raw = module.raw();
        if (raw == null) return out;

        List<Map<?, ?>> spots = raw.getMapList("challenges.unity.spots");
        for (int i = 0; i < spots.size(); i++) {
            Location loc = readMap(spots.get(i), 1.6);
            if (loc != null) {
                String id = "unity-spot:" + i;
                out.put(id, new Marker(id, loc, text("<gradient:#FFD700:#FF88FF><b>Unity Spot " + (i + 1)
                        + "</b></gradient>\n<gray>Stand here to begin the Trial of Unity")));
            }
        }

        List<Map<?, ?>> bonds = raw.getMapList("challenges.unity.bond-points");
        for (int i = 0; i < bonds.size(); i++) {
            Location loc = readMap(bonds.get(i), 1.6);
            if (loc != null) {
                String id = "bond:" + i;
                out.put(id, new Marker(id, loc, text("<gradient:#55FFFF:#FFFFFF><b>Bond Point " + (i + 1)
                        + "</b></gradient>\n<gray>Activate the Unity area first to use this")));
            }
        }

        Location sanct = readSection(raw.getConfigurationSection("challenges.nature.sanctuary-marker"), 0.5);
        if (sanct != null) {
            out.put("sanctuary", new Marker("sanctuary", sanct,
                    text("<gradient:#55FF55:#AAFFAA><b>Sanctuary</b></gradient>"
                            + "\n<gray>Bring the required animals here " + progressSuffix("nature"))));
        }

        Location vault = readVault(raw.getConfigurationSection("challenges.fortune.vault"));
        if (vault != null) {
            out.put("vault", new Marker("vault", vault,
                    text("<gradient:#FFD700:#FFAA00><b>The Great Offering</b></gradient>"
                            + "\n<gray>Right-click with the offering " + progressSuffix("fortune"))));
        }
        return out;
    }

    /** Live progress fragment for a relic's marker, e.g. {@code <white>(3/9)} or {@code <green>(Complete)}. */
    private String progressSuffix(String relicId) {
        ChallengeManager cm = module.challengeManager();
        if (cm == null) return "";
        RelicChallenge c = cm.challenge(relicId);
        if (c == null) return "";
        int cur = c.progressCurrent();
        int tgt = Math.max(1, c.progressTarget());
        if (c.isObjectiveComplete() || cur >= tgt) return "<green>(Complete)";
        return "<white>(" + cur + "/" + tgt + ")";
    }

    // ------------------------------------------------------------------ display plumbing

    private boolean isOurs(Entity e) {
        return "true".equals(e.getPersistentDataContainer().get(entityKey, PersistentDataType.STRING));
    }

    private static boolean inChunk(Location loc, World w, int cx, int cz) {
        return loc != null && w.equals(loc.getWorld())
                && (loc.getBlockX() >> 4) == cx && (loc.getBlockZ() >> 4) == cz;
    }

    private void spawn(Marker m) {
        Location loc = m.loc();
        World w = loc.getWorld();
        if (w == null) return;
        w.spawn(loc, TextDisplay.class, d -> {
            var pdc = d.getPersistentDataContainer();
            pdc.set(entityKey, PersistentDataType.STRING, "true");
            pdc.set(idKey, PersistentDataType.STRING, m.id());
            style(d);
            d.text(m.text());
        });
    }

    private void style(TextDisplay d) {
        d.setBillboard(Display.Billboard.CENTER);
        d.setSeeThrough(true);
        d.setDefaultBackground(false);
        d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
        d.setAlignment(TextDisplay.TextAlignment.CENTER);
        d.setBrightness(new Display.Brightness(15, 15));
        d.setInvulnerable(true);
        d.setPersistent(true);
        d.setViewRange(2.0f);
        d.setTransformation(new Transformation(
                new Vector3f(), new AxisAngle4f(), new Vector3f(1f, 1f, 1f), new AxisAngle4f()));
    }

    private Component text(String mini) {
        return mm.deserialize(mini);
    }

    private Location readMap(Map<?, ?> m, double yOffset) {
        if (m == null) return null;
        Object wo = m.get("world");
        if (wo == null) return null;
        World w = plugin.getServer().getWorld(String.valueOf(wo));
        if (w == null) return null;
        return new Location(w, num(m.get("x")), num(m.get("y")) + yOffset, num(m.get("z")));
    }

    private Location readSection(ConfigurationSection s, double yOffset) {
        if (s == null) return null;
        String world = s.getString("world");
        if (world == null) return null;
        World w = plugin.getServer().getWorld(world);
        if (w == null) return null;
        return new Location(w, s.getDouble("x"), s.getDouble("y") + yOffset, s.getDouble("z"));
    }

    /** The Vault block is stored as raw block coords (from setvault); float the label centered above it. */
    private Location readVault(ConfigurationSection s) {
        if (s == null) return null;
        String world = s.getString("world");
        if (world == null) return null;
        World w = plugin.getServer().getWorld(world);
        if (w == null) return null;
        return new Location(w, s.getInt("x") + 0.5, s.getInt("y") + 1.4, s.getInt("z") + 0.5);
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0.0;
    }
}
