package com.tricore.tpa.command;

import com.tricore.auth.AuthManager;
import com.tricore.config.Messages;
import com.tricore.tpa.TpaManager;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static com.tricore.config.Messages.ph;

/**
 * Command handling for the whole TPA vertical: {@code /tpa}, {@code /tpahere}, {@code /tpaccept}
 * (+{@code /tpyes}), {@code /tpdeny} (+{@code /tpno}, {@code /tpadeny}), {@code /tpacancel} and the
 * admin {@code /tpareload}. All the interesting logic lives in {@link TpaManager}; this class only
 * validates arguments, enforces the player-only + authentication gates, and dispatches.
 */
public final class TpaCommands implements CommandExecutor, TabCompleter {

    private final TpaManager tpa;
    private final Messages messages;
    private final AuthManager auth;
    private final Runnable reloadAll;

    public TpaCommands(TpaManager tpa, Messages messages, AuthManager auth, Runnable reloadAll) {
        this.tpa = tpa;
        this.messages = messages;
        this.auth = auth;
        this.reloadAll = reloadAll;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);

        // /tpareload is admin-only and usable from the console — handle it before the player gate.
        if (name.equals("tpareload")) {
            if (!sender.hasPermission("tricore.admin.reload")) {
                messages.send(sender, "general.no-permission");
                return true;
            }
            reloadAll.run();
            messages.send(sender, "general.reloaded");
            return true;
        }

        // Everything else is player-only.
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return true;
        }

        // Must be logged in (when auth is enabled) to use any TPA command.
        if (auth.isEnabled() && !auth.isAuthenticated(player)) {
            messages.send(player, "general.must-authenticate");
            return true;
        }

        switch (name) {
            case "tpa" -> handleRequest(player, args, false);
            case "tpahere" -> handleRequest(player, args, true);
            case "tpaccept", "tpyes" -> tpa.accept(player, args.length > 0 ? args[0] : null);
            case "tpdeny", "tpno", "tpadeny" -> tpa.deny(player, args.length > 0 ? args[0] : null);
            case "tpacancel" -> tpa.cancel(player);
            default -> messages.send(player, "general.unknown-command");
        }
        return true;
    }

    /** Shared implementation for {@code /tpa} ({@code here == false}) and {@code /tpahere}. */
    private void handleRequest(Player player, String[] args, boolean here) {
        if (args.length < 1) {
            messages.send(player, here ? "tpa.usage-tpahere" : "tpa.usage-tpa");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            messages.send(player, "general.player-not-found", ph("player", args[0]));
            return;
        }
        tpa.request(player, target, here);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);

        boolean suggestPlayers = switch (name) {
            case "tpa", "tpahere", "tpaccept", "tpyes", "tpdeny", "tpno", "tpadeny" -> true;
            default -> false;
        };
        if (!suggestPlayers || args.length != 1) return Collections.emptyList();

        String prefix = args[0].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                out.add(p.getName());
            }
        }
        return out;
    }
}
