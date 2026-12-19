package com.devnotice;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.server.ServerListPingEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * A tiny, standalone Paper plugin for the DEV server only: it replaces the vanilla "You are not white-listed"
 * kick message with a configurable notice (and, optionally, the server-list MOTD) so anyone who stumbles onto
 * the dev server is told not to join. No dependency on TriCore or anything else.
 *
 * <p>Messages are MiniMessage strings; they are cached as {@link Component}s and re-parsed only on reload /
 * {@code /devnotice} edits, so the hot login/ping paths just hand back a prebuilt component.
 */
public final class DevWhitelistNoticePlugin extends JavaPlugin implements Listener {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    /** Fallbacks used if a config value is missing or blank (keeps the plugin useful out-of-the-box). */
    static final String DEFAULT_WHITELIST =
            "<red><bold>⚠ PRIVATE DEV SERVER ⚠</bold></red>\n"
          + "<gray>This is a development / test server.</gray>\n"
          + "<yellow>Please do not join — you are not whitelisted.</yellow>";
    static final String DEFAULT_MOTD =
            "<red><bold>⚠ Private Dev Server</bold></red> <gray>—</gray> <yellow>please do not join</yellow>";

    private volatile Component whitelistMessage = deserialize(DEFAULT_WHITELIST);
    private volatile boolean motdEnabled = true;
    private volatile Component motdMessage = deserialize(DEFAULT_MOTD);

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reload();

        getServer().getPluginManager().registerEvents(this, this);

        var cmd = getCommand("devnotice");
        if (cmd != null) {
            DevNoticeCommand exec = new DevNoticeCommand(this);
            cmd.setExecutor(exec);
            cmd.setTabCompleter(exec);
        }

        getLogger().info("DevWhitelistNotice enabled — custom not-whitelisted message"
                + (motdEnabled ? " + MOTD override" : "") + " active. (Install on the DEV server ONLY.)");
    }

    /** Re-read config.yml and rebuild the cached components. */
    public void reload() {
        reloadConfig();
        whitelistMessage = deserialize(orDefault(getConfig().getString("whitelist-message"), DEFAULT_WHITELIST));
        motdEnabled = getConfig().getBoolean("motd.enabled", true);
        motdMessage = deserialize(orDefault(getConfig().getString("motd.message"), DEFAULT_MOTD));
    }

    /** Parse a MiniMessage string, tolerating a literal {@code \n} typed in-game as a real line break. */
    static Component deserialize(String raw) {
        return MM.deserialize(raw.replace("\\n", "\n"));
    }

    private static String orDefault(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value;
    }

    // ------------------------------------------------------------------ events

    /** Swap the vanilla whitelist kick text for our notice (only when the login was rejected for whitelist). */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLogin(PlayerLoginEvent event) {
        if (event.getResult() == PlayerLoginEvent.Result.KICK_WHITELIST) {
            event.kickMessage(whitelistMessage);
        }
    }

    /** Optionally override the server-list MOTD so the warning shows before anyone clicks Join. */
    @EventHandler
    public void onPing(ServerListPingEvent event) {
        if (motdEnabled) {
            event.motd(motdMessage);
        }
    }

    // ------------------------------------------------------------------ command hooks

    public Component whitelistMessage() { return whitelistMessage; }
    public Component motdMessage() { return motdMessage; }
    public boolean motdEnabled() { return motdEnabled; }

    /** Persist a new whitelist message (raw MiniMessage) to config.yml and apply it immediately. */
    public void setWhitelistMessage(String raw) {
        getConfig().set("whitelist-message", raw);
        saveConfig();
        reload();
    }

    public void setMotdMessage(String raw) {
        getConfig().set("motd.message", raw);
        saveConfig();
        reload();
    }

    public void setMotdEnabled(boolean enabled) {
        getConfig().set("motd.enabled", enabled);
        saveConfig();
        reload();
    }
}
