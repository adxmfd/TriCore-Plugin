package com.tricore.home.command;

import com.tricore.auth.AuthManager;
import com.tricore.config.Messages;
import com.tricore.home.HomeManager;
import com.tricore.storage.Home;
import com.tricore.teleport.TeleportManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static com.tricore.config.Messages.ph;

/**
 * Executor + tab-completer for every {@code /home}-family command:
 * {@code sethome}, {@code home}, {@code delhome}, {@code homes}, {@code admindelhome} and
 * {@code adminlisthomes}.
 *
 * <p>All logic runs on the main thread; persistence is delegated to {@link HomeManager}, which
 * fans writes out to async tasks. Every command is gated behind the auth guard when authentication
 * is enabled, and the non-admin commands are player-only.
 */
public final class HomeCommands implements CommandExecutor, TabCompleter {

    /** Shown for the "max" placeholder when a player has an unlimited allowance (U+221E infinity). */
    private static final String UNLIMITED = Character.toString(0x221E);

    private final HomeManager homes;
    private final TeleportManager teleport;
    private final AuthManager auth;
    private final Messages messages;

    public HomeCommands(HomeManager homes, TeleportManager teleport, AuthManager auth, Messages messages) {
        this.homes = homes;
        this.teleport = teleport;
        this.auth = auth;
        this.messages = messages;
    }

