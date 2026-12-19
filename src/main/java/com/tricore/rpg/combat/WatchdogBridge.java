package com.tricore.rpg.combat;

import com.tricore.watchdog.WatchdogManager;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The RPG layer's single seam into the anti-cheat (Phase-0 contract). It (a) opens the Watchdog
 * <em>sanctioned-ability window</em> around server-dealt synthetic bursts so cleave/AoE/multi-target hits don't
 * false-flag killaura/reach/autoclick, and (b) arms launch grace before mobility abilities so the resulting
 * leap isn't read as flight. Never grants a player {@code tricore.watchdog.bypass}.
 *
 * <p>It also owns the <em>synthetic-damage guard</em>: while a burst is in progress, {@code RpgDamageListener}
 * must NOT re-normalise those hits (they already carry the ability's exact amount). This mirrors the existing
 * {@code BreakGuard} idiom ("synthetic X in progress → other listeners ignore it").
 *
 * <p>The wrapped {@link WatchdogManager} may be null (very early startup / construction failure); every call
 * degrades to a safe no-op so the RPG layer keeps working with anti-cheat simply not consulted.
 */
public final class WatchdogBridge {

    private final WatchdogManager watchdog; // nullable
    private final Set<UUID> dealingSynthetic = ConcurrentHashMap.newKeySet();
    // The ability id whose synthetic burst is in progress per player (so the damage-indicator renderer can colour
    // synthetic melee/AoE hits by their ability). Set alongside dealingSynthetic; cleared with it.
    private final Map<UUID, String> syntheticAbility = new ConcurrentHashMap<>();

    public WatchdogBridge(WatchdogManager watchdog) {
        this.watchdog = watchdog;
    }

    /** Opens a sanctioned-ability window for {@code millis} (clamped by Watchdog's max) before a synthetic burst. */
    public void openWindow(Player player, long millis) {
        if (watchdog != null && player != null) watchdog.beginAbilityWindow(player, millis);
    }

    /**
     * Closes the sanctioned-ability window immediately — call the instant a synchronous burst returns, so the
     * exemption covers only the burst tick and never leaves a trailing window in which the player's own real
     * (vanilla) attacks would be exempt from reach/killaura/autoclick. The window's own clamp is only a fallback.
     */
    public void closeWindow(Player player) {
        if (watchdog != null && player != null) watchdog.endAbilityWindow(player.getUniqueId());
    }

    /** Arms launch grace before a mobility ability (dash/blink/knockup) so its arc isn't read as flight. */
    public void launchGrace(Player player) {
        if (watchdog != null && player != null) watchdog.launchGrace(player);
    }

    /** Marks the player as currently dealing ability damage (so {@code RpgDamageListener} skips normalisation). */
    public void beginSynthetic(UUID player) {
        beginSynthetic(player, null);
    }

    /** As {@link #beginSynthetic(UUID)}, also recording which ability's burst it is (for indicator colouring). */
    public void beginSynthetic(UUID player, String abilityId) {
        if (player == null) return;
        dealingSynthetic.add(player);
        if (abilityId != null) syntheticAbility.put(player, abilityId);
    }

    public void endSynthetic(UUID player) {
        if (player == null) return;
        dealingSynthetic.remove(player);
        syntheticAbility.remove(player);
    }

    /** True while {@code player} is mid-burst dealing ability damage. */
    public boolean isDealingSynthetic(UUID player) {
        return player != null && dealingSynthetic.contains(player);
    }

    /** The ability id of the in-progress synthetic burst for {@code player}, or null if none/unrecorded. */
    public String currentSyntheticAbility(UUID player) {
        return player == null ? null : syntheticAbility.get(player);
    }
}
