package com.tricore.monument.display;

import com.tricore.monument.config.MonumentConfig;
import com.tricore.monument.config.Pedestal;
import com.tricore.monument.config.RelicDefinition;
import com.tricore.monument.relic.RelicItemFactory;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Owns the permanent floating {@link ItemDisplay} for each activated relic. Displays are real, persistent
 * entities (they survive restarts on their own), tagged in their PDC so the module can find, deduplicate and
 * recreate them:
 *
 * <pre>
 *   tricore:monument_entity   = "true"
 *   tricore:monument_type     = "relic_display"
 *   tricore:monument_relic_id = "&lt;id&gt;"
 * </pre>
 *
 * <p>Animation is done with interpolated {@link Transformation}s updated on a slow cadence by the central
 * effects scheduler — never a per-tick teleport — so bobbing and rotation stay smooth and cheap.
 */
public final class RelicDisplayManager {

    private static final float GROW_IN_TICKS = 12f;

    private final Plugin plugin;
    private volatile MonumentConfig config;
    private final RelicItemFactory factory;
    private final MiniMessage mm = MiniMessage.miniMessage();

    private final NamespacedKey entityKey;
    private final NamespacedKey typeKey;
    private final NamespacedKey relicIdKey;
    private final NamespacedKey previewKey; // marks a non-persistent setup-preview display

    /** relicId -> real display entity UUID (resolved to the live entity on demand). */
    private final Map<String, UUID> displays = new ConcurrentHashMap<>();
    /** relicId -> transient preview display UUID (shown during setup, replaced by the real one on activation). */
    private final Map<String, UUID> previews = new ConcurrentHashMap<>();

    public RelicDisplayManager(Plugin plugin, MonumentConfig config, RelicItemFactory factory) {
        this.plugin = plugin;
        this.config = config;
        this.factory = factory;
        this.entityKey = new NamespacedKey(plugin, "monument_entity");
        this.typeKey = new NamespacedKey(plugin, "monument_type");
        this.relicIdKey = new NamespacedKey(plugin, "monument_relic_id");
        this.previewKey = new NamespacedKey(plugin, "monument_preview");
    }

    public void applyConfig(MonumentConfig config) {
        this.config = config;
    }

    // ------------------------------------------------------------------ reconciliation

    /**
     * Brings the world in line with saved state: exactly one display per activated relic, none for the rest,
     * no duplicates. Loads each pedestal's chunk briefly so persistent displays are always found (avoiding a
     * duplicate spawn when the chunk was unloaded at startup).
     */
    public void reconcile(java.util.Set<String> activated) {
        for (String relicId : config.pedestals().keySet()) {
            if (activated.contains(relicId)) {
                ensureDisplay(relicId, false);
            } else {
                removeDisplay(relicId);
            }
        }
    }