    // ------------------------------------------------------------------ dispatch

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "sethome" -> handleSetHome(sender, args);
            case "home" -> handleHome(sender, args);
            case "delhome" -> handleDelHome(sender, args);
            case "homes" -> handleHomes(sender);
            case "admindelhome" -> handleAdminDelHome(sender, args);
            case "adminlisthomes" -> handleAdminListHomes(sender, args);
            default -> false;
        };
    }

    // ------------------------------------------------------------- player commands

    private boolean handleSetHome(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null || !authOk(player)) return true;

        String name = args.length >= 1 ? args[0] : "home";
        if (!homes.isValidHomeName(name)) {
            messages.send(player, "home.invalid-name");
            return true;
        }

        Map<String, Home> existing = homes.getHomes(player.getUniqueId());
        boolean overwrite = existing.containsKey(name.toLowerCase(Locale.ROOT));
        if (!overwrite) {
            int max = homes.getMaxHomes(player);
            if (existing.size() >= max) {
                messages.send(player, "home.limit-reached", ph("max", limitText(max)));
                return true;
            }
        }

        homes.setHome(player.getUniqueId(), Home.fromLocation(name, player.getLocation()));
        messages.send(player, overwrite ? "home.overwritten" : "home.set-success", ph("home", name));
        return true;
    }

    private boolean handleHome(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null || !authOk(player)) return true;

        Map<String, Home> map = homes.getHomes(player.getUniqueId());
        if (map.isEmpty()) {
            messages.send(player, "home.none");
            return true;
        }

        Home target;
        if (args.length == 0) {
            if (map.containsKey("home")) {
                target = map.get("home"); // an explicitly-named "home" is the natural default
            } else if (map.size() == 1) {
                target = map.values().iterator().next(); // only one option, so pick it
            } else {
                // Ambiguous: show the list (like /homes) so the player can choose.
                sendHomeList(player, map);
                return true;
            }
        } else {
            target = map.get(args[0].toLowerCase(Locale.ROOT));
            if (target == null) {
                messages.send(player, "home.not-found", ph("home", args[0]));
                return true;
            }
        }

        Location dest = target.toLocation();
        if (dest == null) {
            // World is unloaded/removed - treat the home as unreachable.
            messages.send(player, "home.not-found", ph("home", target.name()));
            return true;
        }
        messages.send(player, "home.teleporting", ph("home", target.name()));
        teleport.teleport(player, dest);
        return true;
    }

    private boolean handleDelHome(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null || !authOk(player)) return true;

        String name = args.length >= 1 ? args[0] : "home";
        if (homes.deleteHome(player.getUniqueId(), name)) {
            messages.send(player, "home.deleted", ph("home", name));
        } else {
            messages.send(player, "home.not-found", ph("home", name));
        }
        return true;
    }

    private boolean handleHomes(CommandSender sender) {
        Player player = requirePlayer(sender);
        if (player == null || !authOk(player)) return true;

        Map<String, Home> map = homes.getHomes(player.getUniqueId());
        if (map.isEmpty()) {
            messages.send(player, "home.none");
            return true;
        }
        sendHomeList(player, map);
        return true;
    }

    // -------------------------------------------------------------- admin commands

    private boolean handleAdminDelHome(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tricore.home.admin")) {
            messages.send(sender, "general.no-permission");
            return true;
        }
        // Auth guard only applies when the admin is themselves an (unauthenticated) player.
        if (sender instanceof Player admin && !authOk(admin)) return true;
        if (args.length < 2) {
            messages.send(sender, "home.usage-admindelhome");
            return true;
        }

        String playerName = args[0];
        String homeName = args[1];
        UUID uuid = resolveUuid(playerName);
        if (homes.deleteHome(uuid, homeName)) {
            messages.send(sender, "home.admin-deleted", ph("player", playerName), ph("home", homeName));
        } else {
            messages.send(sender, "home.not-found", ph("home", homeName));
        }
        return true;
    }

    private boolean handleAdminListHomes(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tricore.home.admin")) {
            messages.send(sender, "general.no-permission");
            return true;
        }
        if (sender instanceof Player admin && !authOk(admin)) return true;
        if (args.length < 1) {
            messages.send(sender, "home.usage-adminlisthomes");
            return true;
        }

        String playerName = args[0];
        UUID uuid = resolveUuid(playerName);
        Map<String, Home> map = homes.getHomes(uuid);
        if (map.isEmpty()) {
            messages.send(sender, "home.admin-none", ph("player", playerName));
            return true;
        }
        messages.send(sender, "home.admin-list-header", ph("player", playerName));
        for (Home home : map.values()) {
            messages.send(sender, "home.list-entry", ph("home", home.name()), ph("world", home.world()));
        }
        return true;
    }

    // ------------------------------------------------------------------- helpers

    /** @return the sender as a player, or {@code null} after sending {@code general.player-only}. */
    private Player requirePlayer(CommandSender sender) {
        if (sender instanceof Player player) return player;
        messages.send(sender, "general.player-only");
        return null;
    }

    /** @return {@code true} if the player may proceed; otherwise messages and returns {@code false}. */
    private boolean authOk(Player player) {
        if (auth.isEnabled() && !auth.isAuthenticated(player)) {
            messages.send(player, "general.must-authenticate");
            return false;
        }
        return true;
    }

    /** Sends the {@code /homes} header (count/max) followed by one entry line per home. */
    private void sendHomeList(Player player, Map<String, Home> map) {
        messages.send(player, "home.list-header",
                ph("count", Integer.toString(map.size())),
                ph("max", limitText(homes.getMaxHomes(player))));
        for (Home home : map.values()) {
            messages.send(player, "home.list-entry", ph("home", home.name()), ph("world", home.world()));
        }
    }

    /** Renders a home limit, substituting the infinity marker for {@link Integer#MAX_VALUE}. */
    private static String limitText(int max) {
        return max == Integer.MAX_VALUE ? UNLIMITED : Integer.toString(max);
    }

    @SuppressWarnings("deprecation") // name-based lookup is intentional for offline targets
    private static UUID resolveUuid(String name) {
        return Bukkit.getOfflinePlayer(name).getUniqueId();
    }

    // -------------------------------------------------------------- tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "sethome", "home", "delhome" -> {
                if (args.length == 1 && sender instanceof Player player) {
                    yield filter(homeNames(player.getUniqueId()), args[0]);
                }
                yield List.of();
            }
            case "admindelhome" -> {
                if (args.length == 1) yield filter(onlinePlayerNames(), args[0]);
                if (args.length == 2) yield filter(homeNames(resolveUuid(args[0])), args[1]);
                yield List.of();
            }
            case "adminlisthomes" -> args.length == 1 ? filter(onlinePlayerNames(), args[0]) : List.of();
            default -> List.of();
        };
    }

    /** Actual-cased home names for a player (from the cache/DB via {@link HomeManager}). */
    private List<String> homeNames(UUID uuid) {
        List<String> names = new ArrayList<>();
        for (Home home : homes.getHomes(uuid).values()) {
            names.add(home.name());
        }
        return names;
    }

    private static List<String> onlinePlayerNames() {
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return names;
    }

    /** Case-insensitive prefix filter over completion candidates. */
    private static List<String> filter(List<String> options, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(lower)) {
                out.add(option);
            }
        }
        return out;
    }
}
