package com.tricore.monument.display;

import com.tricore.monument.config.CoreSettings;
import com.tricore.monument.config.MonumentConfig;
import com.tricore.monument.effects.ParticleManager;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.UUID;

/**
 * Manages the optional floating Core display entity (an {@link ItemDisplay}) that appears once the Monument
 * reaches its configured {@code core.display.appear-stage}. Same persistence/reconciliation approach as the
 * relic displays, but there is only ever one.
 */
public final class CoreDisplayManager {

    private final Plugin plugin;
    private volatile MonumentConfig config;

    private final NamespacedKey entityKey;
    private final NamespacedKey typeKey;

    private volatile UUID displayId;
    private volatile UUID beamId;

    public CoreDisplayManager(Plugin plugin, MonumentConfig config) {
        this.plugin = plugin;
        this.config = config;
        this.entityKey = new NamespacedKey(plugin, "monument_entity");
        this.typeKey = new NamespacedKey(plugin, "monument_type");
    }

    public void applyConfig(MonumentConfig config) {
        this.config = config;
    }

    /** Spawns or removes the Core display to match the current stage. */
    public void reconcile(int stage) {
        CoreSettings.DisplaySpec spec = config.core().display();
        Location loc = config.core().location();
        if (spec == null || loc == null || loc.getWorld() == null) {
            remove();
            return;
        }
        if (stage >= spec.appearStage()) {
            ensure(spec, loc);
        } else {
            remove();
        }
    }

