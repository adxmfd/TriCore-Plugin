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
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Handles the {@link OfferingWand}: <b>left-click</b> a block to set it as the Fortune relic's Great Offering
 * Vault. Writes {@code challenges.fortune.vault.*} in monument.yml and reloads (which reconciles the setup-marker
 * holograms, so the "The Great Offering" label appears at once). Left-click is cancelled so the wand never breaks
 * the block it's marking.
 */
public final class OfferingWandListener implements Listener {

    private final MonumentModule module;
    private final OfferingWand wand;

    public OfferingWandListener(MonumentModule module, OfferingWand wand, Messages messages) {
        this.module = module;
        this.wand = wand;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (!wand.isWand(event.getItem())) return;
        if (event.getAction() != Action.LEFT_CLICK_BLOCK) return;

        Player player = event.getPlayer();
        event.setCancelled(true); // don't let the wand damage/break the block it's setting
        if (!player.hasPermission(MonumentCommand.PERMISSION)) return;

        Block b = event.getClickedBlock();
        if (b == null) return;
        YamlConfiguration raw = module.raw();
        raw.set("challenges.fortune.vault.world", b.getWorld().getName());
        raw.set("challenges.fortune.vault.x", b.getX());
        raw.set("challenges.fortune.vault.y", b.getY());
        raw.set("challenges.fortune.vault.z", b.getZ());
        module.saveConfigChanges(); // reload → setup markers reconcile → the Great Offering hologram appears here
        player.sendMessage(Component.text("Set the Great Offering Vault here (Fortune relic). "
                + "Players right-click it with the required offering.", NamedTextColor.GOLD));
    }

    /** In creative, left-click also fires a break — never let the wand destroy the block it's marking. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (wand.isWand(event.getPlayer().getInventory().getItemInMainHand())) event.setCancelled(true);
    }
}
