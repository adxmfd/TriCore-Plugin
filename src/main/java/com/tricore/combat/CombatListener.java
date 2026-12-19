package com.tricore.combat;

import com.tricore.grave.GraveManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Vehicle;
import org.bukkit.inventory.ItemStack;
import org.bukkit.projectiles.ProjectileSource;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Enforces combat tagging: any PvP hit tags both players; while tagged they cannot walk or teleport into a
 * WorldGuard PvP-deny region (a safe zone) or run escape commands, and logging out counts as a death — their gear
 * and XP go into a grave (or drop, if the grave module is off). {@link GraveManager} may be null (module disabled).
 */
public final class CombatListener implements Listener {

    private final org.bukkit.plugin.Plugin plugin;
    private final CombatManager combat;
    private final GraveManager graves; // nullable

    public CombatListener(org.bukkit.plugin.Plugin plugin, CombatManager combat, GraveManager graves) {
        this.plugin = plugin;
        this.combat = combat;
        this.graves = graves;
    }

    // ------------------------------------------------------------------ tagging

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!combat.enabled()) return;
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = resolveAttacker(event);
        if (attacker == null || attacker.getUniqueId().equals(victim.getUniqueId())) return;
        combat.tag(victim);
        combat.tag(attacker);
    }

    private Player resolveAttacker(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player p) return p;
        if (event.getDamager() instanceof Projectile proj) {
            ProjectileSource src = proj.getShooter();
            if (src instanceof Player p) return p;
        }
        return null;
    }

    // ------------------------------------------------------------------ safe-zone containment

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!combat.blockSafezoneEntry()) return;
        Location to = event.getTo();
        Location from = event.getFrom();
        if (to == null) return;
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY()
                && from.getBlockZ() == to.getBlockZ()) return; // only check on a block change
        if (!combat.isTagged(event.getPlayer().getUniqueId())) return;
        if (combat.pvpRegions().isPvpDenied(to) && !combat.pvpRegions().isPvpDenied(from)) {
            event.setCancelled(true); // holds them at `from`
            event.getPlayer().sendActionBar(combat.msg("<red>⚔ You can't enter a safe zone while in combat!"));
        }
    }

    // PlayerMoveEvent does NOT fire while a player rides a vehicle, so a tagged rider could otherwise boat/horse
    // straight into a safe zone. VehicleMoveEvent isn't Cancellable — revert by teleporting the vehicle back (which
    // carries its passengers with it).
    @EventHandler(priority = EventPriority.NORMAL)
    public void onVehicleMove(VehicleMoveEvent event) {
        if (!combat.blockSafezoneEntry()) return;
        Location from = event.getFrom();
        Location to = event.getTo();
        if (to == null) return;
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY()
                && from.getBlockZ() == to.getBlockZ()) return; // only check on a block change
        if (!combat.pvpRegions().isPvpDenied(to) || combat.pvpRegions().isPvpDenied(from)) return;
        Vehicle v = event.getVehicle();
        boolean taggedRider = false;
        for (Entity passenger : v.getPassengers()) {
            if (passenger instanceof Player pl && combat.isTagged(pl.getUniqueId())) {
                taggedRider = true;
                pl.sendActionBar(combat.msg("<red>⚔ You can't enter a safe zone while in combat!"));
            }
        }
        if (taggedRider) v.teleport(from);
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (!combat.blockSafezoneEntry()) return;
        if (!combat.isTagged(event.getPlayer().getUniqueId())) return;
        Location to = event.getTo();
        if (to == null) return;
        if (combat.pvpRegions().isPvpDenied(to) && !combat.pvpRegions().isPvpDenied(event.getFrom())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(combat.msg("<red>⚔ You can't teleport into a safe zone while in combat!"));
        }
    }

    // ------------------------------------------------------------------ escape-command block

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (!combat.enabled()) return;
        if (!combat.isTagged(event.getPlayer().getUniqueId())) return;
        String msg = event.getMessage();
        int space = msg.indexOf(' ');
        String root = (space == -1 ? msg.substring(1) : msg.substring(1, space)).toLowerCase(Locale.ROOT);
        // Resolve the typed label to its canonical command so aliases (e.g. /wild -> rtp, /tpyes -> tpaccept) are
        // caught too — otherwise a tagged player escapes combat by using an alias of a blocked command.
        org.bukkit.command.Command cmd = Bukkit.getServer().getCommandMap().getCommand(root);
        String canonical = (cmd != null) ? cmd.getName().toLowerCase(Locale.ROOT) : root;
        if (combat.isCommandBlocked(root) || combat.isCommandBlocked(canonical)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(combat.msg("<red>⚔ You can't use <white>/" + root
                    + " <red>while in combat!"));
        }
    }

    // ------------------------------------------------------------------ combat-log death

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        if (combat.logDeath() && combat.isTagged(p.getUniqueId())) {
            handleCombatLog(p);
        }
        combat.forgetTag(p.getUniqueId());
    }

    private void handleCombatLog(Player p) {
        Map<Integer, ItemStack> items = snapshot(p); // slot-indexed so a grave restores to exact slots
        int xp = GraveManager.getTotalExperience(p);
        boolean buried = false;
        if (graves != null && graves.enabled()) {
            xp = graves.captureXp(p); // honours graves.xp-percent
            buried = graves.create(p.getUniqueId(), p.getName(), p.getLocation(), items, xp,
                    null, null, "combat log") != null;
        }
        if (!buried) {
            Location loc = p.getLocation();
            if (loc.getWorld() != null) {
                for (ItemStack it : items.values()) {
                    if (it != null && !it.getType().isAir()) loc.getWorld().dropItemNaturally(loc, it);
                }
                if (xp > 0) {
                    ExperienceOrb orb = loc.getWorld().spawn(loc, ExperienceOrb.class);
                    orb.setExperience(xp);
                }
            }
        }
        p.getInventory().clear();
        p.setTotalExperience(0);
        p.setLevel(0);
        p.setExp(0);
        if (combat.broadcast()) {
            Bukkit.broadcast(combat.msg("<red>⚔ <white>" + p.getName()
                    + " <red>logged out in combat and died!"));
        }
        plugin.getLogger().info("[Combat] " + p.getName() + " combat-logged and was killed"
                + (buried ? " (grave created)." : " (items dropped)."));
    }

    private Map<Integer, ItemStack> snapshot(Player p) {
        Map<Integer, ItemStack> out = new LinkedHashMap<>();
        var inv = p.getInventory();
        for (int i = 0; i <= 40; i++) {
            ItemStack it = inv.getItem(i);
            if (it != null && !it.getType().isAir()) out.put(i, it.clone());
        }
        return out;
    }

    // ------------------------------------------------------------------ tag cleanup

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        combat.forgetTag(event.getEntity().getUniqueId());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        combat.forgetTag(event.getPlayer().getUniqueId()); // never rejoin still tagged
    }
}