    /**
     * Self-heal pass for the floating relic displays: for each activated relic whose chunk is <b>already
     * loaded</b>, make sure exactly one display is present, respawning it if a third-party entity-clear plugin
     * (or chunk churn) removed it. Never force-loads a chunk — persistent displays in unloaded chunks are
     * restored by the server on their own when the chunk loads again.
     */
    public void heal(java.util.Set<String> activated) {
        for (String relicId : activated) {
            Pedestal pedestal = config.pedestal(relicId);
            if (pedestal == null) continue;
            Location loc = pedestal.displayLocation();
            if (loc == null || loc.getWorld() == null) continue;
            if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) continue; // don't force-load
            ItemDisplay tracked = display(relicId);
            if (tracked != null && tracked.isValid()) continue; // still there — nothing to do
            ensureDisplay(relicId, false); // chunk is loaded, so this adopts/respawns without force-loading
        }
    }

    /** Recovers the floating relic display for any activated relic whose spot is in the just-loaded chunk. */
    public void reconcileChunk(java.util.Set<String> activated, World w, int chunkX, int chunkZ) {
        for (String relicId : activated) {
            Pedestal pedestal = config.pedestal(relicId);
            if (pedestal == null) continue;
            Location loc = pedestal.displayLocation();
            if (loc == null || !w.equals(loc.getWorld())) continue;
            if ((loc.getBlockX() >> 4) == chunkX && (loc.getBlockZ() >> 4) == chunkZ) ensureDisplay(relicId, false);
        }
    }

    /** Ensures a single display exists for {@code relicId}; spawns one if missing. */
    public void ensureDisplay(String relicId, boolean animateIn) {
        clearPreview(relicId); // a real display supersedes any setup preview
        Pedestal pedestal = config.pedestal(relicId);
        if (pedestal == null) return;
        Location loc = pedestal.displayLocation();
        if (loc == null || loc.getWorld() == null) {
            plugin.getLogger().warning("Monument: relic '" + relicId + "' is activated but has no display-location "
                    + "configured — cannot show its floating relic. Use /tricore monument setup " + relicId + " display.");
            return;
        }

        // If we already track this relic's display, reuse it — reposition it if the configured location moved
        // (so a /setup display change never leaves an orphan) and remove any stray duplicates at the target.
        ItemDisplay tracked = display(relicId);
        if (tracked != null) {
            if (!sameSpot(tracked.getLocation(), loc)) tracked.teleport(loc);
            refresh(tracked, relicId);
            for (ItemDisplay d : findTagged(loc, relicId)) {
                if (!d.getUniqueId().equals(tracked.getUniqueId())) d.remove();
            }
            displays.put(relicId, tracked.getUniqueId());
            return;
        }

        // Not tracked: adopt an existing persistent display at the location, or spawn a fresh one.
        List<ItemDisplay> found = findTagged(loc, relicId);
        ItemDisplay keep = null;
        for (ItemDisplay d : found) {
            if (keep == null) {
                keep = d;
            } else {
                d.remove(); // duplicate
            }
        }
        if (keep == null) {
            spawn(relicId, loc, animateIn);
        } else {
            if (!sameSpot(keep.getLocation(), loc)) keep.teleport(loc);
            refresh(keep, relicId);
            displays.put(relicId, keep.getUniqueId());
        }
    }

    /** True if two locations are the same world and effectively the same point. */
    private static boolean sameSpot(Location a, Location b) {
        return a.getWorld() != null && a.getWorld().equals(b.getWorld()) && a.distanceSquared(b) < 0.0004;
    }

    /** Removes any display(s) for {@code relicId}. */
    public void removeDisplay(String relicId) {
        UUID id = displays.remove(relicId);
        if (id != null) {
            Entity e = org.bukkit.Bukkit.getEntity(id);
            if (e != null) e.remove();
        }
        Pedestal pedestal = config.pedestal(relicId);
        if (pedestal == null) return;
        Location loc = pedestal.displayLocation();
        if (loc == null || loc.getWorld() == null) return;
        // Don't force-load the chunk just to look for strays: a persistent display in an unloaded chunk for a
        // non-activated relic can't be duplicated right now (we're not spawning), so skip until it's loaded.
        if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) return;
        for (ItemDisplay d : findTagged(loc, relicId)) {
            if (!isPreview(d)) d.remove(); // leave setup previews alone
        }
    }

    // ------------------------------------------------------------------ setup previews

    /**
     * Shows a transient, non-persistent <b>text hologram</b> above {@code relicId}'s pedestal block ("Insert
     * this relic here" + the relic's name), so an admin placing pedestals with the wand can see which relic
     * goes where. No item is shown. Removed once the relic is inserted, and cleared on restart.
     */
    public void showPreview(String relicId) {
        Pedestal pedestal = config.pedestal(relicId);
        if (pedestal == null) return;
        Location loc = pedestal.displayLocation();
        if (loc == null || loc.getWorld() == null) return;
        clearPreview(relicId);
        RelicDefinition def = config.relic(relicId);
        String name = def != null ? def.nameMini() : relicId;
        Component text = mm.deserialize(name)
                .append(Component.text("\n"))
                .append(mm.deserialize("<yellow>Insert this relic here"));
        World w = loc.getWorld();
        w.getChunkAt(loc);
        Location at = loc.clone().add(0, 0.9, 0); // float the label above the pedestal block
        TextDisplay display = w.spawn(at, TextDisplay.class, d -> {
            d.text(text);
            d.setBillboard(Display.Billboard.CENTER); // always faces the player
            d.setSeeThrough(true);
            d.setDefaultBackground(false);
            d.setBackgroundColor(org.bukkit.Color.fromARGB(0, 0, 0, 0)); // no background box
            d.setAlignment(TextDisplay.TextAlignment.CENTER);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setInvulnerable(true);
            d.setPersistent(false); // transient setup aid; gone on restart
            var pdc = d.getPersistentDataContainer();
            pdc.set(entityKey, PersistentDataType.STRING, "true");
            pdc.set(typeKey, PersistentDataType.STRING, "preview_text");
            pdc.set(relicIdKey, PersistentDataType.STRING, relicId);
            pdc.set(previewKey, PersistentDataType.STRING, "true");
        });
        previews.put(relicId, display.getUniqueId());
    }

    /** Removes the preview hologram for {@code relicId}, if any. */
    public void clearPreview(String relicId) {
        UUID id = previews.remove(relicId);
        if (id != null) {
            Entity e = org.bukkit.Bukkit.getEntity(id);
            if (e != null) e.remove();
        }
        Pedestal pedestal = config.pedestal(relicId);
        Location loc = pedestal != null ? pedestal.displayLocation() : null;
        if (loc != null && loc.getWorld() != null
                && loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) {
            for (Entity e : loc.getWorld().getChunkAt(loc).getEntities()) {
                if (e instanceof Display d && isPreview(d)
                        && relicId.equals(d.getPersistentDataContainer().get(relicIdKey, PersistentDataType.STRING))) {
                    d.remove();
                }
            }
        }
    }

    public void clearAllPreviews() {
        for (String relicId : new ArrayList<>(previews.keySet())) clearPreview(relicId);
    }

    private boolean isPreview(Display d) {
        return "true".equals(d.getPersistentDataContainer().get(previewKey, PersistentDataType.STRING));
    }

    private void spawn(String relicId, Location loc, boolean animateIn) {
        RelicDefinition def = config.relic(relicId);
        ItemStack item = factory.createRelic(relicId);
        if (item == null) {
            plugin.getLogger().warning("Monument: cannot spawn display for unknown relic '" + relicId + "'.");
            return;
        }
        float scale = def != null ? def.displayScale() : (float) config.displayScale;
        World w = loc.getWorld();
        w.getChunkAt(loc); // ensure loaded

        ItemDisplay display = w.spawn(loc, ItemDisplay.class, d -> {
            d.setItemStack(item);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            d.setBillboard(Display.Billboard.FIXED);
            d.setViewRange(config.displayViewRange);
            d.setBrightness(new Display.Brightness(config.displayBrightness, 15));
            d.setInvulnerable(true);
            d.setPersistent(true);
            d.setGravity(false);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(animateIn ? (int) GROW_IN_TICKS : config.animationPeriodTicks);
            float startScale = animateIn ? 0.01f : scale;
            d.setTransformation(new Transformation(
                    new Vector3f(0, 0, 0), new Quaternionf(),
                    new Vector3f(startScale, startScale, startScale), new Quaternionf()));
            var pdc = d.getPersistentDataContainer();
            pdc.set(entityKey, PersistentDataType.STRING, "true");
            pdc.set(typeKey, PersistentDataType.STRING, "relic_display");
            pdc.set(relicIdKey, PersistentDataType.STRING, relicId);
        });
        displays.put(relicId, display.getUniqueId());

        if (animateIn) {
            // Drive the grow-in explicitly (a tick later) so it happens regardless of the ambient loop or
            // whether a player is nearby — otherwise the display could stay stuck at ~0 scale.
            final float target = scale;
            final java.util.UUID id = display.getUniqueId();
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (org.bukkit.Bukkit.getEntity(id) instanceof ItemDisplay d && d.isValid()) {
                    d.setInterpolationDelay(0);
                    d.setInterpolationDuration((int) GROW_IN_TICKS);
                    d.setTransformation(new Transformation(
                            new Vector3f(0, 0, 0), new Quaternionf(),
                            new Vector3f(target, target, target), new Quaternionf()));
                }
            }, 1L);
        }
    }

    /** Refreshes an existing display's item/appearance to match current config (cheap; on reconcile). */
    private void refresh(ItemDisplay display, String relicId) {
        ItemStack item = factory.createRelic(relicId);
        if (item != null) display.setItemStack(item);
        display.setViewRange(config.displayViewRange);
        display.setBrightness(new Display.Brightness(config.displayBrightness, 15));
        display.setInvulnerable(true);
        display.setPersistent(true);
        // Reset to full scale immediately, so a display persisted mid-grow-in (stuck at ~0) recovers on reconcile.
        RelicDefinition def = config.relic(relicId);
        float scale = def != null ? def.displayScale() : (float) config.displayScale;
        display.setInterpolationDelay(0);
        display.setInterpolationDuration(0);
        display.setTransformation(new Transformation(
                new Vector3f(0, 0, 0), new Quaternionf(),
                new Vector3f(scale, scale, scale), new Quaternionf()));
    }

    // ------------------------------------------------------------------ animation

    /**
     * Advances the bob + rotation for every tracked display whose pedestal is currently visible. Called on the
     * effects cadence; sets an interpolated transformation so the client tweens smoothly between updates.
     */
    public void animate(java.util.Set<String> activated, long tick, java.util.function.Predicate<Location> visible) {
        for (String relicId : activated) {
            ItemDisplay d = display(relicId);
            if (d == null || !d.isValid()) continue;
            Pedestal pedestal = config.pedestal(relicId);
            if (pedestal == null) continue;
            Location loc = pedestal.displayLocation();
            if (loc == null || !visible.test(loc)) continue;

            RelicDefinition def = config.relic(relicId);
            float scale = def != null ? def.displayScale() : (float) config.displayScale;

            double bob = config.bobAmplitude * Math.sin(2 * Math.PI * (tick % config.bobCycleTicks) / config.bobCycleTicks);
            // Angle range [0,4π) (a quaternion's period): the half-angle wraps 2π→0 continuously, so the
            // client never sees an antipodal jump (which would spin the relic backwards once per revolution).
            long rotPeriod = 2L * config.rotationTicks;
            float yaw = (float) (2 * Math.PI * (tick % rotPeriod) / config.rotationTicks);

            Transformation tr = new Transformation(
                    new Vector3f(0, (float) bob, 0),
                    new Quaternionf().rotateY(yaw),
                    new Vector3f(scale, scale, scale),
                    new Quaternionf());
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(config.animationPeriodTicks);
            d.setTransformation(tr);
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Resolves the tracked display entity for {@code relicId}, or null if not loaded/present. */
    public ItemDisplay display(String relicId) {
        UUID id = displays.get(relicId);
        if (id == null) return null;
        Entity e = org.bukkit.Bukkit.getEntity(id);
        return e instanceof ItemDisplay disp && disp.isValid() ? disp : null;
    }

    /** Finds every tagged relic display for {@code relicId} in the chunk of {@code loc} (loads the chunk). */
    private List<ItemDisplay> findTagged(Location loc, String relicId) {
        List<ItemDisplay> out = new ArrayList<>();
        World w = loc.getWorld();
        if (w == null) return out;
        Chunk chunk = w.getChunkAt(loc); // forces load
        for (Entity e : chunk.getEntities()) {
            if (!(e instanceof ItemDisplay disp)) continue;
            var pdc = disp.getPersistentDataContainer();
            if (!"true".equals(pdc.get(entityKey, PersistentDataType.STRING))) continue;
            if (relicId.equals(pdc.get(relicIdKey, PersistentDataType.STRING))) out.add(disp);
        }
        return out;
    }
}
