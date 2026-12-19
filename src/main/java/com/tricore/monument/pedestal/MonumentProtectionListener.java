package com.tricore.monument.pedestal;

import com.tricore.monument.config.CoreSettings;
import com.tricore.monument.config.LightBlock;
import com.tricore.monument.config.MonumentConfig;
import com.tricore.monument.config.Pedestal;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.HashSet;
import java.util.Set;

/**
 * Protects only the Monument's own components — never the surrounding town. Guards:
 * <ul>
 *   <li>the floating relic/Core {@link org.bukkit.entity.Display} entities (damage + interaction),</li>
 *   <li>the configured pedestal-light and Core blocks (breaking + explosions).</li>
 * </ul>
 * Players with the configured bypass permission ({@code tricore.monument.admin}) are exempt.
 */
public final class MonumentProtectionListener implements Listener {

    private volatile MonumentConfig config;
    private final NamespacedKey entityKey;

    /** Cached "world:x:y:z" of every protected block, rebuilt on config apply. */
    private volatile Set<String> protectedBlocks = Set.of();

    public MonumentProtectionListener(Plugin plugin, MonumentConfig config) {
        this.entityKey = new NamespacedKey(plugin, "monument_entity");
        applyConfig(config);
    }

    public void applyConfig(MonumentConfig config) {
        this.config = config;
        Set<String> set = new HashSet<>();
        for (Pedestal p : config.pedestals().values()) {
            for (LightBlock lb : p.lights()) set.add(key(lb.world(), lb.x(), lb.y(), lb.z()));
        }
        CoreSettings core = config.core();
        for (int i = 1; i <= 4; i++) {
            CoreSettings.Stage s = core.stage(i);
            if (s == null) continue;
            for (LightBlock lb : s.lights()) set.add(key(lb.world(), lb.x(), lb.y(), lb.z()));
        }
        Location coreLoc = core.location();
        if (coreLoc != null && coreLoc.getWorld() != null) {
            set.add(key(coreLoc.getWorld().getName(), coreLoc.getBlockX(), coreLoc.getBlockY(), coreLoc.getBlockZ()));
        }
        protectedBlocks = set;
    }

    // ------------------------------------------------------------------ entity protection

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (config.protectDisplays && isMonumentEntity(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (!config.protectDisplays || !isMonumentEntity(event.getRightClicked())) return;
        if (event.getPlayer().hasPermission(config.bypassPermission)) return;
        event.setCancelled(true);
    }

    // ------------------------------------------------------------------ block protection

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (!isProtected(event.getBlock())) return;
        if (event.getPlayer().hasPermission(config.bypassPermission)) return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (config.protectExplosions) event.blockList().removeIf(this::isProtected);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (config.protectExplosions) event.blockList().removeIf(this::isProtected);
    }

    // ------------------------------------------------------------------ helpers

    private boolean isMonumentEntity(Entity e) {
        return "true".equals(e.getPersistentDataContainer().get(entityKey, PersistentDataType.STRING));
    }

    private boolean isProtected(Block block) {
        if (protectedBlocks.isEmpty()) return false;          // unconfigured monument: no per-event allocation
        if (!config.protectLights && !config.protectCore) return false;
        return protectedBlocks.contains(key(block.getWorld().getName(), block.getX(), block.getY(), block.getZ()));
    }

    private static String key(String world, int x, int y, int z) {
        return world + ":" + x + ":" + y + ":" + z;
    }
}
