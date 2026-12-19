package com.tricore.stats.command;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tricore.config.Messages;
import com.tricore.util.Durations;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static com.tricore.config.Messages.ph;

/**
 * {@code /playtime [player]} and {@code /seen <player>} — read-only lookups backed entirely by Bukkit
 * data (no TriCore storage). Online playtime comes from {@link Statistic#PLAY_ONE_MINUTE}; offline
 * playtime is read from the vanilla per-player {@code stats/<uuid>.json} file (off the main thread).
 * "Last seen" and "first joined" come from {@link OfflinePlayer}. Durations render with
 * {@link Durations#format(long)}.
 */
public final class StatsCommands implements CommandExecutor, TabCompleter {

    private final JavaPlugin plugin;
    private final Messages messages;

    public StatsCommands(JavaPlugin plugin, Messages messages) {
        this.plugin = plugin;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "playtime" -> handlePlaytime(sender, args);
            case "seen" -> handleSeen(sender, args);
            default -> false;
        };
    }

    private boolean handlePlaytime(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tricore.playtime")) {
            messages.send(sender, "general.no-permission");
            return true;
        }
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                messages.send(sender, "general.player-only");
                return true;
            }
            long millis = player.getStatistic(Statistic.PLAY_ONE_MINUTE) * 50L; // stat is in ticks (20/s)
            messages.send(sender, "playtime.self", ph("player", player.getName()), ph("time", Durations.format(millis)));
            return true;
        }
        // Named target: use the live statistic if they're online, else read the offline stats file.
        Player online = Bukkit.getPlayerExact(args[0]);
        if (online != null) {
            long millis = online.getStatistic(Statistic.PLAY_ONE_MINUTE) * 50L;
            messages.send(sender, "playtime.other", ph("player", online.getName()), ph("time", Durations.format(millis)));
            return true;
        }
        @SuppressWarnings("deprecation") // by-name lookup is intentional on an offline-mode server
        OfflinePlayer off = Bukkit.getOfflinePlayer(args[0]);
        if (!off.hasPlayedBefore()) {
            messages.send(sender, "playtime.never", ph("player", args[0]));
            return true;
        }
        UUID id = off.getUniqueId();
        String display = off.getName() != null ? off.getName() : args[0];
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            long ticks = readOfflinePlayTicks(id);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (ticks < 0) {
                    messages.send(sender, "playtime.unknown", ph("player", display));
                } else {
                    messages.send(sender, "playtime.other", ph("player", display), ph("time", Durations.format(ticks * 50L)));
                }
            });
        });
        return true;
    }

    /**
     * Reads a player's total play time (in ticks) from the vanilla {@code stats/<uuid>.json} file under the
     * main world folder. Returns 0 if the file/stat is absent (played but never accrued time), or -1 on a
     * read/parse error. Safe to call off the main thread (plain file I/O).
     */
    private long readOfflinePlayTicks(UUID id) {
        try {
            if (Bukkit.getWorlds().isEmpty()) return -1;
            File statsFile = new File(new File(Bukkit.getWorlds().get(0).getWorldFolder(), "stats"), id + ".json");
            if (!statsFile.isFile()) return 0;
            String json = Files.readString(statsFile.toPath(), StandardCharsets.UTF_8);
            JsonElement rootEl = JsonParser.parseString(json);
            if (!rootEl.isJsonObject()) return 0;
            JsonObject stats = rootEl.getAsJsonObject().getAsJsonObject("stats");
            if (stats == null) return 0;
            JsonObject custom = stats.getAsJsonObject("minecraft:custom");
            if (custom == null) return 0;
            if (custom.has("minecraft:play_time")) return custom.get("minecraft:play_time").getAsLong();
            if (custom.has("minecraft:play_one_minute")) return custom.get("minecraft:play_one_minute").getAsLong();
            return 0;
        } catch (Exception e) {
            return -1;
        }
    }

    private boolean handleSeen(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tricore.seen")) {
            messages.send(sender, "general.no-permission");
            return true;
        }
        if (args.length < 1) {
            messages.send(sender, "seen.usage");
            return true;
        }
        String name = args[0];
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            messages.send(sender, "seen.online", ph("player", online.getName()));
            return true;
        }
        @SuppressWarnings("deprecation") // name lookup is intentional for offline targets (offline-mode server)
        OfflinePlayer offline = Bukkit.getOfflinePlayer(name);
        if (!offline.hasPlayedBefore()) {
            messages.send(sender, "seen.never", ph("player", name));
            return true;
        }
        long ago = System.currentTimeMillis() - offline.getLastSeen();
        String display = offline.getName() != null ? offline.getName() : name;
        messages.send(sender, "seen.last", ph("player", display), ph("time", Durations.format(ago)));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) return List.of();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) out.add(p.getName());
        }
        return out;
    }
}
