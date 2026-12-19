package com.tricore.chat.command;

import com.tricore.chat.ChatManager;
import com.tricore.config.Messages;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static com.tricore.config.Messages.ph;

/**
 * Executor + tab-completer for {@code /chattag} and {@code /chatcolor} (alias {@code /chatcolour}).
 *
 * <p>Both commands are player-only and delegate all validation to {@link ChatManager}; this class
 * only maps the returned {@link ChatManager.Result} to the matching {@code chat.*} message. The "yours" list in
 * usage/unknown messages is the caller's <em>permitted</em> options, so players only ever see tags
 * and colours they can actually apply.
 */
public final class ChatCommands implements CommandExecutor, TabCompleter {

    private final ChatManager chat;
    private final Messages messages;

    public ChatCommands(ChatManager chat, Messages messages) {
        this.chat = chat;
        this.messages = messages;
    }

    // ------------------------------------------------------------------ dispatch

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "chattag" -> handleTag(sender, args);
            case "chatcolor", "chatcolour" -> handleColor(sender, args);
            default -> false;
        };
    }

    private boolean handleTag(CommandSender sender, String[] args) {
        // Admin form: /chattag <player> <tag|none> — assign a tag to someone else (OP only).
        if (args.length >= 2) return handleAdminTag(sender, args);

        Player player = requirePlayer(sender);
        if (player == null) return true;

        if (args.length == 0) {
            messages.send(player, "chat.tag-usage", ph("tags", joinOrNone(chat.availableTags(player))));
            return true;
        }
        switch (chat.setTag(player, args[0])) {
            case OK -> messages.send(player, "chat.tag-set");
            case CLEARED -> messages.send(player, "chat.tag-cleared");
            case UNKNOWN -> messages.send(player, "chat.tag-unknown", ph("tags", joinOrNone(chat.availableTags(player))));
            case NO_PERMISSION -> messages.send(player, "chat.tag-no-permission");
        }
        return true;
    }

    /** {@code /chattag <player> <tag|none>} — OP override to assign another player's tag (online or offline). */
    private boolean handleAdminTag(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tricore.chat.admin")) {
            messages.send(sender, "general.no-permission");
            return true;
        }
        String targetName = args[0];
        UUID uuid = resolveUuid(targetName);
        switch (chat.adminSetTag(uuid, args[1])) {
            case OK -> messages.send(sender, "chat.admin-tag-set", ph("player", targetName), ph("tag", args[1]));
            case CLEARED -> messages.send(sender, "chat.admin-tag-cleared", ph("player", targetName));
            case UNKNOWN -> messages.send(sender, "chat.admin-tag-unknown", ph("tags", joinOrNone(chat.allTags())));
            case NO_PERMISSION -> messages.send(sender, "general.no-permission");
        }
        return true;
    }

    private boolean handleColor(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null) return true;

        if (args.length == 0) {
            messages.send(player, "chat.color-usage", ph("colors", joinOrNone(chat.availableColors(player))));
            return true;
        }
        switch (chat.setColor(player, args[0])) {
            // Setting and clearing share one confirmation — there is no colour-specific "cleared" line.
            case OK, CLEARED -> messages.send(player, "chat.color-set");
            case UNKNOWN -> messages.send(player, "chat.color-unknown", ph("colors", joinOrNone(chat.availableColors(player))));
            case NO_PERMISSION -> messages.send(player, "chat.color-no-permission");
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

    /** Renders a permitted-options list for messages, using "none" when the player has none. */
    private static String joinOrNone(List<String> options) {
        return options.isEmpty() ? "none" : String.join(", ", options);
    }

    /** Resolves an online player by name, else their offline (name-based) UUID for offline targets. */
    @SuppressWarnings("deprecation")
    private static UUID resolveUuid(String name) {
        Player online = Bukkit.getPlayerExact(name);
        return online != null ? online.getUniqueId() : Bukkit.getOfflinePlayer(name).getUniqueId();
    }

    private static List<String> onlineNames() {
        List<String> names = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) names.add(p.getName());
        return names;
    }

    // -------------------------------------------------------------- tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        boolean tag = name.equals("chattag");
        boolean color = name.equals("chatcolor") || name.equals("chatcolour");
        if (!tag && !color) return List.of();

        if (args.length == 1) {
            List<String> base = new ArrayList<>();
            if (sender instanceof Player player) {
                base.addAll(tag ? chat.availableTags(player) : chat.availableColors(player));
            }
            base.add("none");
            // For the admin form of /chattag, the first argument is a player name.
            if (tag && sender.hasPermission("tricore.chat.admin")) base.addAll(onlineNames());
            return filter(base, args[0]);
        }
        if (args.length == 2 && tag && sender.hasPermission("tricore.chat.admin")) {
            return filter(withNone(chat.allTags()), args[1]);
        }
        return List.of();
    }

    /** The player's permitted options plus the "none" clear keyword. */
    private static List<String> withNone(List<String> options) {
        List<String> out = new ArrayList<>(options);
        out.add("none");
        return out;
    }

    /** Case-insensitive prefix filter over completion candidates. */
    private static List<String> filter(List<String> options, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(lower)) out.add(option);
        }
        return out;
    }
}
