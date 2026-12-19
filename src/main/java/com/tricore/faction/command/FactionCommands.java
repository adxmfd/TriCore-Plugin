package com.tricore.faction.command;

import com.tricore.auth.AuthManager;
import com.tricore.config.Messages;
import com.tricore.faction.Faction;
import com.tricore.faction.FactionManager;
import com.tricore.faction.Perm;
import com.tricore.faction.Relation;
import com.tricore.faction.Role;
import com.tricore.faction.gui.FactionGui;
import com.tricore.faction.war.War;
import com.tricore.faction.war.WarManager;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.tricore.config.Messages.ph;

/**
 * {@code /faction} (alias {@code /f}) — create and run identity+relations factions:
 * {@code create <name> <tag>}, {@code tag}, {@code color}, {@code invite}, {@code join}, {@code leave},
 * {@code kick}, {@code transfer}, {@code ally|enemy|neutral}, {@code info}, {@code list}, {@code disband}.
 * Logic lives in {@link FactionManager}; this class validates/dispatches and maps results to messages.
 */
public final class FactionCommands implements CommandExecutor, TabCompleter {

    private static final List<String> SUBS = List.of("gui", "create", "info", "list", "history", "tag", "color",
            "invite", "join", "leave", "kick", "transfer", "ally", "rival", "enemy", "neutral", "war", "echest",
            "chat", "c", "role", "setrole", "roles", "bold", "italic", "disband", "admin", "help");

    /** Base permission to use factions at all (default true; deny it to bar a player from factions). */
    private static final String USE_PERM = "tricore.faction.use";
    /** Admins with this (or {@code tricore.admin}) may open the faction admin editor. */
    private static final String ADMIN_PERM = "tricore.faction.admin";

    private static final java.time.format.DateTimeFormatter DATE =
            java.time.format.DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(java.time.ZoneId.systemDefault());

    private final FactionManager factions;
    private final AuthManager auth;
    private final Messages messages;
    private final FactionGui gui;
    private final WarManager wars;

    public FactionCommands(FactionManager factions, AuthManager auth, Messages messages, FactionGui gui,
                           WarManager wars) {
        this.factions = factions;
        this.auth = auth;
        this.messages = messages;
        this.gui = gui;
        this.wars = wars;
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
        String sub = args.length == 0 ? "gui" : args[0].toLowerCase(Locale.ROOT);
        // Everything except the admin editor requires the (deniable) base faction permission.
        if (!sub.equals("admin") && !player.hasPermission(USE_PERM)) {
            messages.send(player, "general.no-permission");
            return true;
        }
        switch (sub) {
            case "gui", "menu" -> gui.open(player);
            case "admin" -> {
                if (!player.hasPermission(ADMIN_PERM) && !player.hasPermission("tricore.admin")) {
                    messages.send(player, "general.no-permission");
                    return true;
                }
                gui.openAdmin(player);
            }
            case "create" -> {
                if (args.length < 3) { messages.send(player, "faction.usage-create"); return true; }
                report(player, factions.create(player.getUniqueId(), args[1], args[2]),
                        "faction.created", ph("faction", args[1]), ph("tag", args[2]));
            }
            case "tag" -> {
                if (args.length < 2) { messages.send(player, "faction.usage-tag"); return true; }
                report(player, factions.setTag(player.getUniqueId(), args[1]), "faction.tag-set", ph("tag", args[1]));
            }
            case "color", "colour" -> {
                if (args.length < 2) { messages.send(player, "faction.usage-color"); return true; }
                report(player, factions.setColor(player.getUniqueId(), args[1].toLowerCase(Locale.ROOT)),
                        "faction.color-set", ph("color", args[1]));
            }
            case "invite" -> handleInvite(player, args);
            case "join" -> {
                if (args.length < 2) { messages.send(player, "faction.usage-join"); return true; }
                report(player, factions.join(player.getUniqueId(), args[1]), "faction.joined", ph("faction", args[1]));
            }
            case "leave" -> report(player, factions.leave(player.getUniqueId()), "faction.left");
            case "kick" -> handleMemberOp(player, args, "kick");
            case "transfer" -> handleMemberOp(player, args, "transfer");
            case "ally" -> handleRelation(player, args, Relation.ALLY);
            case "rival", "enemy" -> handleRelation(player, args, Relation.RIVAL);
            case "neutral" -> handleRelation(player, args, Relation.NEUTRAL);
            case "war" -> handleWar(player, args);
            case "echest", "ec", "enderchest" -> {
                FactionManager.Result r = factions.openEchest(player);
                if (r != FactionManager.Result.OK) report(player, r, "faction.echest-opened");
            }
            case "chat", "c" -> handleChat(player, args);
            case "role" -> handleRole(player, args);
            case "setrole" -> handleSetRole(player, args);
            case "roles" -> gui.openRoles(player);
            case "bold" -> report(player, factions.toggleBold(player.getUniqueId()), "faction.style-set");
            case "italic" -> report(player, factions.toggleItalic(player.getUniqueId()), "faction.style-set");
            case "disband" -> report(player, factions.disband(player.getUniqueId()), "faction.disbanded");
            case "info" -> showInfo(player, args.length >= 2 ? args[1] : null);
            case "list" -> showList(player);
            case "history" -> showHistory(player, args.length >= 2 ? args[1] : null);
            default -> messages.send(player, "faction.help");
        }
        return true;
    }

