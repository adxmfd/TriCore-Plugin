package com.tricore.rpg.feedback;

import com.tricore.rpg.hud.RpgActionBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.Locale;

/**
 * The shared ability-feedback service (presentation.md §2): immediate, satisfying activation feedback (sound +
 * particle + action-bar) and clear "cannot use" feedback (on cooldown with remaining time, or denied). Weapon
 * handlers call this via {@code AbilityContext} — they never build feedback themselves, so every ability feels
 * consistent.
 */
public final class CombatFeedback {

    private final RpgActionBar actionBar;

    public CombatFeedback(RpgActionBar actionBar) {
        this.actionBar = actionBar;
    }

    /** Ability fired: gold action-bar label + a fitting sound + a particle burst at the caster. */
    public void activated(Player player, String abilityName, Sound sound, Particle particle) {
        actionBar.flash(player, Component.text("✦ " + abilityName, NamedTextColor.GOLD));
        if (sound != null) player.playSound(player.getLocation(), sound, 0.8f, 1.0f);
        if (particle != null) {
            player.getWorld().spawnParticle(particle, player.getLocation().add(0, 1.0, 0), 12,
                    0.4, 0.6, 0.4, 0.02);
        }
    }

    /** A lightweight sound-only cue (e.g. the shortbow's rapid shot, which fires too often for an action-bar flash). */
    public void cue(Player player, Sound sound, float pitch) {
        if (sound != null) player.playSound(player.getLocation(), sound, 0.8f, pitch);
    }

    /** Ability blocked by its cooldown: red action-bar with the remaining time + a soft denied note. */
    public void onCooldown(Player player, String abilityName, long remainingMillis) {
        double s = Math.max(0, remainingMillis) / 1000.0;
        actionBar.flash(player, Component.text(abilityName + " — " + fmt(s) + "s", NamedTextColor.RED));
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.7f);
    }

    /** Ability did nothing for another reason (no target, PvE-only vs a player): a clear grey note. */
    public void denied(Player player, String message) {
        actionBar.flash(player, Component.text(message, NamedTextColor.GRAY));
    }

    private static String fmt(double s) {
        return s == Math.floor(s) ? Long.toString((long) s) : String.format(Locale.ROOT, "%.1f", s);
    }
}
