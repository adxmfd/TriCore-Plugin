package com.tricore.dungeon.death;

import com.tricore.dungeon.DungeonManager;
import com.tricore.dungeon.instance.DungeonInstance;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.UUID;

/**
 * The dungeon death system ({@code spine.md} §6, Lock #3): shared party lives + downed/revive + keep-inventory,
 * instance-scoped. A would-be-lethal hit is intercepted → the player is <b>downed</b> (rooted, invulnerable, not
 * dead) rather than killed. Downed players recover via three paths — recovery timer, room-clear, or an ally
 * standing by — each consuming one shared life; life exhaustion = OUT; all-down = wipe (checked <b>before</b>
 * auto-revive so a straggler's timer can't save an already-wiped party). Keep-inventory is the dungeon world's
 * gamerule, so nothing drops. The intercept is event-driven; timers/wipe run on the central ticker (no per-player
 * schedulers).
 */
public final class DeathCore implements Listener {

    private final JavaPlugin plugin;
    private final DungeonManager manager;

    private int downedTimerSeconds;
    private int reviveHealthPercent;
    private int reviveInvulnSeconds;
    private boolean roomClearRevive;

    public DeathCore(JavaPlugin plugin, DungeonManager manager) {
        this.plugin = plugin;
        this.manager = manager;
        reload();
    }

    public void reload() {
        var c = plugin.getConfig();
        downedTimerSeconds = Math.max(3, c.getInt("dungeon.death.downed-timer-seconds", 9));
        reviveHealthPercent = Math.max(1, Math.min(100, c.getInt("dungeon.death.revive-health-percent", 50)));
        reviveInvulnSeconds = Math.max(0, c.getInt("dungeon.death.revive-invuln-seconds", 3));
        roomClearRevive = c.getBoolean("dungeon.death.room-clear-revive", true);
    }

    public boolean roomClearRevive() {
        return roomClearRevive;
    }

