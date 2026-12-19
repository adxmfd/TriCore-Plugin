package com.tricore.faction.command;

import com.tricore.auth.AuthManager;
import com.tricore.config.Messages;
import com.tricore.faction.FactionManager;
import net.kyori.adventure.text.Component;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /fc [message]} — with no arguments, toggles faction chat (your normal chat then goes only to your
 * faction); with a message, sends that one line to your faction without changing the toggle. Mirrors the
 * {@code /faction chat|c} subcommands.
 */
public final class FactionChatCommand implements CommandExecutor {

    private final FactionManager factions;
    private final AuthManager auth;
    private final Messages messages;

    public FactionChatCommand(FactionManager factions, AuthManager auth, Messages messages) {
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
        if (factions.getFactionOf(player.getUniqueId()) == null) {
            messages.send(player, "faction.not-in");
            return true;
        }
        if (args.length == 0) {
            boolean on = factions.toggleFactionChat(player.getUniqueId());
            messages.send(player, on ? "faction.chat-on" : "faction.chat-off");
            return true;
        }
        FactionManager.Result r = factions.sendFactionChat(player, Component.text(String.join(" ", args)));
        if (r != FactionManager.Result.OK) messages.send(player, "faction." + FactionManager.messageKey(r));
        return true;
    }
}