    private void handleInvite(Player player, String[] args) {
        if (args.length < 2) { messages.send(player, "faction.usage-invite"); return; }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) { messages.send(player, "general.player-not-found", ph("player", args[1])); return; }
        FactionManager.Result r = factions.invite(player.getUniqueId(), target.getUniqueId());
        if (r == FactionManager.Result.OK) {
            Faction f = factions.getFactionOf(player.getUniqueId());
            messages.send(player, "faction.invited", ph("player", target.getName()));
            messages.send(target, "faction.invite-received",
                    ph("faction", f != null ? f.name() : "?"), ph("player", player.getName()));
        } else {
            report(player, r, "faction.invited", ph("player", args[1]));
        }
    }

    private void handleMemberOp(Player player, String[] args, String op) {
        if (args.length < 2) { messages.send(player, "faction.usage-" + op); return; }
        UUID target = resolveMember(args[1]);
        if (target == null) { messages.send(player, "general.player-not-found", ph("player", args[1])); return; }
        FactionManager.Result r = op.equals("kick")
                ? factions.kick(player.getUniqueId(), target)
                : factions.transfer(player.getUniqueId(), target);
        report(player, r, op.equals("kick") ? "faction.kicked" : "faction.transferred", ph("player", args[1]));
    }

    private void handleRelation(Player player, String[] args, Relation relation) {
        if (args.length < 2) { messages.send(player, "faction.usage-relation"); return; }
        report(player, factions.setRelation(player.getUniqueId(), args[1], relation), "faction.relation-set",
                ph("faction", args[1]), ph("relation", relation.name().toLowerCase(Locale.ROOT)));
    }

    // ------------------------------------------------------------------ war

    private void handleWar(Player player, String[] args) {
        if (factions.getFactionOf(player.getUniqueId()) == null) { messages.send(player, "faction.not-in"); return; }
        String action = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "list";
        switch (action) {
            case "declare" -> {
                if (args.length < 3) { messages.send(player, "faction.usage-war"); return; }
                reportWar(player, wars.declareWar(player.getUniqueId(), args[2], args.length >= 4 ? args[3] : null), args[2]);
            }
            case "accept" -> {
                if (args.length < 3) { messages.send(player, "faction.usage-war"); return; }
                reportWar(player, wars.acceptWar(player.getUniqueId(), args[2]), args[2]);
            }
            case "list", "info" -> showWars(player);
            default -> messages.send(player, "faction.usage-war");
        }
    }

    private void showWars(Player player) {
        Faction f = factions.getFactionOf(player.getUniqueId());
        List<War> list = wars.warsOf(f.key());
        if (list.isEmpty()) { messages.send(player, "faction.war-none"); return; }
        messages.send(player, "faction.war-header");
        for (War w : list) {
            String otherKey = w.otherKey(f.key());
            messages.send(player, "faction.war-entry",
                    ph("faction", w.nameOf(otherKey)),
                    ph("state", w.state().name().toLowerCase(Locale.ROOT)),
                    ph("objective", w.objective().name().toLowerCase(Locale.ROOT)),
                    ph("score", w.scoreFor(f.key()) + " - " + w.scoreFor(otherKey)));
        }
    }

    private void reportWar(Player player, WarManager.WarResult r, String other) {
        String key = switch (r) {
            case OK_DECLARED -> "faction.war-declared";
            case OK_STARTED -> "faction.war-started";
            case NOT_IN_FACTION -> "faction.not-in";
            case NO_PERM -> "faction.no-perm";
            case NOT_FOUND -> "faction.not-found";
            case SELF -> "faction.self";
            case ALREADY_AT_WAR -> "faction.war-already";
            case ALREADY_PENDING -> "faction.war-pending";
            case NO_PENDING -> "faction.war-no-pending";
            case ALLIED -> "faction.war-allied";
        };
        messages.send(player, key, ph("faction", other));
    }

    /** {@code /f chat|c [message]} — no message toggles faction chat; a message sends one line. */
    private void handleChat(Player player, String[] args) {
        if (factions.getFactionOf(player.getUniqueId()) == null) { messages.send(player, "faction.not-in"); return; }
        if (args.length < 2) {
            boolean on = factions.toggleFactionChat(player.getUniqueId());
            messages.send(player, on ? "faction.chat-on" : "faction.chat-off");
            return;
        }
        String msg = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
        FactionManager.Result r = factions.sendFactionChat(player, Component.text(msg));
        if (r != FactionManager.Result.OK) messages.send(player, "faction." + FactionManager.messageKey(r));
    }

    /** {@code /f role <create <name> <rank>|delete <name>|list|perm <role> <perm> <on|off>>}. */
    private void handleRole(Player player, String[] args) {
        if (args.length < 2) { messages.send(player, "faction.usage-role"); return; }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "create" -> {
                if (args.length < 4) { messages.send(player, "faction.usage-role"); return; }
                int rank;
                try {
                    rank = Integer.parseInt(args[3]);
                } catch (NumberFormatException e) {
                    messages.send(player, "faction.invalid-rank");
                    return;
                }
                report(player, factions.roleCreate(player.getUniqueId(), args[2], rank),
                        "faction.role-created", ph("role", args[2]), ph("rank", args[3]));
            }
            case "delete" -> {
                if (args.length < 3) { messages.send(player, "faction.usage-role"); return; }
                report(player, factions.roleDelete(player.getUniqueId(), args[2]),
                        "faction.role-deleted", ph("role", args[2]));
            }
            case "list" -> showRoles(player);
            case "perm" -> {
                if (args.length < 5) { messages.send(player, "faction.usage-role"); return; }
                Perm perm;
                try {
                    perm = Perm.valueOf(args[3].toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    messages.send(player, "faction.usage-role");
                    return;
                }
                boolean on = args[4].equalsIgnoreCase("on") || args[4].equalsIgnoreCase("true")
                        || args[4].equalsIgnoreCase("yes");
                report(player, factions.rolePerm(player.getUniqueId(), args[2], perm, on),
                        "faction.role-perm-set", ph("role", args[2]),
                        ph("perm", args[3].toLowerCase(Locale.ROOT)), ph("state", on ? "on" : "off"));
            }
            default -> messages.send(player, "faction.usage-role");
        }
    }

    private void handleSetRole(Player player, String[] args) {
        if (args.length < 3) { messages.send(player, "faction.usage-setrole"); return; }
        UUID target = resolveMember(args[1]);
        if (target == null) { messages.send(player, "general.player-not-found", ph("player", args[1])); return; }
        report(player, factions.setRole(player.getUniqueId(), target, args[2]),
                "faction.role-assigned", ph("player", args[1]), ph("role", args[2]));
    }

    private void showRoles(Player player) {
        Faction f = factions.getFactionOf(player.getUniqueId());
        if (f == null) { messages.send(player, "faction.not-in"); return; }
        messages.send(player, "faction.roles-header", ph("faction", f.name()));
        List<Role> roles = new ArrayList<>(f.roles().values());
        roles.sort((a, b) -> Integer.compare(b.rank(), a.rank()));
        for (Role role : roles) {
            String perms = role.perms().isEmpty() ? "none"
                    : role.perms().stream().map(p -> p.name().toLowerCase(Locale.ROOT)).collect(Collectors.joining(", "));
            messages.send(player, "faction.roles-entry", ph("role", role.name()),
                    ph("rank", Integer.toString(role.rank())), ph("perms", perms));
        }
    }

    private void showInfo(Player player, String name) {
        Faction f = name != null ? factions.getFaction(name) : factions.getFactionOf(player.getUniqueId());
        if (f == null) {
            messages.send(player, name != null ? "faction.not-found" : "faction.not-in", ph("faction", name == null ? "" : name));
            return;
        }
        String leader = f.leader() == null ? "—" : nameOf(f.leader());
        messages.send(player, "faction.info-header", ph("faction", f.name()), ph("tag", f.tag()));
        messages.send(player, "faction.info-line",
                ph("leader", leader), ph("members", Integer.toString(f.size())), ph("color", f.color()));
        List<String> allies = new ArrayList<>();
        List<String> rivals = new ArrayList<>();
        f.relations().forEach((other, rel) ->
                (rel == Relation.ALLY ? allies : rivals).add(factions.displayName(other)));
        messages.send(player, "faction.info-relations",
                ph("allies", allies.isEmpty() ? "none" : String.join(", ", allies)),
                ph("rivals", rivals.isEmpty() ? "none" : String.join(", ", rivals)));
    }

    /** {@code /f history [faction]} — the faction's history log (own faction if none given). */
    private void showHistory(Player player, String name) {
        Faction f = name != null ? factions.getFaction(name) : factions.getFactionOf(player.getUniqueId());
        if (f == null) {
            messages.send(player, name != null ? "faction.not-found" : "faction.not-in",
                    ph("faction", name == null ? "" : name));
            return;
        }
        factions.loadHistory(f.name(), factions.historySize(), rows -> {
            if (rows.isEmpty()) { messages.send(player, "faction.history-empty", ph("faction", f.name())); return; }
            messages.send(player, "faction.history-header", ph("faction", f.name()));
            for (var row : rows) {
                messages.send(player, "faction.history-entry",
                        ph("time", DATE.format(java.time.Instant.ofEpochMilli(row.ts()))),
                        ph("type", row.type() == null ? "" : row.type()),
                        ph("detail", row.detail() == null ? "" : row.detail()));
            }
        });
    }

    private void showList(Player player) {
        List<Faction> all = factions.getFactions();
        if (all.isEmpty()) { messages.send(player, "faction.list-empty"); return; }
        messages.send(player, "faction.list-header", ph("count", Integer.toString(all.size())));
        for (Faction f : all) {
            messages.send(player, "faction.list-entry",
                    ph("faction", f.name()), ph("tag", f.tag()),
                    ph("members", Integer.toString(f.size())), ph("leader", f.leader() == null ? "—" : nameOf(f.leader())));
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Sends {@code okKey} on success, otherwise the mapped error message. */
    private void report(Player player, FactionManager.Result result, String okKey,
                        net.kyori.adventure.text.minimessage.tag.resolver.TagResolver... ph) {
        messages.send(player, result == FactionManager.Result.OK
                ? okKey : "faction." + FactionManager.messageKey(result), ph);
    }

    @SuppressWarnings("deprecation")
    private static UUID resolveMember(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online.getUniqueId();
        OfflinePlayer off = Bukkit.getOfflinePlayer(name);
        return off.hasPlayedBefore() ? off.getUniqueId() : null;
    }

    private static String nameOf(UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getName();
        String n = Bukkit.getOfflinePlayer(uuid).getName();
        return n != null ? n : "someone";
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            String p = args[0].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (String s : SUBS) if (s.startsWith(p)) out.add(s);
            return out;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        Faction own = sender instanceof Player pl ? factions.getFactionOf(pl.getUniqueId()) : null;
        if (args.length == 2) {
            String p = args[1].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            switch (sub) {
                case "join", "info", "history", "ally", "rival", "enemy", "neutral" -> {
                    for (Faction f : factions.getFactions()) {
                        if (f.name().toLowerCase(Locale.ROOT).startsWith(p)) out.add(f.name());
                    }
                }
                case "invite", "kick", "transfer", "setrole" -> {
                    for (Player p2 : Bukkit.getOnlinePlayers()) {
                        if (p2.getName().toLowerCase(Locale.ROOT).startsWith(p)) out.add(p2.getName());
                    }
                }
                case "role" -> {
                    for (String s : List.of("create", "delete", "list", "perm")) if (s.startsWith(p)) out.add(s);
                }
                case "war" -> {
                    for (String s : List.of("declare", "accept", "list")) if (s.startsWith(p)) out.add(s);
                }
                default -> { }
            }
            return out;
        }
        if (args.length == 3) {
            String p = args[2].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            if (sub.equals("setrole") && own != null) {
                for (Role r : own.roles().values()) if (r.name().toLowerCase(Locale.ROOT).startsWith(p)) out.add(r.name());
            } else if (sub.equals("role") && own != null
                    && (args[1].equalsIgnoreCase("delete") || args[1].equalsIgnoreCase("perm"))) {
                for (Role r : own.roles().values()) if (r.name().toLowerCase(Locale.ROOT).startsWith(p)) out.add(r.name());
            } else if (sub.equals("war") && (args[1].equalsIgnoreCase("declare") || args[1].equalsIgnoreCase("accept"))) {
                for (Faction f : factions.getFactions()) if (f.name().toLowerCase(Locale.ROOT).startsWith(p)) out.add(f.name());
            }
            return out;
        }
        if (args.length == 4 && sub.equals("war") && args[1].equalsIgnoreCase("declare")) {
            String p = args[3].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (String s : List.of("kills", "control", "relic", "siege")) if (s.startsWith(p)) out.add(s);
            return out;
        }
        if (args.length == 4 && sub.equals("role") && args[1].equalsIgnoreCase("perm")) {
            String p = args[3].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (Perm perm : Perm.values()) {
                String n = perm.name().toLowerCase(Locale.ROOT);
                if (n.startsWith(p)) out.add(n);
            }
            return out;
        }
        if (args.length == 5 && sub.equals("role") && args[1].equalsIgnoreCase("perm")) {
            List<String> out = new ArrayList<>();
            for (String s : List.of("on", "off")) if (s.startsWith(args[4].toLowerCase(Locale.ROOT))) out.add(s);
            return out;
        }
        return List.of();
    }
}
