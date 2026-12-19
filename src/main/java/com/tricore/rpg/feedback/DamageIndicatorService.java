package com.tricore.rpg.feedback;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Floating damage numbers (presentation.md §2): a short-lived, non-persistent {@link TextDisplay} popped above a
 * hit entity showing the <b>actual</b> damage dealt. Critical hits (vanilla crit, critical arrow, or an ability
 * hit) render gold + bold with a {@code ✧} marker; normal hits are white. A small random offset keeps stacked
 * hits legible. The display is auto-removed after a short lifespan and is {@code setPersistent(false)} so a
 * crash/stop can never leak it — mirroring the DungeonSpike armour-stand discipline.
 */
public final class DamageIndicatorService {

    private final JavaPlugin plugin;
    private final Set<TextDisplay> active = ConcurrentHashMap.newKeySet(); // live indicators (for disable cleanup)
    private volatile long lifespanTicks = 18L; // ~0.9s

    public DamageIndicatorService(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void setLifespanTicks(long ticks) {
        this.lifespanTicks = Math.max(1, ticks);
    }

    /** Pop a white/gold damage number at {@code loc} (default palette — vanilla + non-ability hits). */
    public void show(Location loc, double damage, boolean crit) {
        show(loc, damage, crit, null);
    }

    /**
     * Pop a damage number at {@code loc}. {@code damage} is the final damage; {@code crit} adds the {@code ✦ … ✦}
     * sparkles (bold); {@code color} tints the number — an ability's {@code indicatorColor()} for ability hits, or
     * {@code null} to use the default (gold for a crit, white otherwise). Sparkles (crit) and colour are
     * independent, so an ability crit shows the ability's colour <b>and</b> the sparkles.
     */
    public void show(Location loc, double damage, boolean crit, TextColor color) {
        World world = loc.getWorld();
        if (world == null) return;

        long shown = Math.round(damage); // Minecraft-scale integers
        if (shown <= 0) return; // fully mitigated / absorbed hit — don't pop a misleading number

        double ox = (Math.random() - 0.5) * 0.8;
        double oz = (Math.random() - 0.5) * 0.8;
        double oy = (Math.random() - 0.5) * 0.3;
        Location at = loc.clone().add(ox, 0.4 + oy, oz);

        TextColor tint = color != null ? color : (crit ? NamedTextColor.GOLD : NamedTextColor.WHITE);
        Component text = crit
                ? Component.text("✦ " + shown + " ✦", tint).decorate(TextDecoration.BOLD)
                : Component.text(Long.toString(shown), tint);

        TextDisplay display = world.spawn(at, TextDisplay.class, d -> {
            d.text(text);
            d.setBillboard(Display.Billboard.CENTER);       // always faces the viewer
            d.setPersistent(false);                          // never saved → can't leak on crash
            d.setDefaultBackground(false);
            d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0)); // transparent (no dark box)
            d.setViewRange(0.5f);                             // only visible up close
            d.setShadowed(false);
        });
        active.add(display);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            active.remove(display);
            if (display.isValid()) display.remove();
        }, lifespanTicks);
    }

    /** Remove any still-floating indicators immediately (called on module disable so none linger). */
    public void clearAll() {
        for (TextDisplay d : active) {
            if (d.isValid()) d.remove();
        }
        active.clear();
    }
}
