package com.tricore.vanish;

import com.tricore.config.Messages;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.tricore.config.Messages.ph;

/**
 * Staff vanish: a vanished player is hidden from everyone without {@code tricore.vanish.see}, kept off
 * the tab list (via {@code hidePlayer}), optionally given flight/night-vision/invulnerability, and — if
 * {@code fake-messages} is on — appears to "leave" the game when vanishing and "join" when returning.
 * Vanish is session-scoped (cleared on quit). Newly joining players have current vanishers hidden from
 * them in {@link #handleJoin(Player)}.
 */
public final class VanishManager {

    public static final String SEE = "tricore.vanish.see";

    private final JavaPlugin plugin;
    private final Messages messages;
    private final Set<UUID> vanished = ConcurrentHashMap.newKeySet();
    private com.tricore.discord.DiscordBridge bridge; // optional: mirror vanish as a Discord leave/join

    private boolean fakeMessages;
    private boolean nightVision;
    private boolean invulnerable;
    private boolean allowFlight;
    private boolean noPickup;
    private boolean noMobTarget;
    private GameMode vanishGamemode; // gamemode to switch INTO on vanish (null = leave it unchanged)
    /** Each vanisher's gamemode from just before they vanished, restored on unvanish. */
    private final java.util.Map<UUID, GameMode> priorGamemode = new ConcurrentHashMap<>();

    public VanishManager(JavaPlugin plugin, Messages messages) {
        this.plugin = plugin;
        this.messages = messages;
        reload();
    }

    public void reload() {
        var c = plugin.getConfig();
        fakeMessages = c.getBoolean("vanish.fake-messages", true);
        nightVision = c.getBoolean("vanish.night-vision", true);
        invulnerable = c.getBoolean("vanish.invulnerable", true);
        allowFlight = c.getBoolean("vanish.allow-flight", true);
        noPickup = c.getBoolean("vanish.no-pickup", true);
        noMobTarget = c.getBoolean("vanish.no-mob-target", true);
        vanishGamemode = parseGamemode(c.getString("vanish.gamemode", "spectator"));
    }

    /** Parses the configured vanish gamemode; blank/"none"/"keep"/unknown = don't change gamemode (null). */
    private GameMode parseGamemode(String name) {
        if (name == null) return null;
        String v = name.trim().toUpperCase(java.util.Locale.ROOT);
        if (v.isEmpty() || v.equals("NONE") || v.equals("KEEP")) return null;
        try {
            return GameMode.valueOf(v);
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("vanish.gamemode '" + name + "' is not a valid gamemode — leaving it unchanged.");
            return null;
        }
    }

    /** Injects the Discord bridge so a vanish reads as a "left the server" (and unvanish as "joined") in Discord. */
    public void setDiscordBridge(com.tricore.discord.DiscordBridge bridge) {
        this.bridge = bridge;
    }

    public boolean isVanished(UUID uuid) { return vanished.contains(uuid); }
    public boolean isVanished(Player player) { return vanished.contains(player.getUniqueId()); }
    public boolean noPickup() { return noPickup; }
    public boolean noMobTarget() { return noMobTarget; }

    /** Flips a player's vanish state. @return the new state (true = now vanished). */
    public boolean toggle(Player player) {
        return setVanished(player, !isVanished(player));
    }

    public boolean setVanished(Player player, boolean vanish) {
        if (vanish) {
            vanished.add(player.getUniqueId());
            if (vanishGamemode != null && player.getGameMode() != vanishGamemode) {
                priorGamemode.put(player.getUniqueId(), player.getGameMode()); // remember, so unvanish restores it
                player.setGameMode(vanishGamemode);
            }
            hideFromOthers(player);
            applyEffects(player, true);
            if (fakeMessages) broadcastExcept(player, messages.get("vanish.fake-quit", ph("player", player.getName())));
            if (bridge != null) bridge.onVanish(player.getName(), true); // Discord shows them "leaving"
            messages.send(player, "vanish.enabled");
            player.sendActionBar(messages.get("vanish.actionbar"));
        } else {
            vanished.remove(player.getUniqueId());
            restorePriorGamemode(player); // restore whatever they were in before vanishing (e.g. spectator -> creative)
            showToOthers(player);
            applyEffects(player, false);
            if (fakeMessages) broadcastExcept(player, messages.get("vanish.fake-join", ph("player", player.getName())));
            if (bridge != null) bridge.onVanish(player.getName(), false); // Discord shows them "returning"
            messages.send(player, "vanish.disabled");
        }
        return vanish;
    }

