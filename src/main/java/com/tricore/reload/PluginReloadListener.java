package com.tricore.reload;

import com.tricore.config.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

/**
 * A standalone {@code /reload} that reloads plugin <em>configs</em> instead of doing a (discouraged)
 * full server reload:
 * <ul>
 *   <li>{@code /reload all} — re-reads every enabled plugin's config.</li>
 *   <li>{@code /reload <plugin>} — reloads just that plugin, matched by its {@code plugins/} folder name.</li>
 * </ul>
 *
 * <p>Implemented by intercepting the command at {@link PlayerCommandPreprocessEvent} /
 * {@link ServerCommandEvent} (LOWEST priority) and cancelling it, so it reliably owns {@code /reload}
 * without the plugin-vs-built-in command-name shadowing problem. The namespaced {@code /bukkit:reload}
 * is deliberately left untouched, so a real full server reload is still available if ever needed.
 *
 * <p>TriCore reloads itself fully (re-applying every subsystem via {@code reloadAll}); every other plugin
 * gets a best-effort {@link Plugin#reloadConfig()} — fully effective for plugins that read their config
 * on access, and harmless for plugins that only read settings at enable time.
 */
public final class PluginReloadListener implements Listener {

    private static final String PERMISSION = "tricore.reload";

    private final JavaPlugin tricore;
    private final Messages messages;
    private final Runnable reloadTriCore;

    public PluginReloadListener(JavaPlugin tricore, Messages messages, Runnable reloadTriCore) {
        this.tricore = tricore;
        this.messages = messages;
        this.reloadTriCore = reloadTriCore;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        if (handle(event.getMessage(), event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onServerCommand(ServerCommandEvent event) {
        if (handle(event.getCommand(), event.getSender())) event.setCancelled(true);
    }

    /** @return true if this was a {@code /reload …} we handled (so the event should be cancelled). */
    private boolean handle(String raw, CommandSender sender) {
        if (raw == null || raw.isBlank()) return false;
        String cmd = raw.startsWith("/") ? raw.substring(1) : raw;
        String[] tokens = cmd.trim().split("\\s+");
        if (tokens.length == 0) return false;
        // Only the bare label "reload" — never a namespaced /bukkit:reload (that full reload is left alone).
        if (!tokens[0].equalsIgnoreCase("reload")) return false;

        if (!sender.hasPermission(PERMISSION)) {
            messages.send(sender, "general.no-permission");
            return true;
        }
        if (tokens.length < 2) {
            sender.sendMessage(line("Usage: /reload all  |  /reload <plugin>", NamedTextColor.YELLOW));
            return true;
        }
        if (tokens[1].equalsIgnoreCase("all")) {
            reloadAll(sender);
        } else {
            reloadOne(sender, tokens[1]);
        }
        return true;
    }

    private void reloadAll(CommandSender sender) {
        int ok = 0, failed = 0;
        for (Plugin p : Bukkit.getPluginManager().getPlugins()) {
            if (!p.isEnabled()) continue;
            try {
                reloadPlugin(p);
                ok++;
            } catch (Throwable t) {
                failed++;
                tricore.getLogger().warning("Reload of " + p.getName() + " failed: " + t);
            }
        }
        sender.sendMessage(line("Reloaded " + ok + " plugin config" + (ok == 1 ? "" : "s")
                + (failed > 0 ? " (" + failed + " failed — see console)" : "") + ".", NamedTextColor.GREEN));
    }

    private void reloadOne(CommandSender sender, String name) {
        Plugin target = null;
        for (Plugin p : Bukkit.getPluginManager().getPlugins()) {
            if (p.getName().equalsIgnoreCase(name)) {
                target = p;
                break;
            }
        }
        if (target == null) {
            sender.sendMessage(line("No plugin named '" + name + "'. Loaded: "
                    + String.join(", ", pluginNames()), NamedTextColor.RED));
            return;
        }
        if (!target.isEnabled()) {
            sender.sendMessage(line(target.getName() + " is not enabled.", NamedTextColor.RED));
            return;
        }
        try {
            reloadPlugin(target);
            sender.sendMessage(line("Reloaded " + target.getName() + "'s config.", NamedTextColor.GREEN));
        } catch (Throwable t) {
            tricore.getLogger().warning("Reload of " + target.getName() + " failed: " + t);
            sender.sendMessage(line("Reload of " + target.getName() + " failed: " + t.getMessage(),
                    NamedTextColor.RED));
        }
    }

    /** TriCore re-applies everything; other plugins get a best-effort config re-read. */
    private void reloadPlugin(Plugin p) {
        if (p == tricore) {
            reloadTriCore.run();
        } else {
            p.reloadConfig();
        }
    }

    private List<String> pluginNames() {
        List<String> names = new ArrayList<>();
        for (Plugin p : Bukkit.getPluginManager().getPlugins()) names.add(p.getName());
        return names;
    }

    private Component line(String text, NamedTextColor color) {
        return messages.prefix().append(Component.text(text, color));
    }
}
