package com.tricore.dungeon;

import com.tricore.dungeon.api.DungeonService;
import com.tricore.dungeon.command.DungeonAdminCommand;
import com.tricore.dungeon.death.DeathCore;
import com.tricore.dungeon.hud.DungeonHud;
import com.tricore.dungeon.mob.DungeonMobManager;
import com.tricore.dungeon.instance.DungeonGeofenceListener;
import com.tricore.dungeon.instance.DungeonLockdownListener;
import com.tricore.dungeon.key.KeyCraftListener;
import com.tricore.dungeon.key.KeyManager;
import com.tricore.dungeon.key.KeyRecipes;
import com.tricore.dungeon.party.DungeonPartyManager;
import com.tricore.dungeon.reward.RewardChestListener;
import com.tricore.dungeon.reward.RewardChestManager;
import com.tricore.dungeon.rng.RngMeterManager;
import com.tricore.dungeon.rng.RngStore;
import com.tricore.dungeon.world.VoidChunkGenerator;
import com.tricore.item.CustomItemRegistry;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The dungeon-engine module's lifecycle owner (roadmap P3), constructed only when {@code modules.dungeon} is on —
 * alongside the item framework + {@link com.tricore.rpg.RpgModule} under the same gate. It bootstraps the dedicated
 * void world (LOCK #1: auto-created on enable via {@link WorldCreator} if it does not exist — never a pre-made
 * checked-in world), builds the {@link DungeonManager} (single ticker + slot pool + {@link DungeonService}),
 * registers the geofence, publishes the service, and reconciles crash orphans on boot. Mirrors
 * {@code MonumentModule}'s enable/reload/disable shape.
 */
public final class DungeonModule {

    private final JavaPlugin plugin;
    private final CustomItemRegistry registry;
    private DungeonManager manager;
    private DungeonPartyManager partyManager;
    private KeyManager keyManager;
    private DungeonLockdownListener lockdown;
    private DeathCore deathCore;
    private DungeonMobManager mobManager;
    private DungeonHud hud;
    private RngStore rngStore;
    private RngMeterManager rngMeter;
    private RewardChestManager rewardChests;
    private DungeonAdminCommand adminCommand;

    public DungeonModule(JavaPlugin plugin, CustomItemRegistry registry) {
        this.plugin = plugin;
        this.registry = registry;
    }

    // ------------------------------------------------------------------ lifecycle