    /**
     * Re-enforces per-viewer visibility of every vanished player: shown to staff with {@link #SEE} (so they can
     * see who's around), hidden from everyone else (so regular members never see them in the tab list or world).
     * Idempotent and cheap (vanished count is tiny) — called on the tab-refresh cadence so a stray player-info
     * update (e.g. the gamemode change on vanish) can't leave a vanished player showing on a regular member's tab.
     */
    public void reapplyVisibility() {
        if (vanished.isEmpty()) return;
        for (UUID id : vanished) {
            Player v = Bukkit.getPlayer(id);
            if (v == null) continue;
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (o.equals(v)) continue;
                if (o.hasPermission(SEE)) o.showPlayer(plugin, v);
                else o.hidePlayer(plugin, v);
            }
        }
    }

    /** On join, self-heal a leaked vanish (below), then hide anyone currently vanished from a player who can't see them. */
    public void handleJoin(Player joiner) {
        healLeakedVanish(joiner);
        if (joiner.hasPermission(SEE)) return;
        for (UUID id : vanished) {
            Player v = Bukkit.getPlayer(id);
            if (v != null && !v.equals(joiner)) joiner.hidePlayer(plugin, v);
        }
    }

    /**
     * Recover a player left in a broken half-vanished state by a logout while vanished: stuck in the vanish gamemode
     * ({@code spectator}) + {@link Player#isInvulnerable() invulnerable} but NOT flagged vanished (so visible on tab).
     * {@link #handleQuit(Player)} now prevents this going forward; this cleans up anyone already stuck from an earlier
     * build. Vanish is session-scoped, so a rejoining player is never legitimately in this exact state — the fingerprint
     * is specific (the only other player-invulnerable path is the transient in-dungeon downed state, which isn't in the
     * vanish gamemode). Restores SURVIVAL (their true prior gamemode was lost with the leak) and clears the effects.
     */
    private void healLeakedVanish(Player joiner) {
        if (vanishGamemode == null || isVanished(joiner)) return;
        if (joiner.getGameMode() != vanishGamemode || !joiner.isInvulnerable()) return;
        // Force-clear unconditionally (config may have changed across sessions): restore a playable, non-invincible state.
        joiner.setGameMode(GameMode.SURVIVAL);
        joiner.setInvulnerable(false);
        joiner.removePotionEffect(PotionEffectType.NIGHT_VISION);
        joiner.setFlying(false);
        joiner.setAllowFlight(false);
        priorGamemode.remove(joiner.getUniqueId());
        plugin.getLogger().info("[Vanish] cleared a leaked vanish state on " + joiner.getName()
                + " (was " + vanishGamemode + "+invulnerable but not vanished after a logout-while-vanished).");
    }

    /**
     * A real quit ENDS the (session-scoped) vanish, but the side-effects — the vanish gamemode, invulnerability, flight
     * and night-vision — are persisted in the player's saved data. If we only dropped the vanish flag, the player would
     * return stuck in spectator + invincible yet no longer hidden (visible on tab). So fully undo those effects here,
     * silently (no fake-join broadcast / Discord: to everyone else they already "left" when they vanished).
     */
    public void handleQuit(Player player) {
        boolean wasVanished = vanished.remove(player.getUniqueId());
        if (wasVanished) {
            restorePriorGamemode(player); // spectator -> whatever they were before vanishing (survival/creative/...)
            applyEffects(player, false);  // clear invulnerable / flight / night-vision
        }
        priorGamemode.remove(player.getUniqueId()); // don't leak (no-op if restorePriorGamemode already removed it)
    }

    /** Restore + forget a vanisher's pre-vanish gamemode, if one was recorded (no-op when vanish.gamemode is 'keep'). */
    private void restorePriorGamemode(Player player) {
        GameMode prior = priorGamemode.remove(player.getUniqueId());
        if (prior != null && player.getGameMode() != prior) {
            player.setGameMode(prior);
        }
    }

    // ------------------------------------------------------------------ helpers

    private void hideFromOthers(Player player) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.equals(player) && !other.hasPermission(SEE)) other.hidePlayer(plugin, player);
        }
    }

    private void showToOthers(Player player) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.equals(player)) other.showPlayer(plugin, player);
        }
    }

    private void applyEffects(Player player, boolean on) {
        if (on) {
            if (invulnerable) player.setInvulnerable(true);
            if (allowFlight) player.setAllowFlight(true);
            if (nightVision) {
                player.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION,
                        PotionEffect.INFINITE_DURATION, 0, false, false, false));
            }
        } else {
            if (invulnerable) player.setInvulnerable(false);
            if (nightVision) player.removePotionEffect(PotionEffectType.NIGHT_VISION);
            if (allowFlight && player.getGameMode() != GameMode.CREATIVE && player.getGameMode() != GameMode.SPECTATOR) {
                player.setFlying(false);
                player.setAllowFlight(false);
            }
        }
    }

    private void broadcastExcept(Player exclude, Component message) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.equals(exclude)) p.sendMessage(message);
        }
        Bukkit.getConsoleSender().sendMessage(message);
    }
}
