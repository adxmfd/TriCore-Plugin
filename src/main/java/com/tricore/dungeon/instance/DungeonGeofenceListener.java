package com.tricore.dungeon.instance;

import com.tricore.dungeon.DungeonManager;
import io.papermc.paper.event.entity.EntityMoveEvent;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;

/**
 * The instance geofence ({@code dungeons-design.md} §4, NatureChallenge pattern): hard-cancels any step that would
 * take a party member — or an instance-tagged mob — out of its arena, so nothing can pearl / clip / wander into a
 * neighbouring slot or out into the void. Players use {@link PlayerMoveEvent}; non-player entities use Paper's
 * {@link EntityMoveEvent}. Both are gated behind a cheap dungeon-world + block-change check so the hot path is
 * skipped for the entire rest of the server.
 */
public final class DungeonGeofenceListener implements Listener {

    private final DungeonManager manager;

    public DungeonGeofenceListener(DungeonManager manager) {
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        Player p = event.getPlayer();
        if (!manager.isDungeonWorld(p.getWorld())) return;
        Location from = event.getFrom(), to = event.getTo();
        if (!changedBlock(from, to)) return;
        DungeonInstance inst = manager.instanceOf(p);
        if (inst == null) return; // in the dungeon world but not bound to a run (e.g. admin spike) — leave alone
        if (!inst.contains(to)) {
            // Reset to the origin block-centre but keep their look direction, so it reads as a solid wall.
            Location safe = from.clone();
            safe.setYaw(to.getYaw());
            safe.setPitch(to.getPitch());
            event.setTo(safe);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityMove(EntityMoveEvent event) {
        if (!event.hasChangedBlock()) return;
        if (!manager.isDungeonWorld(event.getEntity().getWorld())) return;
        DungeonInstance inst = manager.instanceOfEntity(event.getEntity());
        if (inst == null) return; // untagged ambient entity (shouldn't exist here) — leave alone
        if (!inst.contains(event.getTo())) event.setCancelled(true);
    }

    private static boolean changedBlock(Location a, Location b) {
        return a.getBlockX() != b.getBlockX() || a.getBlockY() != b.getBlockY() || a.getBlockZ() != b.getBlockZ();
    }
}
