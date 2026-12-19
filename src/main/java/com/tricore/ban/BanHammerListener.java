package com.tricore.ban;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Date;

/**
 * Bans any player killed by a {@link BanHammer}. When a player dies and their killer is holding a Ban Hammer,
 * we set a custom death message ("{victim} was struck by the <b>Ban Hammer</b> by {killer}"), permanently ban
 * the victim, kick them, and crack a thunderclap for flavour. The trigger is the killer's held item's PDC tag,
 * so only the real Ban Hammer bans — a plain renamed mace does nothing.
 */
public final class BanHammerListener implements Listener {

    private final JavaPlugin plugin;
    private final BanHammer banHammer;

    public BanHammerListener(JavaPlugin plugin) {
        this.plugin = plugin;
        this.banHammer = new BanHammer(plugin);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Player killer = victim.getKiller();
        if (killer == null || killer.equals(victim)) return;
        if (!banHammer.isHammer(killer.getInventory().getItemInMainHand())) return;

        // Death message: "{victim} was struck by the [Ban Hammer] by {killer}".
        Component death = Component.text(victim.getName() + " was struck by the ", NamedTextColor.WHITE)
                .decoration(TextDecoration.ITALIC, false)
                .append(BanHammer.displayName())
                .append(Component.text(" by " + killer.getName(), NamedTextColor.WHITE));
        event.deathMessage(death);

        banVictim(victim, killer.getName());
        playThunder();
    }

    private void banVictim(Player victim, String source) {
        String reason = "Struck by the Ban Hammer.";
        try {
            addNameBan(victim.getName(), reason, source);
        } catch (Throwable t) {
            plugin.getLogger().warning("Ban Hammer could not ban " + victim.getName() + ": " + t);
        }
        Component kick = Component.text("You were struck by the ", NamedTextColor.WHITE)
                .append(BanHammer.displayName())
                .append(Component.text("!", NamedTextColor.WHITE));
        // Kick next tick — kicking mid-death-event is fragile; by then the ban is already recorded.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (victim.isOnline()) victim.kick(kick);
        });
    }

    /** Adds a permanent name ban (appropriate for this offline/Floodgate-auth server where names are stable). */
    @SuppressWarnings("deprecation")
    private void addNameBan(String name, String reason, String source) {
        Bukkit.getBanList(BanList.Type.NAME).addBan(name, reason, (Date) null, source);
    }

    private void playThunder() {
        try {
            Sound sound = Sound.sound(Key.key("entity.lightning_bolt.thunder"), Sound.Source.MASTER, 1f, 1f);
            for (Player p : Bukkit.getOnlinePlayers()) p.playSound(sound);
        } catch (Throwable ignored) {
            // an invalid sound key must never break the ban
        }
    }
}
