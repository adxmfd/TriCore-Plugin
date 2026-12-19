package com.tricore.combat;

import com.tricore.region.PvpRegions;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks who is currently "in combat" (tagged) after PvP damage. While tagged a player is blocked from walking
 * or teleporting into a WorldGuard PvP-deny region (a safe zone) and from using escape commands, and logging out
 * counts as a death (their gear + XP go into a grave). Tags expire after {@code combat.tag-seconds}. Thread-safe
 * map so the async-safe {@link #isTagged} can be read from anywhere, though all mutation is on the main thread.
 */
public final class CombatManager {

    private final JavaPlugin plugin;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private final PvpRegions pvpRegions;
    private final Map<UUID, Long> tagUntil = new ConcurrentHashMap<>();

    private boolean enabled;
    private long tagMillis;
    private boolean blockSafezoneEntry;
    private boolean logDeath;
    private boolean broadcast;
    private List<String> blockedCommands;

    public CombatManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.pvpRegions = new PvpRegions();
        reload();
    }

    public void reload() {
        var c = plugin.getConfig();
        enabled = c.getBoolean("combat.enabled", true);
        tagMillis = Math.max(1, c.getInt("combat.tag-seconds", 15)) * 1000L;
        blockSafezoneEntry = c.getBoolean("combat.block-safezone-entry", true);
        logDeath = c.getBoolean("combat.log-death", true);
        broadcast = c.getBoolean("combat.broadcast", true);
        blockedCommands = c.getStringList("combat.blocked-commands").stream()
                .map(s -> s.toLowerCase(Locale.ROOT)).map(s -> s.startsWith("/") ? s.substring(1) : s).toList();
        pvpRegions.reload();
    }

    public boolean enabled() {
        return enabled;
    }

    public boolean blockSafezoneEntry() {
        return enabled && blockSafezoneEntry;
    }

    public boolean logDeath() {
        return enabled && logDeath;
    }

    public boolean broadcast() {
        return broadcast;
    }

    public PvpRegions pvpRegions() {
        return pvpRegions;
    }

    public boolean isTagged(UUID id) {
        Long until = tagUntil.get(id);
        if (until == null) return false;
        if (System.currentTimeMillis() >= until) {
            tagUntil.remove(id);
            return false;
        }
        return true;
    }

    public int secondsLeft(UUID id) {
        Long until = tagUntil.get(id);
        if (until == null) return 0;
        long ms = until - System.currentTimeMillis();
        return ms <= 0 ? 0 : (int) Math.ceil(ms / 1000.0);
    }

    /** Tags (or refreshes) a player as in combat, telling them the first time the tag goes on. */
    public void tag(Player p) {
        if (!enabled || p == null) return;
        if (p.hasPermission("tricore.combat.bypass")) return; // staff/exempt
        boolean wasTagged = isTagged(p.getUniqueId());
        tagUntil.put(p.getUniqueId(), System.currentTimeMillis() + tagMillis);
        if (!wasTagged) {
            p.sendMessage(mm.deserialize("<red>⚔ You are now in combat! <gray>Logging out will drop everything, "
                    + "and you can't enter safe zones for <white>" + (tagMillis / 1000) + "s<gray>."));
        }
    }

    public void clearTag(UUID id) {
        Long removed = tagUntil.remove(id);
        if (removed != null) {
            Player p = plugin.getServer().getPlayer(id);
            if (p != null) p.sendMessage(mm.deserialize("<green>✔ You are no longer in combat."));
        }
    }

    /** Silent removal (used on death/quit where a message would be pointless). */
    public void forgetTag(UUID id) {
        tagUntil.remove(id);
    }

    public boolean isCommandBlocked(String root) {
        return root != null && blockedCommands.contains(root.toLowerCase(Locale.ROOT));
    }

    public Component msg(String mini) {
        return mm.deserialize(mini);
    }
}
