package com.tricore.dungeon.instance;

import com.tricore.dungeon.DungeonManager;
import com.tricore.item.ItemKeys;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The anti-escape layer for players inside a run ({@code dungeons-design.md} P4): blocks escape commands (home /
 * warp / tpa / rtp / spawn / back …, resolving aliases through the CommandMap so {@code /wild} can't sneak past),
 * cancels non-sanctioned teleports out of the arena (ender pearl / chorus / command-tp — the manager's own PLUGIN
 * teleports for spawn-in and eviction are allowed), and strips {@code DUNGEON_BOUND} items when a player leaves the
 * dungeon world (no smuggling run-bound loot out). Staff with {@code tricore.dungeon.bypass} are exempt.
 */
public final class DungeonLockdownListener implements Listener {

    private static final List<String> DEFAULT_ESCAPES = List.of(
            "home", "homes", "sethome", "warp", "warps", "spawn", "hub", "lobby", "world",
            "tpa", "tpahere", "tpaccept", "tpyes", "tpno", "tpdeny", "tpcancel",
            "back", "rtp", "wild", "tp", "tphere", "teleport", "top");
    private static final String BYPASS = "tricore.dungeon.bypass";

    private final JavaPlugin plugin;
    private final DungeonManager manager;
    private final ItemKeys keys;
    private Set<String> escapes;

    public DungeonLockdownListener(JavaPlugin plugin, DungeonManager manager, ItemKeys keys) {
        this.plugin = plugin;
        this.manager = manager;
        this.keys = keys;
        reload();
    }

    public void reload() {
        List<String> list = plugin.getConfig().getStringList("dungeon.lockdown.escape-commands");
        Set<String> s = new HashSet<>();
        for (String c : (list == null || list.isEmpty()) ? DEFAULT_ESCAPES : list) s.add(c.toLowerCase(Locale.ROOT));
        this.escapes = s;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player p = event.getPlayer();
        if (p.hasPermission(BYPASS)) return;
        // Confined = physically in the dungeon world AND bound to a run — matches the geofence exactly, so the
        // escape-command block stays active through the post-boss COMPLETED claim window (not just while isLive()).
        if (!manager.isDungeonWorld(p.getWorld()) || manager.instanceOf(p) == null) return;
        String msg = event.getMessage();
        int space = msg.indexOf(' ');
        String root = (space == -1 ? msg.substring(1) : msg.substring(1, space)).toLowerCase(Locale.ROOT);
        // Resolve aliases to the canonical command name so /wild → rtp, /dg → dungeon are seen for what they are.
        org.bukkit.command.Command cmd = Bukkit.getServer().getCommandMap().getCommand(root);
        String canonical = cmd != null ? cmd.getName().toLowerCase(Locale.ROOT) : root;
        // Sanctioned exits + party management always allowed.
        if (canonical.equals("dungeon") || canonical.equals("dparty")) return;
        if (escapes.contains(root) || escapes.contains(canonical)) {
            event.setCancelled(true);
            p.sendMessage("§c[Dungeon] You can't use §f/" + root + "§c inside a dungeon. Use §f/dungeon leave§c to exit.");
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        Player p = event.getPlayer();
        if (p.hasPermission(BYPASS)) return;
        // Exempt ONLY the engine's own teleports (spawn-in / eviction / leave / relocate), not every PLUGIN-cause
        // teleport — a blanket PLUGIN exemption let any menu-GUI warp or teleport plugin smuggle a player out of a
        // live run (the geofence never fires for teleports). Now any teleport whose destination is outside the arena
        // is cancelled for a live-run member, whatever its cause.
        if (manager.isManagedTeleport(p.getUniqueId())) return;
        if (!manager.isDungeonWorld(p.getWorld())) return; // only contain teleports FROM inside the dungeon world
        // Confine while bound to a run, through the COMPLETED claim window too (consistent with the geofence).
        DungeonInstance inst = manager.instanceOf(p);
        if (inst == null) return;
        if (event.getTo() != null && !inst.contains(event.getTo())) {
            event.setCancelled(true);
            p.sendMessage("§c[Dungeon] You can't teleport out of the dungeon. Use §f/dungeon leave§c.");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        if (!manager.isDungeonWorld(event.getFrom())) return;
        Player p = event.getPlayer();
        if (manager.isDungeonWorld(p.getWorld())) return; // moved within the dungeon world
        stripDungeonBound(p);
    }

    /** Remove any run-bound (DUNGEON_BOUND) items so they can never be carried out of a run. */
    private void stripDungeonBound(Player p) {
        ItemStack[] contents = p.getInventory().getContents();
        boolean removed = false;
        for (int i = 0; i < contents.length; i++) {
            ItemStack s = contents[i];
            if (s == null || s.getType().isAir() || !s.hasItemMeta()) continue;
            if (s.getItemMeta().getPersistentDataContainer().has(keys.dungeonBound, PersistentDataType.BYTE)) {
                p.getInventory().setItem(i, null);
                removed = true;
            }
        }
        if (removed) p.sendMessage("§c[Dungeon] Dungeon-bound items stayed behind in the run.");
    }
}
