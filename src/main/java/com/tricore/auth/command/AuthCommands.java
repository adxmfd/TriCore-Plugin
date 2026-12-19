package com.tricore.auth.command;

import com.tricore.auth.AuthManager;
import com.tricore.config.Messages;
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

/**
 * Command surface for Discord-based authentication. {@code /register} and {@code /login} take no
 * arguments — they hand off to {@link AuthManager}, which issues a one-time code the player DMs to the
 * bot. There is no password command (passwords are bot-issued, never player-chosen). This class only
 * does sender-type / permission checks and argument shaping; {@code reloadAll} lets
 * {@code /authadmin reload} reload the whole plugin.
 */
public final class AuthCommands implements CommandExecutor, TabCompleter {

    private static final List<String> ADMIN_SUBS =
            List.of("forceregister", "unregister", "forcelogin", "resetpassword", "unlock", "logout", "audit", "reload");

    private final AuthManager auth;
    private final Messages messages;
    private final Runnable reloadAll;

    public AuthCommands(AuthManager auth, Messages messages, Runnable reloadAll) {
        this.auth = auth;
        this.messages = messages;
        this.reloadAll = reloadAll;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "register", "reg" -> { if (asPlayer(sender)) auth.register((Player) sender); }
            case "login", "l" -> {
                if (asPlayer(sender)) {
                    if (args.length < 1) messages.send(sender, "auth.usage-login");
                    else auth.login((Player) sender, args[0]);
                }
            }
            case "logout" -> { if (asPlayer(sender)) auth.logout((Player) sender); }
            case "loginwithip", "iplogin" -> {
                if (asPlayer(sender)) {
                    Boolean on = args.length >= 1 ? parseToggle(args[0]) : null;
                    if (args.length >= 1 && on == null) {
                        messages.send(sender, "auth.usage-loginwithip");
                    } else {
                        auth.setLoginWithIp((Player) sender, on);
                    }
                }
            }
            case "link" -> { if (asPlayer(sender)) auth.linkAccount((Player) sender); }
            case "unlink" -> { if (asPlayer(sender)) auth.unlink((Player) sender); }
            case "forgotpassword" -> { if (asPlayer(sender)) auth.forgotPassword((Player) sender); }
            case "unregister" -> {
                if (asPlayer(sender)) {
                    boolean confirmed = args.length >= 1 && args[0].equalsIgnoreCase("confirm");
                    auth.unregister((Player) sender, confirmed);
                }
            }
            case "authadmin", "authme" -> handleAdmin(sender, args);
            default -> { return false; }
        }
        return true;
    }

    /** Parses on/off/true/false/yes/no/enable/disable (also tolerates a "toggle:" prefix); null if unrecognised. */
    private static Boolean parseToggle(String s) {
        String v = s.trim().toLowerCase(Locale.ROOT);
        if (v.contains(":")) v = v.substring(v.indexOf(':') + 1);
        if (v.equals("on") || v.equals("true") || v.equals("yes") || v.equals("enable") || v.equals("enabled")) return true;
        if (v.equals("off") || v.equals("false") || v.equals("no") || v.equals("disable") || v.equals("disabled")) return false;
        return null;
    }

    private boolean asPlayer(CommandSender sender) {
        if (sender instanceof Player) return true;
        messages.send(sender, "general.player-only");
        return false;
    }

    // ------------------------------------------------------------------ admin command

    private void handleAdmin(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tricore.auth.admin")) {
            messages.send(sender, "general.no-permission");
            return;
        }
        if (args.length == 0) {
            messages.send(sender, "auth.admin-usage");
            return;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "forceregister" -> {
                if (args.length < 2 || args.length > 3) { messages.send(sender, "auth.admin-usage"); return; }
                auth.adminForceRegister(sender, args[1], args.length == 3 ? args[2] : null);
            }
            case "unregister" -> {
                if (args.length != 2) { messages.send(sender, "auth.admin-usage"); return; }
                auth.adminUnregister(sender, args[1]);
            }
            case "forcelogin" -> {
                if (args.length != 2) { messages.send(sender, "auth.admin-usage"); return; }
                auth.adminForceLogin(sender, args[1]);
            }
            case "resetpassword" -> {
                if (args.length < 2 || args.length > 3) { messages.send(sender, "auth.admin-usage"); return; }
                auth.adminResetPassword(sender, args[1], args.length == 3 ? args[2] : null);
            }
            case "unlock" -> {
                if (args.length != 2) { messages.send(sender, "auth.admin-usage"); return; }
                auth.adminUnlock(sender, args[1]);
            }
            case "logout" -> {
                if (args.length != 2) { messages.send(sender, "auth.admin-usage"); return; }
                auth.adminLogout(sender, args[1]);
            }
            case "audit" -> auth.adminAudit(sender, args.length >= 2 ? args[1] : null);
            case "reload" -> {
                reloadAll.run();
                messages.send(sender, "general.reloaded");
            }
            default -> messages.send(sender, "auth.admin-usage");
        }
    }

    // ------------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("authadmin")) return Collections.emptyList();
        if (!sender.hasPermission("tricore.auth.admin")) return Collections.emptyList();

        if (args.length == 1) {
            return filter(ADMIN_SUBS, args[0]);
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            switch (sub) {
                case "unregister", "forcelogin", "forceregister", "resetpassword", "unlock", "logout", "audit" -> {
                    return filter(onlineNames(), args[1]);
                }
                default -> { return Collections.emptyList(); }
            }
        }
        return Collections.emptyList();
    }

    private static List<String> filter(List<String> options, String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(p)) out.add(option);
        }
        return out;
    }

    private static List<String> onlineNames() {
        List<String> names = new ArrayList<>();
        for (Player online : Bukkit.getOnlinePlayers()) names.add(online.getName());
        return names;
    }
}
