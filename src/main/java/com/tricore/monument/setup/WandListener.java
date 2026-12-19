package com.tricore.monument.setup;

import com.tricore.config.Messages;
import com.tricore.monument.MonumentModule;
import com.tricore.monument.command.MonumentCommand;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Monument Setup Wand's behaviour. Holding the wand:
 * <ul>
 *   <li><b>Right-click a block</b> — set the bound relic's pedestal to that block (interaction region + float
 *       point), i.e. "put the relic here".</li>
 *   <li><b>Shift + right-click a block</b> — add that block as a pedestal light.</li>
 *   <li><b>Shift + right-click air</b> — add an energy-path waypoint at your position.</li>
 *   <li><b>Right-click air</b> — cycle the wand to the next relic.</li>
 * </ul>
 * Left-clicks are cancelled while holding the wand so it can't break blocks in creative during setup.
 */
public final class WandListener implements Listener {

    private final MonumentModule module;
    private final MonumentWand wand;
    private final Messages messages;

    public WandListener(MonumentModule module, MonumentWand wand, Messages messages) {
        this.module = module;
        this.wand = wand;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent event) {
        ItemStack item = event.getItem();
        if (!wand.isWand(item)) return;
        if (event.getHand() != EquipmentSlot.HAND) return; // main hand only
        event.setCancelled(true); // never place/use/break with the wand

        Player player = event.getPlayer();
        if (!player.hasPermission(MonumentCommand.PERMISSION)) {
            messages.send(player, "general.no-permission");
            return;
        }

        String relic = resolveRelic(item);
        if (relic == null) {
            player.sendActionBar(Component.text("No relics are configured.", NamedTextColor.RED));
            return;
        }

        boolean core = MonumentWand.CORE.equals(relic);
        Action action = event.getAction();
        if (action == Action.RIGHT_CLICK_BLOCK) {
            Block b = event.getClickedBlock();
            if (b == null) return;
            BlockFace face = event.getBlockFace();
            if (player.isSneaking()) {
                if (core) addCoreLight(player, b, face);
                else addLight(player, relic, b, face);
            } else {
                if (core) setCore(player, b);
                else setPedestal(player, relic, b);
            }
        } else if (action == Action.RIGHT_CLICK_AIR) {
            if (player.isSneaking()) {
                if (core) player.sendActionBar(Component.text("The Core has no energy path.", NamedTextColor.GRAY));
                else addWaypoint(player, relic);
            } else {
                cycleRelic(player, item, relic);
            }
        }
    }

    // ------------------------------------------------------------------ actions

    private void setPedestal(Player player, String relic, Block b) {
        YamlConfiguration raw = module.raw();
        String base = "relics." + relic + ".";
        String world = b.getWorld().getName();
        raw.set(base + "interaction-region.world", world);
        raw.set(base + "interaction-region.min.x", b.getX());
        raw.set(base + "interaction-region.min.y", b.getY());
        raw.set(base + "interaction-region.min.z", b.getZ());
        raw.set(base + "interaction-region.max.x", b.getX());
        raw.set(base + "interaction-region.max.y", b.getY());
        raw.set(base + "interaction-region.max.z", b.getZ());
        raw.set(base + "display-location.world", world);
        raw.set(base + "display-location.x", b.getX() + 0.5);
        raw.set(base + "display-location.y", b.getY() + 0.5);
        raw.set(base + "display-location.z", b.getZ() + 0.5);
        module.saveConfigChanges();
        // The auto how-to hologram (challenge progress display) now marks the spot — no separate preview label
        // (that used to overlap it). saveConfigChanges reloaded the module, so the hologram appears immediately.
        feedback(player, "Set pedestal for " + relic + " here — a hologram now marks where the relic goes.");
    }

    private void setCore(Player player, Block b) {
        YamlConfiguration raw = module.raw();
        String world = b.getWorld().getName();
        raw.set("core.location.world", world);
        raw.set("core.location.x", b.getX() + 0.5);
        raw.set("core.location.y", b.getY() + 0.5);
        raw.set("core.location.z", b.getZ() + 0.5);
        raw.set("core.particle-location.world", world);
        raw.set("core.particle-location.x", b.getX() + 0.5);
        raw.set("core.particle-location.y", b.getY() + 1.5);
        raw.set("core.particle-location.z", b.getZ() + 0.5);
        module.saveConfigChanges();
        feedback(player, "Set the Monument Core here — it lights up through the stages and erupts at 12/12.");
    }

