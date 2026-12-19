package com.tricore.sync;

import com.tricore.auth.AuthManager;
import com.tricore.chat.ChatManager;
import com.tricore.home.HomeManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Cross-server sync (P5-3) over the proxy's plugin-messaging channel. With a shared backend (P5-2) a
 * player's auth session already carries across servers via the {@code sessions} table; this adds
 * cache-coherence: when a player's homes/chat prefs change on one backend, an {@code INVALIDATE} message
 * tells the others to drop (and reload for online players) that player's cache so they don't serve stale
 * data.
 *
 * <p>Uses the legacy {@code BungeeCord} plugin channel (Velocity accepts it too) with the
 * {@code Forward}/{@code ONLINE} sub-channel. Plugin messages only flow while a player is present to
 * carry them, and are delivered on the main thread. Opt-in via {@code sync.enabled}; needs
 * {@code storage.type: mysql} to be useful.
 */
public final class SyncManager implements PluginMessageListener {

    private static final String CHANNEL = "BungeeCord"; // legacy id; recognised by BungeeCord and Velocity
    private static final String TAG = "tricore:sync";

    private final JavaPlugin plugin;
    private final HomeManager homes;
    private final ChatManager chat;
    private volatile AuthManager auth; // for auth-state propagation (P5-3); wired after construction
    private volatile boolean enabled;
    private volatile boolean registered;

    public SyncManager(JavaPlugin plugin, HomeManager homes, ChatManager chat) {
        this.plugin = plugin;
        this.homes = homes;
        this.chat = chat;
        reload();
    }

    /** Injects the auth manager so inbound AUTHED/LOGOUT/UNREGISTER messages can be applied. */
    public void setAuthManager(AuthManager auth) {
        this.auth = auth;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void reload() {
        enabled = plugin.getConfig().getBoolean("sync.enabled", false);
    }

    /** Registers the plugin-messaging channels when enabled (idempotent). Call after reload/on enable. */
    public void register() {
        if (!enabled || registered) return;
        var messenger = Bukkit.getMessenger();
        messenger.registerOutgoingPluginChannel(plugin, CHANNEL);
        messenger.registerIncomingPluginChannel(plugin, CHANNEL, this);
        registered = true;
    }

    public void unregister() {
        if (!registered) return;
        Bukkit.getMessenger().unregisterOutgoingPluginChannel(plugin, CHANNEL);
        Bukkit.getMessenger().unregisterIncomingPluginChannel(plugin, CHANNEL, this);
        registered = false;
    }

    /** Tells other backends to drop {@code uuid}'s cached homes/chat prefs. No-op if sync is off. */
    public void publishInvalidate(UUID uuid) {
        publish("INVALIDATE", uuid);
    }

    /**
     * Propagates an auth-state change ({@code AUTHED} / {@code LOGOUT} / {@code UNREGISTER}) to other
     * backends (P5-3) so a player authenticated on one server is trusted on another, and a logout /
     * unregister takes effect network-wide. No-op if sync is off.
     */
    public void publishAuth(String action, UUID uuid) {
        publish(action, uuid);
    }

    private void publish(String action, UUID uuid) {
        if (!enabled || !registered) return;
        Player carrier = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        if (carrier == null) return; // plugin messaging needs a player connection to travel through
        try {
            byte[] payload = (action + "|" + uuid).getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeUTF("Forward");
            out.writeUTF("ONLINE");   // deliver to every other server
            out.writeUTF(TAG);
            out.writeShort(payload.length);
            out.write(payload);
            carrier.sendPluginMessage(plugin, CHANNEL, bytes.toByteArray());
        } catch (Exception e) {
            plugin.getLogger().warning("Cross-server publish failed: " + e.getMessage());
        }
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!enabled || !CHANNEL.equals(channel)) return;
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(message));
            String tag = in.readUTF();
            if (!TAG.equals(tag)) return; // not ours
            short len = in.readShort();
            byte[] data = new byte[len];
            in.readFully(data);
            String[] parts = new String(data, StandardCharsets.UTF_8).split("\\|", 2);
            if (parts.length != 2) return;
            UUID uuid;
            try {
                uuid = UUID.fromString(parts[1]);
            } catch (IllegalArgumentException e) {
                return;
            }
            // Delivered on the main thread.
            AuthManager a = auth;
            switch (parts[0]) {
                case "INVALIDATE" -> {
                    // Drop the stale cache and reload for anyone online here.
                    homes.unloadPlayer(uuid);
                    chat.unloadPlayer(uuid);
                    if (Bukkit.getPlayer(uuid) != null) {
                        homes.loadPlayer(uuid);
                        chat.loadPlayer(uuid);
                    }
                }
                case "AUTHED" -> { if (a != null) a.applyRemoteAuthed(uuid); }
                case "LOGOUT" -> { if (a != null) a.applyRemoteLogout(uuid); }
                case "UNREGISTER" -> {
                    if (a != null) a.applyRemoteUnregister(uuid);
                    homes.unloadPlayer(uuid);
                    chat.unloadPlayer(uuid);
                }
                default -> { /* unknown action */ }
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Cross-server message handling failed: " + e.getMessage());
        }
    }
}
