package com.tricore.rpg.socket;

import com.tricore.item.ItemKeys;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;

/**
 * The ambient <b>Rune HUD</b> (R8) — a per-player boss bar (modelled on {@code DungeonHud}) that shows each equipped
 * rune's live "Equipped X/4" and a ◆ ACTIVE / ◇ LOCKED pip per threshold, so the wearer can see their set synergy at
 * a glance. Refreshed on the shared {@link StoneEffectService} ticker (~2 Hz); no per-player schedulers. Per-player
 * toggle via {@code /rune hud} (default on); the bar is only shown while at least one rune is worn. {@code /rune}
 * (info) shows the same per-threshold state in chat via {@link #thresholdPips}.
 */
public final class RuneHud {

    private static final String ACTIVE = "◆"; // filled = threshold met
    private static final String LOCKED = "◇"; // hollow = threshold locked
    private static final int MAX_RUNES_ON_BAR = 4;

    private final ItemKeys keys;
    private final Map<UUID, BossBar> bars = new HashMap<>();
    private final Set<UUID> disabled = new HashSet<>(); // players who turned the HUD off

    public RuneHud(ItemKeys keys) {
        this.keys = keys;
    }

    /** True if the HUD is enabled for {@code player} (default on). */
    public boolean isEnabled(UUID id) {
        return !disabled.contains(id);
    }

    /** Toggle the HUD for {@code player}; returns the new enabled state. Hides the bar immediately when turned off. */
    public boolean toggle(Player player) {
        UUID id = player.getUniqueId();
        boolean nowEnabled;
        if (disabled.contains(id)) {
            disabled.remove(id);
            nowEnabled = true;
        } else {
            disabled.add(id);
            nowEnabled = false;
            remove(id);
        }
        return nowEnabled;
    }

    /** Refresh (or hide) the rune bar for one player — called from the shared ticker. */
    public void update(Player player) {
        UUID id = player.getUniqueId();
        if (disabled.contains(id)) {
            remove(id);
            return;
        }
        Map<String, Integer> runes = SocketItems.wornRuneCounts(player, keys);
        if (runes.isEmpty()) {
            remove(id);
            return;
        }

        Component title = Component.text("Runes  ", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD);
        int shown = 0;
        double bestFraction = 0.0; // the fullest rune's completion drives the bar fill
        for (Map.Entry<String, Integer> e : runes.entrySet()) {
            RuneType rune = RuneType.byId(e.getKey());
            if (rune == null) continue;
            int count = Math.min(RuneType.MAX_PIECES, e.getValue());
            bestFraction = Math.max(bestFraction, count / (double) RuneType.MAX_PIECES);
            if (shown++ >= MAX_RUNES_ON_BAR) continue;
            if (shown > 1) title = title.append(Component.text("  "));
            title = title.append(Component.text(rune.display() + " ", rune.family().color()))
                    .append(Component.text(count + "/" + RuneType.MAX_PIECES + " ", NamedTextColor.WHITE))
                    .append(pipBar(rune, count));
        }

        float progress = (float) Math.max(0.0, Math.min(1.0, bestFraction));
        BossBar bar = bars.get(id);
        if (bar == null) {
            bar = BossBar.bossBar(title, progress, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS);
            bars.put(id, bar);
        } else {
            bar.name(title);
            bar.progress(progress);
        }
        player.showBossBar(bar);
    }

    /** The compact ◆/◇ pip run for one rune's thresholds (active vs locked at the current worn count). */
    private static Component pipBar(RuneType rune, int count) {
        Component c = Component.empty();
        for (RuneThreshold t : rune.thresholds()) {
            boolean active = count >= t.pieces();
            c = c.append(Component.text(active ? ACTIVE : LOCKED,
                    active ? NamedTextColor.GREEN : NamedTextColor.DARK_GRAY));
        }
        return c;
    }

    /** Per-threshold chat lines for {@code /rune} info: "◆ (2/4) heal 8% of melee damage dealt" (ACTIVE) or ◇ (LOCKED). */
    public static List<Component> thresholdPips(RuneType rune, int count) {
        List<Component> out = new ArrayList<>();
        for (RuneThreshold t : rune.thresholds()) {
            boolean active = count >= t.pieces();
            out.add(Component.text("  " + (active ? ACTIVE : LOCKED) + " ",
                            active ? NamedTextColor.GREEN : NamedTextColor.DARK_GRAY)
                    .append(Component.text("(" + t.pieces() + "/" + RuneType.MAX_PIECES + ") ", NamedTextColor.GRAY))
                    .append(Component.text(t.hint(), active ? NamedTextColor.WHITE : NamedTextColor.GRAY))
                    .decoration(TextDecoration.ITALIC, false));
        }
        return out;
    }

    /** Hide + drop the bar for one player. */
    public void remove(UUID id) {
        BossBar bar = bars.remove(id);
        if (bar != null) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.hideBossBar(bar);
        }
    }

    /** Hide every rune bar (module disable). */
    public void clearAll() {
        for (Map.Entry<UUID, BossBar> e : bars.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null) p.hideBossBar(e.getValue());
        }
        bars.clear();
    }
}