    private void addCoreLight(Player player, Block b, BlockFace face) {
        addLightTo(player, "core.stage-1.lights", b, face, "the Core");
    }

    private void addLight(Player player, String relic, Block clicked, BlockFace face) {
        addLightTo(player, "relics." + relic + ".lights", clicked, face, relic);
    }

    private void addLightTo(Player player, String key, Block clicked, BlockFace face, String label) {
        Block airBlock = lightTarget(clicked, face);
        YamlConfiguration raw = module.raw();
        List<Map<?, ?>> list = new ArrayList<>(raw.getMapList(key));
        list.add(invisibleLightEntry(airBlock));
        raw.set(key, list);
        module.saveConfigChanges();
        feedback(player, "Added an invisible light for " + label + " (your block is unchanged).");
    }

    /** The air block to place the invisible light in: against the clicked face, else above, else the block itself. */
    private static Block lightTarget(Block clicked, BlockFace face) {
        Block adj = face != null ? clicked.getRelative(face) : clicked.getRelative(BlockFace.UP);
        if (adj.getType().isAir()) return adj;
        Block up = clicked.getRelative(BlockFace.UP);
        if (up.getType().isAir()) return up;
        return adj;
    }

    /** A non-destructive light entry: an invisible Minecraft LIGHT block (level 15) — no block is swapped. */
    private static Map<String, Object> invisibleLightEntry(Block airBlock) {
        Map<String, Object> loc = new LinkedHashMap<>();
        loc.put("world", airBlock.getWorld().getName());
        loc.put("x", airBlock.getX());
        loc.put("y", airBlock.getY());
        loc.put("z", airBlock.getZ());
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("location", loc);
        entry.put("active", "LIGHT");
        entry.put("light-level", 15);
        return entry;
    }

    private void addWaypoint(Player player, String relic) {
        YamlConfiguration raw = module.raw();
        String key = "relics." + relic + ".energy-path";
        List<Map<?, ?>> list = new ArrayList<>(raw.getMapList(key));
        Location l = player.getLocation();
        Map<String, Object> point = new LinkedHashMap<>();
        point.put("world", l.getWorld().getName());
        point.put("x", round(l.getX()));
        point.put("y", round(l.getY()));
        point.put("z", round(l.getZ()));
        list.add(point);
        raw.set(key, list);
        module.saveConfigChanges();
        feedback(player, "Added energy waypoint #" + list.size() + " for " + relic + ".");
    }

    private void cycleRelic(Player player, ItemStack item, String current) {
        List<String> ids = new ArrayList<>(module.manager().config().relics().keySet());
        ids.add(MonumentWand.CORE); // …then the Core
        int i = ids.indexOf(current);
        String next = ids.get((i + 1) % ids.size());
        player.getInventory().setItemInMainHand(wand.create(next));
        feedback(player, "Wand now bound to: " + (MonumentWand.CORE.equals(next) ? "the Core" : next));
    }

    // ------------------------------------------------------------------ helpers

    /** The wand's bound relic (or the Core sentinel), or the first configured relic if it's unbound/unknown. */
    private String resolveRelic(ItemStack item) {
        String bound = wand.boundRelic(item);
        if (MonumentWand.CORE.equals(bound)) return MonumentWand.CORE; // the Core is not a "relic" in config
        if (bound != null && module.manager().config().relic(bound) != null) return bound;
        var it = module.manager().config().relics().keySet().iterator();
        return it.hasNext() ? it.next() : null;
    }

    private void feedback(Player player, String msg) {
        player.sendActionBar(Component.text(msg, NamedTextColor.AQUA));
        player.playSound(Sound.sound(Key.key("minecraft:ui.button.click"), Sound.Source.MASTER, 0.6f, 1.4f));
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
