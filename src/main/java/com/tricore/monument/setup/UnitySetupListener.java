package com.tricore.monument.setup;

import com.tricore.config.Messages;
import com.tricore.monument.MonumentModule;
import com.tricore.monument.command.MonumentCommand;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Handles the {@link UnityWand}: right-click adds a Unity spot at your feet, shift + right-click adds a Bond
 * Point. Both write into {@code challenges.unity.*} in monument.yml (same storage the {@code /tricore monument
 * unity spot|bond add} commands use) and reload the module.
 */
public final class UnitySetupListener implements Listener {

    private final MonumentModule module;
    private final UnityWand wand;

    public UnitySetupListener(MonumentModule module, UnityWand wand, Messages messages) {
        this.module = module;
        this.wand = wand;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (!wand.isWand(event.getItem())) return;
        Action act = event.getAction();
        if (act != Action.RIGHT_CLICK_AIR && act != Action.RIGHT_CLICK_BLOCK) return;

        Player player = event.getPlayer();
        event.setCancelled(true);
        if (!player.hasPermission(MonumentCommand.PERMISSION)) return;

        boolean bond = player.isSneaking();
        String key = bond ? "bond-points" : "spots";
        String label = bond ? "Bond Point" : "Unity spot";
        String path = "challenges.unity." + key;

        YamlConfiguration raw = module.raw();
        List<Map<?, ?>> list = new ArrayList<>(raw.getMapList(path));
        var loc = player.getLocation();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("world", loc.getWorld().getName());
        m.put("x", round(loc.getX()));
        m.put("y", round(loc.getY()));
        m.put("z", round(loc.getZ()));
        list.add(m);
        raw.set(path, list);
        module.saveConfigChanges();
        player.sendMessage(Component.text("Added " + label + " #" + list.size() + " at your position.",
                NamedTextColor.GREEN));
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
