package com.tricore.rtp.command;

import com.tricore.auth.AuthManager;
import com.tricore.config.Messages;
import com.tricore.rtp.RtpManager;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;

/** {@code /rtp} — teleport to a random safe surface location. */
public final class RtpCommand implements CommandExecutor, TabCompleter {

    private final RtpManager rtp;
    private final AuthManager auth;
    private final Messages messages;

    public RtpCommand(RtpManager rtp, AuthManager auth, Messages messages) {
        this.rtp = rtp;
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
        rtp.randomTeleport(player);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of();
    }
}
