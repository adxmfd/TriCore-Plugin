package com.tricore.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.Set;

/**
 * Loads {@code messages.yml} and renders entries with MiniMessage. The {@code <prefix>} tag is
 * always available. Dynamic values are inserted with {@link #ph(String, String)} which uses an
 * <em>unparsed</em> placeholder, so player-supplied text can never inject formatting tags.
 *
 * <p>On (re)load the on-disk file is upgrade-merged against the bundled resource so message keys
 * added in a newer TriCore version appear automatically instead of showing as raw paths.
 */
public final class Messages {

    private final JavaPlugin plugin;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private FileConfiguration cfg;
    private Component prefix = Component.empty();

    public Messages(JavaPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        // Fill in any message keys added by a newer version (messages.yml has a fixed key set, so a
        // full deep-merge is safe — no protected collections).
        ConfigMigrator.mergeMissingKeys(plugin, "messages.yml", Set.of());
        cfg = YamlConfiguration.loadConfiguration(file);
        prefix = mm.deserialize(cfg.getString("prefix", ""));
    }

    /** Convenience factory for an injection-safe dynamic placeholder ({@code <key>} -> value). */
    public static TagResolver ph(String key, String value) {
        return Placeholder.unparsed(key, value == null ? "" : value);
    }

    public Component prefix() {
        return prefix;
    }

    public Component get(String path, TagResolver... resolvers) {
        String raw = cfg.getString(path);
        if (raw == null) {
            plugin.getLogger().warning("Missing message: " + path);
            return Component.text(path);
        }
        TagResolver[] all = new TagResolver[resolvers.length + 1];
        all[0] = Placeholder.component("prefix", prefix);
        System.arraycopy(resolvers, 0, all, 1, resolvers.length);
        return mm.deserialize(raw, all);
    }

    /**
     * Like {@link #get} but returns {@code null} when the key is missing or intentionally blank — so a caller can
     * fall back to a default (e.g. leave the vanilla join/leave message untouched).
     */
    public Component getOrNull(String path, TagResolver... resolvers) {
        String raw = cfg.getString(path);
        if (raw == null || raw.isBlank()) return null;
        return get(path, resolvers);
    }

    /** Sends {@code path} to {@code to}. A blank (intentionally empty) message is skipped. */
    public void send(CommandSender to, String path, TagResolver... resolvers) {
        String raw = cfg.getString(path);
        if (raw != null && raw.isBlank()) return;
        to.sendMessage(get(path, resolvers));
    }
}