    // ------------------------------------------------------------------ lethal-hit intercept

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player p)) return;
        DungeonInstance inst = manager.instanceOf(p);
        if (inst == null || !inst.state().isLive()) return;
        if (inst.isDowned(p.getUniqueId()) || inst.isOut(p.getUniqueId())) {
            event.setCancelled(true); // downed/out players take no further damage
            return;
        }
        double remaining = p.getHealth() - event.getFinalDamage();
        if (remaining > 0) return; // survivable hit — let it through
        event.setCancelled(true);  // intercept the fatal blow — down, don't kill
        down(inst, p);
    }

    private void down(DungeonInstance inst, Player p) {
        inst.down(p.getUniqueId(), downedTimerSeconds);
        p.setHealth(Math.min(2.0, maxHealth(p)));
        p.setInvulnerable(true);
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 20 * (downedTimerSeconds + 2), 250, false, false));
        p.addPotionEffect(new PotionEffect(PotionEffectType.MINING_FATIGUE, 20 * (downedTimerSeconds + 2), 250, false, false));
        p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 40, 0, false, false));
        p.sendActionBar(Component.text("✖ DOWNED — hold on for a revive (" + inst.livesRemaining()
                + " lives left)", NamedTextColor.RED));
        broadcast(inst, p.getName() + " is down!", NamedTextColor.RED, p.getUniqueId());
    }

    // ------------------------------------------------------------------ central-ticker duties (call ~1 Hz)

    /** Decrement recovery timers, resolve revives, and fail the run on a full wipe. Call once per second. */
    public void tick(DungeonInstance inst) {
        if (!inst.state().isLive()) return;
        List<Player> live = onlineMembers(inst); // online, not-OUT members
        if (live.isEmpty()) return;

        // Wipe check FIRST: the run fails only when every live member is downed AND no lives remain to auto-revive
        // anyone. While lives remain, the recovery timers below may consume a life to bring someone back up — which
        // is what makes the shared-lives pool + recovery-timer path work for a solo (or last-standing) player, who
        // would otherwise be wiped the instant they go down. (A straggler's timer still can't save a 0-life party.)
        boolean allDown = true;
        for (Player p : live) {
            if (!inst.isDowned(p.getUniqueId())) {
                allDown = false;
                break;
            }
        }
        if (allDown && inst.livesRemaining() <= 0) {
            for (Player p : live) p.sendActionBar(Component.text("✖ WIPE", NamedTextColor.DARK_RED));
            manager.teardown(inst, true);
            return;
        }

        for (UUID id : inst.downedPlayers()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline()) continue;
            Integer left = inst.downedTicks(id);
            if (left == null) continue;
            // An ally within 4 blocks channels the revive twice as fast (the party-revive path).
            int step = hasNearbyReviver(inst, p) ? 2 : 1;
            int now = left - step;
            if (now > 0) {
                inst.setDownedTicks(id, now);
                p.sendActionBar(Component.text("✖ DOWNED — reviving in " + now + "s", NamedTextColor.GOLD));
                continue;
            }
            resolveRevive(inst, p);
        }
    }

    /** Revive every downed player when a room is cleared (each consuming a life while lives remain). */
    public void onRoomCleared(DungeonInstance inst) {
        if (!roomClearRevive) return;
        for (UUID id : inst.downedPlayers()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) resolveRevive(inst, p);
        }
    }

    private void resolveRevive(DungeonInstance inst, Player p) {
        if (inst.livesRemaining() <= 0) {
            inst.setOut(p.getUniqueId());
            clearDownedEffects(p);
            p.setInvulnerable(false);
            p.sendActionBar(Component.text("☠ OUT — no lives remain", NamedTextColor.DARK_RED));
            broadcast(inst, p.getName() + " is OUT (no lives left).", NamedTextColor.DARK_RED, p.getUniqueId());
            return;
        }
        inst.consumeLife();
        inst.reviveFromDowned(p.getUniqueId());
        clearDownedEffects(p);
        double target = maxHealth(p) * (reviveHealthPercent / 100.0);
        p.setHealth(Math.max(1.0, Math.min(maxHealth(p), target)));
        if (reviveInvulnSeconds > 0) {
            p.setInvulnerable(true);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (manager.instanceOf(p) == inst && !inst.isDowned(p.getUniqueId())) p.setInvulnerable(false);
            }, reviveInvulnSeconds * 20L);
        } else {
            p.setInvulnerable(false);
        }
        p.sendActionBar(Component.text("✔ Revived (" + inst.livesRemaining() + " lives left)", NamedTextColor.GREEN));
    }

    /** Clear a player's downed/OUT state + effects (used on sanctioned exit / teardown so nothing leaks). */
    public void clear(Player p) {
        clearDownedEffects(p);
        p.setInvulnerable(false);
    }

    // ------------------------------------------------------------------ helpers

    private boolean hasNearbyReviver(DungeonInstance inst, Player downed) {
        for (Player other : onlineMembers(inst)) {
            if (other.getUniqueId().equals(downed.getUniqueId())) continue;
            if (inst.isDowned(other.getUniqueId())) continue;
            if (other.getWorld().equals(downed.getWorld())
                    && other.getLocation().distanceSquared(downed.getLocation()) <= 16) return true;
        }
        return false;
    }

    private void clearDownedEffects(Player p) {
        p.removePotionEffect(PotionEffectType.SLOWNESS);
        p.removePotionEffect(PotionEffectType.MINING_FATIGUE);
        p.removePotionEffect(PotionEffectType.BLINDNESS);
        // Also strip lingering harmful DoTs so a revived player (health→50%, brief invuln) can't be immediately re-downed
        // by residual damage-over-time once invuln lapses — most importantly WITHER from wither-skeleton mobs/bosses,
        // plus POISON (plague zones) and lingering WEAKNESS/DARKNESS from mob abilities.
        p.removePotionEffect(PotionEffectType.WITHER);
        p.removePotionEffect(PotionEffectType.POISON);
        p.removePotionEffect(PotionEffectType.WEAKNESS);
        p.removePotionEffect(PotionEffectType.DARKNESS);
    }

    private List<Player> onlineMembers(DungeonInstance inst) {
        List<Player> out = new java.util.ArrayList<>();
        for (UUID id : inst.members()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline() && !inst.isOut(id)) out.add(p);
        }
        return out;
    }

    private double maxHealth(Player p) {
        AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
        return a != null ? a.getValue() : 20.0;
    }

    private void broadcast(DungeonInstance inst, String message, NamedTextColor color, UUID except) {
        for (Player p : onlineMembers(inst)) {
            if (!p.getUniqueId().equals(except)) {
                p.sendMessage(Component.text("[Dungeon] ", NamedTextColor.AQUA).append(Component.text(message, color)));
            }
        }
    }
}
