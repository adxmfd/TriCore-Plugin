package com.tricore.monument.setup;

import com.tricore.config.Messages;
import com.tricore.monument.MonumentModule;
import com.tricore.monument.command.MonumentCommand;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Handles the {@link SanctuaryWand}: right-click a block to place the Nature relic's floating "Sanctuary" label
 * there. Writes {@code challenges.nature.sanctuary-marker.*} in monument.yml and reloads (which reconciles the
 * setup-marker holograms, so the label appears at once).
 */
public final class SanctuaryWandListener implements Listener {

    private final MonumentModule module;
    private final SanctuaryWand wand;

    public SanctuaryWandListener(MonumentModule module, SanctuaryWand wand, Messages messages) {
        this.module = module;
        this.wand = wand;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (!wand.isWand(event.getItem())) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;

        Player player = event.getPlayer();
        event.setCancelled(true);
        if (!player.hasPermission(MonumentCommand.PERMISSION)) return;

        Block b = event.getClickedBlock();
        if (b == null) return;
        YamlConfiguration raw = module.raw();
        raw.set("challenges.nature.sanctuary-marker.world", b.getWorld().getName());
        raw.set("challenges.nature.sanctuary-marker.x", b.getX() + 0.5);
        raw.set("challenges.nature.sanctuary-marker.y", b.getY() + 1.0);
        raw.set("challenges.nature.sanctuary-marker.z", b.getZ() + 0.5);
        module.saveConfigChanges(); // reload → setup markers reconcile → the Sanctuary hologram appears here
        player.sendMessage(Component.text("Placed the Sanctuary hologram here (Nature relic).", NamedTextColor.GREEN));
    }
}
