package com.tricore.health;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A cross-platform health indicator (inspired by the Bedrock "Simple Health Indicator" add-on, but rendered
 * server-side so it works for Java and Bedrock/Geyser alike). When a player strikes a living target, the
 * target's remaining health is shown in the attacker's action bar and — for non-player mobs — briefly above
 * the mob's head as a heart nameplate that restores itself afterwards. Entities that already carry a custom
 * name (named mobs, pets, the Infernal Warden) are left untouched.
 */
public final class HealthIndicatorManager {

    private static final String HEART = "❤";

    /** The overhead name/visibility to put back once the indicator times out. */
    private record Restore(Component name, boolean visible, int taskId) {}

    private final JavaPlugin plugin;
    private final Map<UUID, Restore> tracked = new ConcurrentHashMap<>();

    private volatile boolean enabled;
    private volatile boolean actionBar;
    private volatile boolean overhead;
    private volatile boolean includePlayers;
    private volatile int overheadTicks;

    public HealthIndicatorManager(JavaPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        FileConfiguration c = plugin.getConfig();
        enabled = c.getBoolean("health-indicator.enabled", true);
        actionBar = c.getBoolean("health-indicator.action-bar", true);
        overhead = c.getBoolean("health-indicator.overhead", true);
        includePlayers = c.getBoolean("health-indicator.include-players", true);
        overheadTicks = Math.max(20, c.getInt("health-indicator.overhead-seconds", 5) * 20);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean includePlayers() {
        return includePlayers;
    }

    /** Called on a player-dealt hit (finalDamage is the post-mitigation amount). */
    public void onHit(Player attacker, LivingEntity victim, double finalDamage) {
        if (!enabled || victim == null) return;
        double max = maxHealth(victim);
        double cur = Math.max(0, victim.getHealth() - Math.max(0, finalDamage));

        if (actionBar && attacker != null && !attacker.equals(victim)) {
            attacker.sendActionBar(actionBarLine(label(victim), cur, max));
        }
        if (overhead && cur > 0 && !(victim instanceof Player)) {
            showOverhead(victim, cur, max);
        }
    }

    // ---------------------------------------------------------------- overhead nameplate

    private void showOverhead(LivingEntity victim, double cur, double max) {
        UUID id = victim.getUniqueId();
        Restore r = tracked.get(id);
        if (r == null) {
            if (victim.customName() != null) return; // respect existing names (named mobs, the boss)
            r = new Restore(null, victim.isCustomNameVisible(), -1);
        } else if (r.taskId() != -1) {
            Bukkit.getScheduler().cancelTask(r.taskId());
        }
        victim.customName(heartBar(cur, max));
        victim.setCustomNameVisible(true);
        int task = Bukkit.getScheduler().runTaskLater(plugin, () -> restore(id), overheadTicks).getTaskId();
        tracked.put(id, new Restore(r.name(), r.visible(), task));
    }

    private void restore(UUID id) {
        Restore r = tracked.remove(id);
        if (r == null) return;
        var entity = Bukkit.getEntity(id);
        if (!(entity instanceof LivingEntity le) || !le.isValid()) return;
        le.customName(r.name());
        le.setCustomNameVisible(r.visible());
    }

    /** Clears every active nameplate (called on disable). */
    public void clearAll() {
        for (UUID id : Map.copyOf(tracked).keySet()) restore(id);
        tracked.clear();
    }

    // ---------------------------------------------------------------- rendering

    private Component actionBarLine(String name, double cur, double max) {
        return Component.text(name + "  ", NamedTextColor.WHITE)
                .append(Component.text(HEART + " ", color(cur, max)))
                .append(Component.text(trim(cur) + "/" + trim(max), color(cur, max)));
    }

    private Component heartBar(double cur, double max) {
        return Component.text(HEART + " " + trim(cur) + "/" + trim(max), color(cur, max));
    }

    private static TextColor color(double cur, double max) {
        double ratio = max <= 0 ? 0 : cur / max;
        if (ratio > 0.5) return NamedTextColor.GREEN;
        if (ratio > 0.25) return NamedTextColor.GOLD;
        return NamedTextColor.RED;
    }

    private double maxHealth(LivingEntity e) {
        AttributeInstance a = e.getAttribute(Attribute.MAX_HEALTH);
        return a != null ? a.getValue() : Math.max(1, e.getHealth());
    }

    private String label(LivingEntity e) {
        if (e instanceof Player p) return p.getName();
        // Prefer a real custom name (named mobs, the Warden) — but not the health nameplate we set ourselves.
        if (e.customName() != null && !tracked.containsKey(e.getUniqueId())) {
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                    .serialize(e.customName());
        }
        String raw = e.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return raw.isEmpty() ? "Entity" : Character.toUpperCase(raw.charAt(0)) + raw.substring(1);
    }

    private static String trim(double v) {
        return v == Math.floor(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }
}
