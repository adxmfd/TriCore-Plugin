package com.tricore.gui;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Lightweight chat-driven text input for GUIs. Inventory menus can't take free text (a 1-6 char tag,
 * a faction name, a {@code #hex} colour), so a button closes the menu and calls {@link #await} — the
 * player's next chat line is captured and delivered to the callback instead of being broadcast.
 *
 * <p>{@link ChatPromptListener} feeds messages in on the async chat thread; the callback itself is
 * hopped to the main thread so it may safely mutate faction state and reopen menus.
 */
public final class ChatPrompt {

    /** An abandoned prompt expires after this long, so a later unrelated chat line isn't swallowed. */
    private static final long TTL_MILLIS = 120_000L;

    private record Pending(Consumer<String> handler, long expiresAt) {}

    private final JavaPlugin plugin;
    /** uuid -> one-shot handler (with expiry) for that player's next chat message. */
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();

    public ChatPrompt(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /** Captures {@code player}'s next chat line (typing "cancel" aborts silently). Expires after ~2 min. */
    public void await(Player player, Consumer<String> onInput) {
        pending.put(player.getUniqueId(), new Pending(onInput, System.currentTimeMillis() + TTL_MILLIS));
    }

    public boolean isAwaiting(UUID uuid) {
        Pending p = pending.get(uuid);
        if (p == null) return false;
        if (p.expiresAt() < System.currentTimeMillis()) {
            pending.remove(uuid);
            return false;
        }
        return true;
    }

    public void cancel(UUID uuid) {
        pending.remove(uuid);
    }

    /**
     * Consumes a chat message as prompt input. Called on the async chat thread.
     *
     * @return true if the message was captured (and should not be broadcast)
     */
    public boolean consume(Player player, String message) {
        Pending p = pending.remove(player.getUniqueId());
        if (p == null) return false;
        if (p.expiresAt() < System.currentTimeMillis()) return false; // expired — let the message through
        Consumer<String> handler = p.handler();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (message.equalsIgnoreCase("cancel")) return;
            try {
                handler.accept(message);
            } catch (Throwable ignored) {
            }
        });
        return true;
    }

    /** Drops any pending prompt (call on quit). */
    public void clear(UUID uuid) {
        pending.remove(uuid);
    }
}
