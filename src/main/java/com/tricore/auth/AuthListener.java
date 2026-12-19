package com.tricore.auth;

import com.tricore.config.Messages;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Locale;

/**
 * Enforces the restrictions placed on an unauthenticated player. {@link AuthManager} owns the auth
 * state and the visual blindness effect; this class blocks the <em>actions</em> such a player must
 * not perform. Every handler is a no-op unless the player is "locked" (auth enabled and the player
 * not yet authenticated) and the relevant {@code auth.restrictions.*} flag is on — those flags are
 * read live from the config so a reload takes effect immediately without re-registering listeners.
 */
public final class AuthListener implements Listener {

    private final JavaPlugin plugin;
    private final AuthManager auth;
    private final Messages messages;

    public AuthListener(JavaPlugin plugin, AuthManager auth, Messages messages) {
        this.plugin = plugin;
        this.auth = auth;
        this.messages = messages;
    }

    /** @return true when {@code p} is subject to auth restrictions (enabled and not yet logged in). */
    private boolean locked(Player p) {
        return auth.isEnabled() && !auth.isAuthenticated(p);
    }

    /** Reads a live {@code auth.restrictions.<key>} boolean, defaulting to on (secure default). */
    private boolean flag(String key) {
        return plugin.getConfig().getBoolean("auth.restrictions." + key, true);
    }

    // ------------------------------------------------------------------ lifecycle

    /**
     * Screens the connection for the dynamic IP protections (temporary blocks from account-takeover
     * reclaim / post-logout brute force). Runs at {@code PlayerLoginEvent} — before the duplicate-UUID
     * swap — so refusing a flagged aggressor here also prevents it from kicking the reclaimed owner.
     * Runs after {@link IpGuard} (which is {@code HIGH}); {@code NORMAL} is fine and stays out of its way.
     */
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onLogin(PlayerLoginEvent event) {
        String ip = (event.getAddress() != null) ? event.getAddress().getHostAddress() : "";
        Component deny = auth.screenLogin(event.getPlayer().getUniqueId(), event.getPlayer().getName(), ip);
        if (deny != null) event.disallow(PlayerLoginEvent.Result.KICK_OTHER, deny);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        auth.handleJoin(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        auth.handleQuit(event.getPlayer());
    }

    // ------------------------------------------------------------------ restrictions

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (!locked(player) || !flag("freeze-movement")) return;
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) return;
        // Let them turn their head freely, but pin them to their block: block any horizontal move and
        // any upward move (jumping/climbing), while still allowing gravity to pull them to the ground.
        boolean movedHorizontally = from.getBlockX() != to.getBlockX() || from.getBlockZ() != to.getBlockZ();
        boolean movedUp = to.getBlockY() > from.getBlockY();
        if (movedHorizontally || movedUp) {
            Location pinned = from.clone();
            pinned.setYaw(to.getYaw());
            pinned.setPitch(to.getPitch());
            event.setTo(pinned);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        if (!locked(player) || !flag("block-chat")) return;
        event.setCancelled(true);
        messages.send(player, "general.must-authenticate");
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (!locked(player) || !flag("block-commands")) return;
        // First token, without the leading slash and lower-cased: e.g. "/Login secret" -> "login".
        String raw = event.getMessage();
        String stripped = raw.startsWith("/") ? raw.substring(1) : raw;
        String first = stripped.toLowerCase(Locale.ROOT).split(" ")[0];
        List<String> allowed = plugin.getConfig().getStringList("auth.allowed-commands");
        if (allowed.contains(first)) return; // login/register etc. must still work while locked
        event.setCancelled(true);
        messages.send(player, "general.must-authenticate");
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (locked(event.getPlayer()) && flag("block-interaction")) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (locked(event.getPlayer()) && flag("block-block-changes")) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (locked(event.getPlayer()) && flag("block-block-changes")) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player && locked(player) && flag("block-inventory")) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDropItem(PlayerDropItemEvent event) {
        if (locked(event.getPlayer()) && flag("block-item-drop-pickup")) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPickupItem(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && locked(player) && flag("block-item-drop-pickup")) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && locked(player) && flag("block-damage")) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && locked(player) && flag("prevent-hunger-loss")) {
            event.setCancelled(true);
        }
    }
}
