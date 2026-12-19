package com.tricore.rpg.hud;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/**
 * The centralized action-bar output for the RPG layer (presentation.md §2). Every RPG action-bar message —
 * ability activation, cooldown/denied feedback now, and the persistent Mana/Rage/Focus/Fortify/Divine resource
 * bar in Phase 8 — flows through here rather than each weapon calling {@code sendActionBar} directly, so there is
 * a single place to add priority/coordination later.
 */
public final class RpgActionBar {

    /** Show a transient action-bar message (auto-fades in ~3s, the vanilla action-bar behaviour). */
    public void flash(Player player, Component message) {
        if (player != null && message != null) player.sendActionBar(message);
    }
}
