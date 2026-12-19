package com.tricore.faction.command;

import com.tricore.auth.AuthManager;
import com.tricore.config.Messages;
import com.tricore.faction.FactionManager;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /fechest} — a shortcut that opens the caller's shared faction ender chest (same as
 * {@code /faction echest}). All members of a faction view and edit one shared inventory.
 */
public final class FechestCommand implements CommandExecutor {

    private final FactionManager factions;
    private final AuthManager auth;
    private final Messages messages;

    public FechestCommand(FactionManager factions, AuthManager auth, Messages messages) {
        this.factions = factions;
        this.auth = auth;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return true;
        }
        if (auth.isEnabled() && !auth.isAuthenticated(player)) {
            messages.send(player, "general.must-authenticate");
            return true;
        }
        if (!player.hasPermission("tricore.faction.use")) {
            messages.send(player, "general.no-permission");
            return true;
        }
        FactionManager.Result r = factions.openEchest(player);
        if (r != FactionManager.Result.OK) {
            messages.send(player, "faction." + FactionManager.messageKey(r));
        }
        return true;
    }
}