    private void ensure(CoreSettings.DisplaySpec spec, Location loc) {
        World w = loc.getWorld();
        Chunk chunk = w.getChunkAt(loc); // load
        // Adopt an existing tagged core display if present (survives restarts).
        for (Entity e : chunk.getEntities()) {
            if (e instanceof ItemDisplay disp
                    && "true".equals(disp.getPersistentDataContainer().get(entityKey, PersistentDataType.STRING))
                    && "core_display".equals(disp.getPersistentDataContainer().get(typeKey, PersistentDataType.STRING))) {
                displayId = disp.getUniqueId();
                return;
            }
        }
        ItemStack item = new ItemStack(spec.material());
        if (config.useItemModels && (spec.model() != null || spec.customModelData() != null)) {
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                if (spec.model() != null) {
                    NamespacedKey mk = NamespacedKey.fromString(spec.model());
                    if (mk != null) meta.setItemModel(mk);
                }
                if (spec.customModelData() != null) meta.setCustomModelData(spec.customModelData());
                item.setItemMeta(meta);
            }
        }
        float scale = spec.scale();
        ItemDisplay display = w.spawn(loc, ItemDisplay.class, d -> {
            d.setItemStack(item);
            d.setBillboard(Display.Billboard.FIXED);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setInvulnerable(true);
            d.setPersistent(true);
            d.setGravity(false);
            d.setTransformation(new Transformation(
                    new Vector3f(0, 0, 0), new Quaternionf(),
                    new Vector3f(scale, scale, scale), new Quaternionf()));
            var pdc = d.getPersistentDataContainer();
            pdc.set(entityKey, PersistentDataType.STRING, "true");
            pdc.set(typeKey, PersistentDataType.STRING, "core_display");
        });
        displayId = display.getUniqueId();
    }

    public void remove() {
        if (displayId != null) {
            Entity e = org.bukkit.Bukkit.getEntity(displayId);
            if (e != null) e.remove();
            displayId = null;
        }
        removeBeam();
        // Also sweep the core chunk for any stray tagged core display.
        Location loc = config.core().location();
        if (loc == null || loc.getWorld() == null) return;
        for (Entity e : loc.getWorld().getChunkAt(loc).getEntities()) {
            if (e instanceof ItemDisplay disp
                    && "core_display".equals(disp.getPersistentDataContainer().get(typeKey, PersistentDataType.STRING))) {
                disp.remove();
            }
        }
    }

    // ------------------------------------------------------------------ color-changing beam (BlockDisplay)

    /**
     * Maintains a tall, thin, <b>glowing</b> {@link BlockDisplay} column at the Core and cycles its glow colour
     * via {@link Display#setGlowColorOverride} — a real entity "beam" whose colour changes through the API
     * (no stained glass, no packets). Spawned when the Monument is at/past the beam's stage, removed otherwise.
     */
    public void updateBeam(int stage, long tick, java.util.function.Predicate<Location> visible) {
        CoreSettings.BeamSpec beam = config.core().beam();
        Location loc = config.core().location();
        boolean show = beam != null && beam.enabled() && beam.is("display")
                && stage >= beam.minStage() && loc != null && loc.getWorld() != null;
        if (!show) {
            removeBeam();
            return;
        }
        if (!visible.test(loc)) return; // only visible when a player is near, so only spawn/update then
        BlockDisplay bd = beam();
        if (bd == null) bd = spawnBeam(loc, beam);
        if (bd == null) return;
        double hue = (double) (tick % beam.hueCycleTicks()) / beam.hueCycleTicks();
        bd.setGlowColorOverride(ParticleManager.hsvToColor(hue));
    }

    private BlockDisplay beam() {
        if (beamId == null) return null;
        Entity e = org.bukkit.Bukkit.getEntity(beamId);
        return e instanceof BlockDisplay b && b.isValid() ? b : null;
    }

    private BlockDisplay spawnBeam(Location loc, CoreSettings.BeamSpec beam) {
        World w = loc.getWorld();
        if (!w.isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) return null;
        for (Entity e : w.getChunkAt(loc).getEntities()) { // adopt an existing tagged beam
            if (e instanceof BlockDisplay b
                    && "core_beam".equals(b.getPersistentDataContainer().get(typeKey, PersistentDataType.STRING))) {
                beamId = b.getUniqueId();
                return b;
            }
        }
        org.bukkit.block.data.BlockData block = beam.block().createBlockData();
        float t = (float) beam.thickness();
        float h = beam.height();
        BlockDisplay d = w.spawn(loc, BlockDisplay.class, x -> {
            x.setBlock(block);
            x.setGlowing(true);
            x.setBrightness(new Display.Brightness(15, 15));
            x.setPersistent(false); // transient; recreated when in range, gone on restart
            x.setViewRange(3.0f);
            x.setTransformation(new Transformation(
                    new Vector3f(-t / 2f, 0f, -t / 2f), new Quaternionf(),
                    new Vector3f(t, h, t), new Quaternionf()));
            var pdc = x.getPersistentDataContainer();
            pdc.set(entityKey, PersistentDataType.STRING, "true");
            pdc.set(typeKey, PersistentDataType.STRING, "core_beam");
        });
        beamId = d.getUniqueId();
        return d;
    }

    public void removeBeam() {
        if (beamId != null) {
            Entity e = org.bukkit.Bukkit.getEntity(beamId);
            if (e != null) e.remove();
            beamId = null;
        }
        Location loc = config.core().location();
        if (loc == null || loc.getWorld() == null) return;
        if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) return;
        for (Entity e : loc.getWorld().getChunkAt(loc).getEntities()) {
            if (e instanceof BlockDisplay b
                    && "core_beam".equals(b.getPersistentDataContainer().get(typeKey, PersistentDataType.STRING))) {
                b.remove();
            }
        }
    }

    /** Slow rotation + bob for the Core display, if present and visible. */
    public void animate(long tick, java.util.function.Predicate<Location> visible) {
        if (displayId == null) return;
        Entity e = org.bukkit.Bukkit.getEntity(displayId);
        if (!(e instanceof ItemDisplay d) || !d.isValid()) return;
        Location loc = config.core().location();
        if (loc == null || !visible.test(loc)) return;
        CoreSettings.DisplaySpec spec = config.core().display();
        float scale = spec != null ? spec.scale() : 1.0f;
        double bob = config.bobAmplitude * 1.4 * Math.sin(2 * Math.PI * (tick % config.bobCycleTicks) / config.bobCycleTicks);
        // Half speed; angle range [0,4π) so the quaternion half-angle wraps 2π→0 continuously (no back-spin).
        long rotPeriod = 4L * config.rotationTicks;
        float yaw = (float) (2 * Math.PI * (tick % rotPeriod) / (config.rotationTicks * 2.0));
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(config.animationPeriodTicks);
        d.setTransformation(new Transformation(
                new Vector3f(0, (float) bob, 0), new Quaternionf().rotateY(yaw),
                new Vector3f(scale, scale, scale), new Quaternionf()));
    }
}
