package com.tricore.faction.command;

import com.tricore.config.Messages;
import com.tricore.faction.Faction;
import com.tricore.faction.FactionManager;
import com.tricore.faction.Relation;
import com.tricore.faction.war.WarManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.tricore.config.Messages.ph;

/**
 * {@code /tricore faction <addpoints|removepoints|history|info|reload>} — admin faction tools, delegated
 * from {@link com.tricore.command.TriCoreCommand} exactly like the Monument admin sub. Contribution points
 * are prestige only (no gameplay advantage); there is no faction XP or levels.
 */
public final class FactionAdminCommand {

    private static final List<String> SUBS =
            List.of("setrelation", "war", "history", "info", "reload");
    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("MMM d, HH:mm").withZone(ZoneId.systemDefault());

    private final FactionManager factions;
    private final Messages messages;
    private final WarManager wars;

    public FactionAdminCommand(FactionManager factions, Messages messages, WarManager wars) {
        this.factions = factions;
        this.messages = messages;
        this.wars = wars;
    }

    public void handle(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tricore.admin") && !sender.hasPermission("tricore.faction.admin")) {
            messages.send(sender, "general.no-permission");
            return;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "setrelation" -> handleSetRelation(sender, args);
            case "war" -> handleWar(sender, args);
            case "history" -> handleHistory(sender, args);
            case "info" -> handleInfo(sender, args);
            case "reload" -> {
                factions.reload();
                factions.loadAll();
                sender.sendMessage(messages.prefix().append(
                        Component.text("Faction settings reloaded and factions re-read from storage.",
                                NamedTextColor.GREEN)));
            }
            default -> usage(sender);
        }
    }

    private void handleSetRelation(CommandSender sender, String[] args) {
        if (args.length < 4) {
            sender.sendMessage(Component.text("Usage: /tricore faction setrelation <a> <b> <neutral|ally|rival>",
                    NamedTextColor.YELLOW));
            return;
        }
        Faction a = factions.getFaction(args[1]);
        Faction b = factions.getFaction(args[2]);
        if (a == null) { messages.send(sender, "faction.not-found", ph("faction", args[1])); return; }
        if (b == null) { messages.send(sender, "faction.not-found", ph("faction", args[2])); return; }
        Relation rel = Relation.fromString(args[3]);
        FactionManager.Result r = factions.adminSetRelation(a.name(), b.name(), rel);
        if (r != FactionManager.Result.OK) {
            messages.send(sender, "faction." + FactionManager.messageKey(r));
            return;
        }
        factions.recordFactionEvent(a, "ADMIN", sender.getName(),
                "Admin set relation to " + b.name() + ": " + rel.name().toLowerCase(Locale.ROOT));
        sender.sendMessage(messages.prefix().append(Component.text(
                a.name() + " → " + b.name() + " relation set to " + rel.name().toLowerCase(Locale.ROOT) + ".",
                NamedTextColor.GREEN)));
    }

    private void handleWar(CommandSender sender, String[] args) {
        if (args.length >= 2 && args[1].equalsIgnoreCase("stop")) {
            if (args.length < 4) {
                sender.sendMessage(Component.text("Usage: /tricore faction war stop <a> <b>", NamedTextColor.YELLOW));
                return;
            }
            boolean stopped = wars.stopWar(args[2], args[3]);
            sender.sendMessage(messages.prefix().append(Component.text(stopped
                    ? "Stopped the war between " + args[2] + " and " + args[3] + "."
                    : "No active war between those factions.", stopped ? NamedTextColor.GREEN : NamedTextColor.YELLOW)));
            return;
        }
        sender.sendMessage(Component.text("Usage: /tricore faction war stop <a> <b>", NamedTextColor.YELLOW));
    }

    private void handleHistory(CommandSender sender, String[] args) {
        // /tricore faction history add <faction> <text...>
        if (args.length >= 2 && args[1].equalsIgnoreCase("add")) {
            if (args.length < 4) {
                sender.sendMessage(Component.text("Usage: /tricore faction history add <faction> <text>",
                        NamedTextColor.YELLOW));
                return;
            }
            Faction f = factions.getFaction(args[2]);
            if (f == null) {
                messages.send(sender, "faction.not-found", ph("faction", args[2]));
                return;
            }
            String text = String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length));
            factions.recordFactionEvent(f, "ADMIN", sender.getName(), text);
            sender.sendMessage(messages.prefix().append(Component.text(
                    "Added a history entry to " + f.name() + ".", NamedTextColor.GREEN)));
            return;
        }
        // /tricore faction history <faction> [limit]
        if (args.length < 2) {
            sender.sendMessage(Component.text("Usage: /tricore faction history <faction> [limit]  |  "
                    + "history add <faction> <text>", NamedTextColor.YELLOW));
            return;
        }
        Faction f = factions.getFaction(args[1]);
        if (f == null) {
            messages.send(sender, "faction.not-found", ph("faction", args[1]));
            return;
        }
        int limit = factions.historySize();
        if (args.length >= 3) {
            try {
                limit = Math.max(1, Math.min(50, Integer.parseInt(args[2])));
            } catch (NumberFormatException ignored) {
            }
        }
        factions.loadHistory(f.name(), limit, rows -> {
            if (rows.isEmpty()) {
                messages.send(sender, "faction.history-empty", ph("faction", f.name()));
                return;
            }
            messages.send(sender, "faction.history-header", ph("faction", f.name()));
            for (var row : rows) {
                messages.send(sender, "faction.history-entry",
                        ph("time", TS.format(Instant.ofEpochMilli(row.ts()))),
                        ph("type", row.type() == null ? "" : row.type()),
                        ph("detail", row.detail() == null ? "" : row.detail()));
            }
        });
    }

    private void handleInfo(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(Component.text("Usage: /tricore faction info <faction>", NamedTextColor.YELLOW));
            return;
        }
        Faction f = factions.getFaction(args[1]);
        if (f == null) {
            messages.send(sender, "faction.not-found", ph("faction", args[1]));
            return;
        }
        sender.sendMessage(messages.prefix().append(Component.text(
                f.name() + " [" + f.tag() + "]", NamedTextColor.AQUA)));
        sender.sendMessage(Component.text("  Members: " + f.size()
                + "  |  Created: " + TS.format(Instant.ofEpochMilli(f.created())), NamedTextColor.GRAY));
    }

    private void usage(CommandSender sender) {
        sender.sendMessage(Component.text("/tricore faction <setrelation|war|history|info|reload>",
                NamedTextColor.YELLOW));
        sender.sendMessage(Component.text("  setrelation <a> <b> <neutral|ally|rival>  ·  war stop <a> <b>",
                NamedTextColor.DARK_GRAY));
        sender.sendMessage(Component.text("  history <faction> [limit]  ·  history add <faction> <text>  ·  info <faction>  ·  reload",
                NamedTextColor.DARK_GRAY));
    }

    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tricore.admin") && !sender.hasPermission("tricore.faction.admin")) {
            return List.of();
        }
        if (args.length == 1) {
            String p = args[0].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (String s : SUBS) if (s.startsWith(p)) out.add(s);
            return out;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            String p = args[1].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            if (sub.equals("history") && "add".startsWith(p)) out.add("add");
            if (sub.equals("war") && "stop".startsWith(p)) out.add("stop");
            if (sub.equals("history") || sub.equals("info") || sub.equals("setrelation")) {
                addFactionNames(out, p);
            }
            return out;
        }
        if (args.length == 3) {
            String p = args[2].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            if (sub.equals("setrelation")) addFactionNames(out, p);
            else if (sub.equals("history") && args[1].equalsIgnoreCase("add")) addFactionNames(out, p);
            else if (sub.equals("war") && args[1].equalsIgnoreCase("stop")) addFactionNames(out, p);
            return out;
        }
        if (args.length == 4) {
            String p = args[3].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            if (sub.equals("setrelation")) {
                for (String s : List.of("neutral", "ally", "rival")) if (s.startsWith(p)) out.add(s);
            } else if (sub.equals("war") && args[1].equalsIgnoreCase("stop")) {
                addFactionNames(out, p);
            }
            return out;
        }
        return List.of();
    }

    private void addFactionNames(List<String> out, String prefix) {
        for (Faction f : factions.getFactions()) {
            if (f.name().toLowerCase(Locale.ROOT).startsWith(prefix)) out.add(f.name());
        }
    }
}
