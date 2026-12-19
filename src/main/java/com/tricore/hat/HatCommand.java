package com.tricore.hat;

import com.tricore.auth.AuthManager;
import com.tricore.config.Messages;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/**
 * {@code /hat} — wear the item in your main hand as a helmet (swapping it with whatever you were wearing).
 * With an empty hand it takes an existing hat back off. Modelled on the classic Hat Command plugin.
 */
public final class HatCommand implements CommandExecutor {

    private final AuthManager auth;
    private final Messages messages;

    public HatCommand(AuthManager auth, Messages messages) {
        this.auth = auth;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return true;
        }
        if (!player.hasPermission("tricore.hat.use")) {
            messages.send(player, "general.no-permission");
            return true;
        }
        if (auth.isEnabled() && !auth.isAuthenticated(player)) {
            messages.send(player, "general.must-authenticate");
            return true;
        }
        PlayerInventory inv = player.getInventory();
        ItemStack hand = inv.getItemInMainHand();
        ItemStack helmet = inv.getHelmet();
        boolean handEmpty = hand == null || hand.getType().isAir();
        boolean helmetEmpty = helmet == null || helmet.getType().isAir();

        if (handEmpty) {
            if (helmetEmpty) {
                messages.send(player, "hat.empty");
                return true;
            }
            // Empty hand: take the hat off, back into the hand.
            inv.setHelmet(null);
            inv.setItemInMainHand(helmet);
            messages.send(player, "hat.removed");
            return true;
        }
        // Wear the held item; whatever was on the head (possibly nothing) goes back to the hand.
        inv.setHelmet(hand);
        inv.setItemInMainHand(helmetEmpty ? null : helmet);
        player.playSound(player.getLocation(), "item.armor.equip_generic", 1.0f, 1.0f);
        messages.send(player, "hat.worn");
        return true;
    }
}
