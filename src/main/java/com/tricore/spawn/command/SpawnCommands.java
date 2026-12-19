package com.tricore.spawn.command;

import com.tricore.auth.AuthManager;
import com.tricore.config.Messages;
import com.tricore.spawn.SpawnManager;
import com.tricore.teleport.TeleportManager;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/**
 * {@code /spawn} — teleport to the server spawn (with the shared stand-still warm-up), and
 * {@code /setspawn} — op-only, sets spawn to the admin's current location.
 */
public final class SpawnCommands implements CommandExecutor, TabCompleter {

    private final SpawnManager spawn;
    private final TeleportManager teleport;
    private final AuthManager auth;
    private final Messages messages;

    public SpawnCommands(SpawnManager spawn, TeleportManager teleport, AuthManager auth, Messages messages) {
        this.spawn = spawn;
        this.teleport = teleport;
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

        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "spawn" -> {
                Location dest = spawn.getSpawn();
                if (dest == null) {
                    messages.send(player, "spawn.not-set");
                    return true;
                }
                messages.send(player, "spawn.teleporting");
                teleport.teleport(player, dest); // shared warm-up (stand still) + cooldown
            }
            case "setspawn" -> {
                if (!player.hasPermission("tricore.spawn.set")) {
                    messages.send(player, "general.no-permission");
                    return true;
                }
                spawn.setSpawn(player.getLocation());
                messages.send(player, "spawn.set");
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of();
    }
}
