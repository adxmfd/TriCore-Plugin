package com.tricore.warp.command;

import com.tricore.auth.AuthManager;
import com.tricore.config.Messages;
import com.tricore.storage.Warp;
import com.tricore.teleport.TeleportManager;
import com.tricore.warp.WarpManager;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.tricore.config.Messages.ph;

/**
 * Executor + tab-completer for the warp commands: {@code /warp <name>}, {@code /warps} (list),
 * {@code /setwarp <name> [restricted]}, {@code /delwarp <name>}, and the admin {@code /warps import}
 * (EssentialsX warps). Teleports run through the shared {@link TeleportManager}, so warps inherit the
 * warm-up / cooldown / cancel-on-move / sound behaviour for free.
 *
 * <p>Permissions are checked <em>in code</em> ({@code tricore.warp.use} to teleport/list,
 * {@code tricore.warp.set} to create/delete/import) so a missing plugin.yml default can never silently
 * grant access.
 */
public final class WarpCommands implements CommandExecutor, TabCompleter {

    private static final String USE = "tricore.warp.use";
    private static final String SET = "tricore.warp.set";

    private final WarpManager warps;
    private final TeleportManager teleport;
    private final AuthManager auth;
    private final Messages messages;

    public WarpCommands(WarpManager warps, TeleportManager teleport, AuthManager auth, Messages messages) {
        this.warps = warps;
        this.teleport = teleport;
        this.auth = auth;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "warp" -> handleWarp(sender, args);
            case "warps" -> handleWarps(sender, args);
            case "setwarp" -> handleSetWarp(sender, args);
            case "delwarp" -> handleDelWarp(sender, args);
            default -> false;
        };
    }

    private boolean handleWarp(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null || !authOk(player)) return true;
        if (!player.hasPermission(USE)) {
            messages.send(player, "general.no-permission");
            return true;
        }
        if (args.length < 1) {
            listWarps(player);
            return true;
        }
        Warp warp = warps.getWarp(args[0]);
        if (warp == null) {
            messages.send(player, "warp.not-found", ph("warp", args[0]));
            return true;
        }
        if (!warps.canAccess(player, warp)) {
            messages.send(player, "warp.no-permission", ph("warp", warp.name()));
            return true;
        }
        Location dest = warp.toLocation();
        if (dest == null) {
            messages.send(player, "warp.not-found", ph("warp", warp.name()));
            return true;
        }
        messages.send(player, "warp.teleporting", ph("warp", warp.name()));
        teleport.teleport(player, dest);
        return true;
    }

    private boolean handleWarps(CommandSender sender, String[] args) {
        // Admin sub-command: /warps import (EssentialsX). Console-usable.
        if (args.length >= 1 && args[0].equalsIgnoreCase("import")) {
            if (!sender.hasPermission(SET)) {
                messages.send(sender, "general.no-permission");
                return true;
            }
            messages.send(sender, "warp.import-started");
            warps.importEssentials(sender, (to, count) -> {
                if (count > 0) messages.send(to, "warp.import-done", ph("count", Integer.toString(count)));
                else messages.send(to, "warp.import-none");
            });
            return true;
        }

        Player player = requirePlayer(sender);
        if (player == null || !authOk(player)) return true;
        if (!player.hasPermission(USE)) {
            messages.send(player, "general.no-permission");
            return true;
        }
        listWarps(player);
        return true;
    }

    private boolean handleSetWarp(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null || !authOk(player)) return true;
        if (!player.hasPermission(SET)) {
            messages.send(player, "general.no-permission");
            return true;
        }
        if (args.length < 1) {
            messages.send(player, "warp.usage-setwarp");
            return true;
        }
        String name = args[0];
        if (!warps.isValidWarpName(name)) {
            messages.send(player, "warp.invalid-name");
            return true;
        }
        boolean restricted = args.length >= 2 && (args[1].equalsIgnoreCase("restricted") || args[1].equalsIgnoreCase("true"));
        boolean overwrite = warps.getWarp(name) != null;
        warps.setWarp(Warp.fromLocation(name, player.getLocation(), player.getUniqueId().toString(), restricted));
        messages.send(player, overwrite ? "warp.overwritten" : "warp.set-success", ph("warp", name));
        return true;
    }

    private boolean handleDelWarp(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null || !authOk(player)) return true;
        if (!player.hasPermission(SET)) {
            messages.send(player, "general.no-permission");
            return true;
        }
        if (args.length < 1) {
            messages.send(player, "warp.usage-delwarp");
            return true;
        }
        if (warps.deleteWarp(args[0])) {
            messages.send(player, "warp.deleted", ph("warp", args[0]));
        } else {
            messages.send(player, "warp.not-found", ph("warp", args[0]));
        }
        return true;
    }

    // ------------------------------------------------------------------- helpers

    /** Sends the warp-list header followed by one entry line per warp the player may access. */
    private void listWarps(Player player) {
        List<Warp> accessible = new ArrayList<>();
        for (Warp warp : warps.getWarps().values()) {
            if (warps.canAccess(player, warp)) accessible.add(warp);
        }
        if (accessible.isEmpty()) {
            messages.send(player, "warp.none");
            return;
        }
        messages.send(player, "warp.list-header", ph("count", Integer.toString(accessible.size())));
        for (Warp warp : accessible) {
            messages.send(player, "warp.list-entry", ph("warp", warp.name()), ph("world", warp.world()));
        }
    }

    private Player requirePlayer(CommandSender sender) {
        if (sender instanceof Player player) return player;
        messages.send(sender, "general.player-only");
        return null;
    }

    private boolean authOk(Player player) {
        if (auth.isEnabled() && !auth.isAuthenticated(player)) {
            messages.send(player, "general.must-authenticate");
            return false;
        }
        return true;
    }

    // -------------------------------------------------------------- tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        return switch (name) {
            case "warp", "delwarp" -> args.length == 1 ? filter(accessibleWarpNames(sender), args[0]) : List.of();
            case "warps" -> {
                if (args.length == 1 && sender.hasPermission(SET)) yield filter(List.of("import"), args[0]);
                yield List.of();
            }
            case "setwarp" -> args.length == 2 ? filter(List.of("restricted"), args[1]) : List.of();
            default -> List.of();
        };
    }

    /** Warp names the sender can see (all for a set-permitted admin; accessible ones for a player). */
    private List<String> accessibleWarpNames(CommandSender sender) {
        List<String> names = new ArrayList<>();
        boolean admin = sender.hasPermission(SET);
        for (Warp warp : warps.getWarps().values()) {
            if (admin || (sender instanceof Player player && warps.canAccess(player, warp))) {
                names.add(warp.name());
            }
        }
        return names;
    }

    private static List<String> filter(List<String> options, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(lower)) out.add(option);
        }
        return out;
    }
}