    public void enable() {
        World world = ensureVoidWorld();
        if (world == null) {
            plugin.getLogger().severe("[Dungeon] could not create/find the void dungeon world — engine disabled. "
                    + "Check that dungeon.world does not point at a real world.");
            return;
        }
        manager = new DungeonManager(plugin);
        partyManager = new DungeonPartyManager(plugin);
        keyManager = new KeyManager(registry);
        deathCore = new DeathCore(plugin, manager);
        hud = new DungeonHud();
        rngStore = new RngStore(plugin);
        rngMeter = new RngMeterManager(plugin, registry, rngStore);
        rewardChests = new RewardChestManager(plugin, manager, registry);
        mobManager = new DungeonMobManager(plugin, manager, registry, deathCore, rngMeter, rewardChests);
        manager.setCombat(mobManager, deathCore, hud); // the central ticker drives combat (single-ticker discipline)
        adminCommand = new DungeonAdminCommand(manager, mobManager, rngMeter, this::reload);

        lockdown = new DungeonLockdownListener(plugin, manager, registry.factory().keys());
        var pm = plugin.getServer().getPluginManager();
        pm.registerEvents(new DungeonGeofenceListener(manager), plugin);
        pm.registerEvents(lockdown, plugin);
        pm.registerEvents(deathCore, plugin);   // lethal-hit → downed intercept
        pm.registerEvents(mobManager, plugin);  // mob/boss death + threat
        pm.registerEvents(new RewardChestListener(rewardChests), plugin); // right-click the reward chest → loot GUI
        pm.registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
                partyManager.handleQuit(e.getPlayer()); // party invites/leadership
                manager.handleQuit(e.getPlayer());       // run: clear downed/invuln, drop membership, reap if empty
            }

            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
            public void onJoin(org.bukkit.event.player.PlayerJoinEvent e) {
                manager.handleJoin(e.getPlayer()); // relocate anyone logging into the void world with no live run
                rewardChests.deliverPending(e.getPlayer()); // hand over loot unclaimed while they were offline
            }
        }, plugin);
        pm.registerEvents(new KeyCraftListener(registry.factory()), plugin); // PDC-gate the key recipes
        // Inert loot now renders as real vanilla Materials (owner rule: only Keys/Crowns are textured); guard the
        // interactable ones (edible/placeable/signable) so a boss trophy or material can't be eaten/placed/signed away.
        pm.registerEvents(new com.tricore.item.InertLootGuardListener(registry.factory()), plugin);
        KeyRecipes.register(plugin, registry);                              // craftable keys (key_blank + per-dungeon)
        plugin.getServer().getServicesManager().register(DungeonService.class, manager, plugin, ServicePriority.Normal);

        boolean reconcileOnBoot = plugin.getConfig().getBoolean("dungeon.reconcile-on-boot", true);
        // Start the ticker + purge orphans once the server has fully settled (all worlds loaded), like MonumentModule.
        Bukkit.getScheduler().runTask(plugin, () -> {
            manager.start();
            if (reconcileOnBoot) manager.reconcile();
        });

        plugin.getLogger().info("Dungeon engine module enabled (P3): void world '" + world.getName()
                + "', slot grid ready, DungeonService published.");
    }

    public void reload() {
        if (manager != null) manager.applyConfig();
        if (partyManager != null) partyManager.reload();
        if (lockdown != null) lockdown.reload();
        if (deathCore != null) deathCore.reload();
        if (mobManager != null) mobManager.reloadConfig(); // party-scaling + encounter dials
        if (rngMeter != null) rngMeter.reload();
        KeyRecipes.register(plugin, registry); // re-register (config/lore may have changed)
    }

    public void disable() {
        if (manager != null) manager.shutdown();
        if (partyManager != null) partyManager.shutdown();
        if (rngStore != null) rngStore.saveNow();
        try {
            plugin.getServer().getServicesManager().unregister(DungeonService.class, manager);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ accessors (used by TriCore wiring)

    public DungeonManager manager() {
        return manager;
    }

    public DungeonPartyManager partyManager() {
        return partyManager;
    }

    public KeyManager keyManager() {
        return keyManager;
    }

    public RngMeterManager rngMeter() {
        return rngMeter;
    }

    /** The reward-chest / pending-loot store (used by the player-transfer tool). */
    public RewardChestManager rewardChests() {
        return rewardChests;
    }

    /** The {@code /tricore dungeon …} delegate, or null if the module failed to enable. */
    public DungeonAdminCommand adminCommand() {
        return adminCommand;
    }

    // ------------------------------------------------------------------ void-world bootstrap (LOCK #1)

    /**
     * Create (or fetch) the void dungeon world with dungeon gamerules — the productionised form of the Phase-0
     * spike's {@code ensureVoidWorld}. Refuses to touch a real/default world if {@code dungeon.world} is
     * misconfigured to point at one, so the engine can never air-fill the overworld.
     */
    private World ensureVoidWorld() {
        String name = plugin.getConfig().getString("dungeon.world", "dungeon");
        if (isProtectedWorld(name)) {
            plugin.getLogger().warning("[Dungeon] refusing to use dungeon.world '" + name
                    + "' — it is a real/default world. Point dungeon.world at a dedicated name (default 'dungeon').");
            return null;
        }
        World existing = Bukkit.getWorld(name);
        if (existing != null) return applyGamerules(existing);
        WorldCreator wc = new WorldCreator(name)
                .generator(new VoidChunkGenerator())
                .environment(World.Environment.NORMAL);
        wc.generateStructures(false);
        World w = wc.createWorld();
        if (w != null) {
            applyGamerules(w);
            w.setSpawnLocation(0, 100, 0);
            plugin.getLogger().info("[Dungeon] created void dungeon world '" + name + "'.");
        }
        return w;
    }

    /** Keep-inventory ON, no weather/spawns, fixed day, peaceful-free — the dungeon-world gamerules (roadmap P3). */
    private World applyGamerules(World w) {
        w.setGameRule(GameRule.KEEP_INVENTORY, true);
        w.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        w.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        w.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        w.setGameRule(GameRule.DO_FIRE_TICK, false);
        w.setGameRule(GameRule.MOB_GRIEFING, false);
        w.setTime(6000);
        w.setDifficulty(Difficulty.NORMAL);
        return w;
    }

    /** True if {@code name} is one of the server's default worlds (overworld/nether/end) — never touch those. */
    private static boolean isProtectedWorld(String name) {
        if (name == null || name.isBlank()) return true;
        java.util.List<World> worlds = Bukkit.getWorlds();
        if (worlds.isEmpty()) return false;
        String primary = worlds.get(0).getName();
        return name.equalsIgnoreCase(primary)
                || name.equalsIgnoreCase(primary + "_nether")
                || name.equalsIgnoreCase(primary + "_end");
    }
}
