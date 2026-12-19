package com.tricore.chat;

import com.tricore.config.Messages;
import com.tricore.storage.ChatPrefs;
import com.tricore.storage.Storage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Owns the chat-formatting configuration and every online player's chat preferences.
 *
 * <p>Preferences are cached on join ({@link #loadPlayer(UUID)}) and evicted on quit
 * ({@link #unloadPlayer(UUID)}); the cache is a {@link ConcurrentHashMap} because the load runs on
 * an async task and {@link #render(Player, Component)} is invoked from the async chat event. Writes
 * update the cache synchronously and persist off-thread — every {@link Database} method is
 * {@code synchronized} and safe to call from a Bukkit async task.
 *
 * <p>The configuration snapshot (format, default colour, tag displays, allowed colours) is rebuilt
 * wholesale on {@link #reload()} into immutable structures held behind {@code volatile} references,
 * so the async chat thread always reads a consistent view without locking.
 */
public final class ChatManager {

    /** Permission stem a player needs to wear a given tag ({@code ...tag.<id>}). */
    private static final String TAG_PERM = "tricore.chat.tag.";
    /** Permission stem a player needs to use a given name colour ({@code ...color.<name>}). */
    private static final String COLOR_PERM = "tricore.chat.color.";
    /** Sentinel argument (case-insensitive) that clears a preference field. */
    private static final String NONE = "none";

    private final JavaPlugin plugin;
    private final Storage db;
    private final Messages messages;
    private final MiniMessage mm = MiniMessage.miniMessage();

    /** Optional AFK source, injected after construction (avoids a chat<->afk constructor cycle). */
    private volatile com.tricore.afk.AfkManager afk;
    /** Optional cross-server sync, injected after construction. */
    private volatile com.tricore.sync.SyncManager sync;
    /** Optional faction source for the coloured {@code <faction>} tag in chat/tab. */
    private volatile com.tricore.faction.FactionManager factions;
    /** When true, players may pick any colour (named or #hex) for their name — no allowlist/permission. */
    private volatile boolean freeColor;

    /** uuid -> cached prefs. Concurrent so the async join-load publishes safely to the chat thread. */
    private final Map<UUID, ChatPrefs> cache = new ConcurrentHashMap<>();

    // Config snapshot. Volatile: written on the main thread (reload), read on the async chat thread.
    private volatile boolean enabled;
    private volatile String format = "";
    private volatile String defaultColor = "";
    private volatile String tabFormat = "<tag><name>";
    /** tag id -> MiniMessage display string, insertion-ordered so tab-completion is stable. */
    private volatile Map<String, String> tags = Map.of();
    /** Allowed name-colour ids, in config order. */
    private volatile List<String> colors = List.of();

    public ChatManager(JavaPlugin plugin, Storage db, Messages messages) {
        this.plugin = plugin;
        this.db = db;
        this.messages = messages;
        reload();
    }

    /** Rebuilds the config snapshot from the (already-reloaded) plugin config. */
    public void reload() {
        this.enabled = plugin.getConfig().getBoolean("chat.enabled", true);
        this.format = plugin.getConfig().getString("chat.format", "<tag><name> <dark_gray>»</dark_gray> <message>");
        this.defaultColor = plugin.getConfig().getString("chat.default-color", "gray");
        this.tabFormat = plugin.getConfig().getString("chat.tab-format", "<tag><name>");

        // Each child of chat.tags is a tag id whose 'display' child is the MiniMessage to render.
        Map<String, String> loadedTags = new LinkedHashMap<>();
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("chat.tags");
        if (section != null) {
            for (String id : section.getKeys(false)) {
                String display = section.getString(id + ".display");
                if (display != null) loadedTags.put(id, display);
            }
        }
        this.tags = Collections.unmodifiableMap(loadedTags);
        this.colors = List.copyOf(plugin.getConfig().getStringList("chat.colors"));
        this.freeColor = plugin.getConfig().getBoolean("chat.free-color", false);
    }

    /** Injects the faction manager so chat/tab can show the coloured faction {@code <faction>} tag. */
    public void setFactionManager(com.tricore.faction.FactionManager factions) {
        this.factions = factions;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** Injects the AFK manager so {@link #tabName(Player)} can append the {@code [AFK]} marker. */
    public void setAfkManager(com.tricore.afk.AfkManager afk) {
        this.afk = afk;
    }

    /** Injects the cross-server sync manager so chat-pref edits invalidate other backends' caches. */
    public void setSyncManager(com.tricore.sync.SyncManager sync) {
        this.sync = sync;
    }

    /** Loads a player's chat prefs into the cache off the main thread. Call this on join. */
    public void loadPlayer(UUID uuid) {
        db.execute(() -> cache.put(uuid, db.loadChatPrefs(uuid)));
    }

    /** Drops a player's cache entry. Call this on quit. */
    public void unloadPlayer(UUID uuid) {
        cache.remove(uuid);
    }

    // ------------------------------------------------------------------- rendering

    /**
     * Renders {@code player}'s chat line into the configured {@code chat.format}.
     *
     * <p>The tag, name and message are supplied as <em>component</em> placeholders, so the format is
     * the only text ever parsed as MiniMessage — the player's name and typed message are inserted as
     * literal components and can never inject formatting or tags.
     */
    public Component render(Player player, Component message) {
        ChatPrefs prefs = cache.getOrDefault(player.getUniqueId(), ChatPrefs.EMPTY);

        // Show any configured stored tag. Permission is enforced when a player self-selects via
        // /chattag; admin-assigned tags must still display even if the target lacks the per-tag node.
        Component tagComp = Component.empty();
        String tagId = prefs.tag();
        if (tagId != null && tags.containsKey(tagId)) {
            tagComp = mm.deserialize(tags.get(tagId));
        }

        Component nameComp = Component.text(player.getName()).color(resolveColor(player, prefs));

        return mm.deserialize(format,
                Placeholder.component("tag", tagComp),
                Placeholder.component("faction", factionTag(player)),
                Placeholder.component("name", nameComp),
                Placeholder.component("message", message));
    }

    /** The coloured faction tag component for a player (empty if factionless or factions unavailable). */
    private Component factionTag(Player player) {
        com.tricore.faction.FactionManager f = factions;
        return f == null ? Component.empty() : f.tagComponent(player.getUniqueId());
    }

    /**
     * Builds a player's tab-list display name from {@code chat.tab-format} — their tag (if any) plus
     * their name coloured by their chat colour. Safe to call from the main thread each refresh.
     */
    public Component tabName(Player player) {
        ChatPrefs prefs = cache.getOrDefault(player.getUniqueId(), ChatPrefs.EMPTY);
        Component tagComp = Component.empty();
        String tagId = prefs.tag();
        if (tagId != null && tags.containsKey(tagId)) {
            tagComp = mm.deserialize(tags.get(tagId));
        }
        Component nameComp = Component.text(player.getName()).color(resolveColor(player, prefs));
        Component result = mm.deserialize(tabFormat,
                Placeholder.component("tag", tagComp),
                Placeholder.component("faction", factionTag(player)),
                Placeholder.component("name", nameComp));
        // Append the AFK marker (rides the periodic tab refresh; immediate on toggle).
        com.tricore.afk.AfkManager a = afk;
        if (a != null && a.isAfk(player.getUniqueId())) {
            result = result.append(mm.deserialize(a.marker()));
        }
        return result;
    }

    /**
     * The overhead-nametag prefix (chat tag + faction tag, space-separated) for a player — mirrors the tab
     * styling so the floating name above the head matches the tab list. Empty when the player has neither a
     * tag nor a faction. Used by the nametag module's per-player scoreboard team.
     */
    public Component nametagPrefix(Player player) {
        ChatPrefs prefs = cache.getOrDefault(player.getUniqueId(), ChatPrefs.EMPTY);
        Component out = Component.empty();
        String tagId = prefs.tag();
        if (tagId != null && tags.containsKey(tagId)) {
            out = out.append(mm.deserialize(tags.get(tagId))).append(Component.space());
        }
        Component faction = factionTag(player);
        if (hasContent(faction)) out = out.append(faction).append(Component.space());
        return out;
    }

    /** The player's resolved chat colour as the nearest team-compatible {@link NamedTextColor} (overhead names). */
    public NamedTextColor nametagColor(Player player) {
        ChatPrefs prefs = cache.getOrDefault(player.getUniqueId(), ChatPrefs.EMPTY);
        return NamedTextColor.nearestTo(resolveColor(player, prefs));
    }

    private static boolean hasContent(Component c) {
        return !net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(c).isEmpty();
    }

    /**
     * Resolves the name colour: the player's chosen colour if it is still allowed and permitted,
     * otherwise the configured default, otherwise {@link NamedTextColor#GRAY} as a last resort.
     */
    private TextColor resolveColor(Player player, ChatPrefs prefs) {
        String chosen = prefs.color();
        if (chosen != null) {
            boolean allowed = freeColor || (colors.contains(chosen) && player.hasPermission(COLOR_PERM + chosen));
            if (allowed) {
                TextColor c = parseColor(chosen);
                if (c != null) return c;
            }
        }
        TextColor def = parseColor(defaultColor);
        return def != null ? def : NamedTextColor.GRAY;
    }

    private net.kyori.adventure.text.format.TextColor parseColor(String name) {
        if (name == null || name.isBlank()) return null;
        if (name.startsWith("#")) return net.kyori.adventure.text.format.TextColor.fromHexString(name);
        return net.kyori.adventure.text.format.NamedTextColor.NAMES.value(name.toLowerCase(java.util.Locale.ROOT));
    }

    // -------------------------------------------------------------- preference edits

    /** Outcome of a preference change, mapped to a user message by the command layer. */
    public enum Result { OK, CLEARED, UNKNOWN, NO_PERMISSION }

    /**
     * Sets or clears the player's tag. {@code "none"}/null/blank clears it (keeping the colour);
     * an unconfigured id yields {@link Result#UNKNOWN}; a configured-but-unpermitted id yields
     * {@link Result#NO_PERMISSION}.
     */
    public Result setTag(Player player, String tagId) {
        ChatPrefs current = cache.getOrDefault(player.getUniqueId(), ChatPrefs.EMPTY);
        if (isNone(tagId)) {
            persist(player.getUniqueId(), new ChatPrefs(null, current.color()));
            return Result.CLEARED;
        }
        if (!tags.containsKey(tagId)) return Result.UNKNOWN;
        if (!player.hasPermission(TAG_PERM + tagId)) return Result.NO_PERMISSION;
        persist(player.getUniqueId(), new ChatPrefs(tagId, current.color()));
        return Result.OK;
    }

    /**
     * Sets or clears the player's name colour. {@code "none"}/null/blank clears it (keeping the tag);
     * an unconfigured colour yields {@link Result#UNKNOWN}; a configured-but-unpermitted colour yields
     * {@link Result#NO_PERMISSION}.
     */
    public Result setColor(Player player, String color) {
        ChatPrefs current = cache.getOrDefault(player.getUniqueId(), ChatPrefs.EMPTY);
        if (isNone(color)) {
            persist(player.getUniqueId(), new ChatPrefs(current.tag(), null));
            return Result.CLEARED;
        }
        if (freeColor) {
            // Any named colour or #hex the player likes — no allowlist / per-colour permission.
            if (parseColor(color) == null) return Result.UNKNOWN;
            persist(player.getUniqueId(), new ChatPrefs(current.tag(), color));
            return Result.OK;
        }
        if (!colors.contains(color)) return Result.UNKNOWN;
        if (!player.hasPermission(COLOR_PERM + color)) return Result.NO_PERMISSION;
        persist(player.getUniqueId(), new ChatPrefs(current.tag(), color));
        return Result.OK;
    }

    /**
     * Admin override: assigns (or clears with {@code "none"}) a configured tag to any player by UUID,
     * bypassing the per-tag permission. Works for offline targets. Validates synchronously, then loads
     * current prefs and persists off the main thread (updating the cache if the player is online).
     */
    public Result adminSetTag(UUID uuid, String tagId) {
        boolean clear = isNone(tagId);
        if (!clear && !tags.containsKey(tagId)) return Result.UNKNOWN;
        String newTag = clear ? null : tagId;
        db.execute(() -> {
            ChatPrefs current = cache.containsKey(uuid) ? cache.get(uuid) : db.loadChatPrefs(uuid);
            ChatPrefs updated = new ChatPrefs(newTag, current.color());
            db.saveChatPrefs(uuid, updated);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (cache.containsKey(uuid)) cache.put(uuid, updated);
                if (sync != null) sync.publishInvalidate(uuid);
            });
        });
        return clear ? Result.CLEARED : Result.OK;
    }

    /** @return every configured tag id (for admin listing), in config order. */
    public List<String> allTags() {
        return new ArrayList<>(tags.keySet());
    }

    /** @return the configured tag ids the player has permission to wear, in config order. */
    public List<String> availableTags(Player player) {
        List<String> out = new ArrayList<>();
        for (String id : tags.keySet()) {
            if (player.hasPermission(TAG_PERM + id)) out.add(id);
        }
        return out;
    }

    /** @return the configured colours the player has permission to use, in config order. */
    public List<String> availableColors(Player player) {
        List<String> out = new ArrayList<>();
        for (String color : colors) {
            if (player.hasPermission(COLOR_PERM + color)) out.add(color);
        }
        return out;
    }

    /**
     * @return the plain-text form of the player's active chat tag (e.g. {@code "[Owner] "}), or an
     *         empty string if they have no tag or no longer have permission for it. Used to mirror the
     *         tag into the Discord chat relay. Safe to call from the async chat thread.
     */
    public String activeTagPlain(Player player) {
        ChatPrefs prefs = cache.getOrDefault(player.getUniqueId(), ChatPrefs.EMPTY);
        String tagId = prefs.tag();
        if (tagId == null || !tags.containsKey(tagId)) return "";
        return PlainTextComponentSerializer.plainText().serialize(mm.deserialize(tags.get(tagId)));
    }

    // ------------------------------------------------------------------- helpers

    private static boolean isNone(String value) {
        return value == null || value.isBlank() || value.equalsIgnoreCase(NONE);
    }

    /** Publishes the new prefs to the cache and writes them through to the DB off the main thread. */
    private void persist(UUID uuid, ChatPrefs prefs) {
        cache.put(uuid, prefs); // ChatPrefs is immutable, so a fresh instance is built per change.
        db.execute(() -> db.saveChatPrefs(uuid, prefs));
        if (sync != null) sync.publishInvalidate(uuid);
    }
}
