package com.tricore.dungeon.command;

import com.tricore.TriCore;
import com.tricore.dungeon.world.RoomPaster;
import com.tricore.dungeon.world.VoidChunkGenerator;
import com.tricore.watchdog.WatchdogManager;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PHASE-0 SPIKE — a throwaway, admin-only command that de-risks the two project-killers before any real
 * feature exists ({@code dungeons-design.md} §11 / roadmap Phase 0). It is <b>not</b> part of the shipped
 * dungeon system and will be removed once Phase 3's real engine lands.
 *
 * <ul>
 *   <li>{@code /dungeonspike paste [size]} — auto-create the void {@code dungeon} world (LOCK #1), TP you in,
 *       and paste a solid {@code size³} box (default 32) at the configured per-tick budget, reporting ms/tick
 *       so we can confirm no measurable TPS dip.</li>
 *   <li>{@code /dungeonspike clear} — air-fill (CLEANING) the last pasted region and report its cost.</li>
 *   <li>{@code /dungeonspike aoe [n]} — spawn {@code n} armour stands (default 5), open a sanctioned-ability
 *       window + launch grace, and deal a synthetic multi-target hit to all of them in one tick — the burst
 *       must <b>not</b> flag {@code killaura}/{@code reach}/{@code autoclick} (the seam under test).</li>
 * </ul>
 *
 * Requires {@code tricore.dungeon.admin} (or op). All prototype dials are read from {@code dungeon.*} with
 * hardcoded defaults, so it works even on a config the plugin has never written.
 */
public final class DungeonSpikeCommand implements CommandExecutor, TabCompleter {

    private static final String PERM = "tricore.dungeon.admin";
    private static final String PREFIX = "§b[DungeonSpike] §r";

    private final TriCore plugin;
    private final RoomPaster paster;
    private volatile RoomPaster.Region lastRegion;

    public DungeonSpikeCommand(TriCore plugin) {
        this.plugin = plugin;
        this.paster = new RoomPaster(plugin);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(PREFIX + "§cPlayers only.");
            return true;
        }
        if (!player.hasPermission(PERM) && !player.isOp()) {
            player.sendMessage(PREFIX + "§cNo permission.");
            return true;
        }
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "paste" -> doPaste(player, args);
            case "clear" -> doClear(player);
            case "aoe" -> doAoe(player, args);
            case "tp" -> doTp(player);
            default -> help(player);
        }
        return true;
    }

    // ------------------------------------------------------------------ paste

    private void doPaste(Player player, String[] args) {
        int size = args.length >= 2 ? clamp(parseInt(args[1], 32), 4, 96)
                : plugin.getConfig().getInt("dungeon.paste.spike-size", 32);
        int perTick = plugin.getConfig().getInt("dungeon.paste.blocks-per-tick", 4000);
        boolean preload = plugin.getConfig().getBoolean("dungeon.paste.preload-chunks", true);

        World w = ensureVoidWorld();
        if (w == null) {
            player.sendMessage(PREFIX + "§cFailed to create/find the dungeon world.");
            return;
        }

        // A fixed spike origin away from spawn; box sits at Y 100..100+size.
        int ox = 64, oy = 100, oz = 64;
        RoomPaster.Region region = RoomPaster.Region.cube(w, ox, oy, oz, size);
        lastRegion = region;

        // TP the admin in with flight so they don't fall through the void before/around the paste.
        player.teleport(new Location(w, ox + size / 2.0, oy + size + 3.0, oz - 4.0));
        player.setAllowFlight(true);
        player.setFlying(true);

        long start = System.nanoTime();
        player.sendMessage(PREFIX + "Pasting a " + size + "³ box (" + region.volume() + " blocks) at "
                + perTick + " blocks/tick, preload=" + preload + "…");
        paster.fill(w, region, Material.STONE, perTick, preload, result -> {
            double wallMs = (System.nanoTime() - start) / 1_000_000.0;
            player.sendMessage(PREFIX + "§aPaste done: §f" + result.blocks() + " blocks over "
                    + result.ticks() + " ticks §7(" + fmt(result.ticks() / 20.0) + "s)");
            player.sendMessage(PREFIX + "place time: avg §f" + fmt(result.avgTickMs())
                    + "ms/tick§7, max §f" + fmt(result.maxTickMs()) + "ms§7, wall "
                    + fmt(wallMs) + "ms. Budget guide: keep max/tick well under 50ms (a full tick).");
            player.sendMessage(PREFIX + "§7Use §f/dungeonspike clear§7 to air-fill it back.");
        });
    }

    private void doClear(Player player) {
        RoomPaster.Region region = lastRegion;
        if (region == null) {
            player.sendMessage(PREFIX + "§cNothing pasted yet — run §f/dungeonspike paste§c first.");
            return;
        }
        World w = Bukkit.getWorld(region.world());
        if (w == null) {
            player.sendMessage(PREFIX + "§cThe dungeon world is not loaded.");
            return;
        }
        int perTick = plugin.getConfig().getInt("dungeon.paste.blocks-per-tick", 4000);
        boolean preload = plugin.getConfig().getBoolean("dungeon.paste.preload-chunks", true);
        player.sendMessage(PREFIX + "Air-filling the last region (" + region.volume() + " blocks)…");
        paster.clear(w, region, perTick, preload, result -> {
            lastRegion = null;
            player.sendMessage(PREFIX + "§aCleared: §f" + result.blocks() + " blocks over "
                    + result.ticks() + " ticks§7, max §f" + fmt(result.maxTickMs()) + "ms/tick.");
        });
    }

    // ------------------------------------------------------------------ sanctioned-ability window test

    private void doAoe(Player player, String[] args) {
        int n = args.length >= 2 ? clamp(parseInt(args[1], 5), 1, 20) : 5;
        World w = player.getWorld();
        List<ArmorStand> stands = new ArrayList<>();
        Location base = player.getLocation();
        for (int i = 0; i < n; i++) {
            double angle = (Math.PI * 2 * i) / n;
            Location loc = base.clone().add(Math.cos(angle) * 2.0, 0, Math.sin(angle) * 2.0);
            ArmorStand s = w.spawn(loc, ArmorStand.class, a -> {
                a.setGravity(false);
                a.setInvulnerable(false);
                a.setPersistent(false); // never saved to disk — so a stop/crash within the 3s cleanup can't leak them
                a.setCustomNameVisible(true);
                a.customName(net.kyori.adventure.text.Component.text("spike-target"));
            });
            stands.add(s);
        }

        WatchdogManager wd = plugin.getWatchdogManager();
        boolean sanctioned = wd != null;
        if (sanctioned) {
            wd.beginAbilityWindow(player, 500); // open the window immediately before the synthetic burst
            wd.launchGrace(player);             // and arm launch grace (mobility-ability path)
        }
        // Deal a synthetic multi-target hit to all stands in ONE tick — without the window this trips the
        // kill-aura multi-target check (2 targets in 50ms); with it, handleAttack skips those hits.
        for (ArmorStand s : stands) {
            s.damage(2.0, player);
        }

        player.sendMessage(PREFIX + (sanctioned
                ? "§aHit " + n + " targets in one tick inside a sanctioned-ability window + launch grace."
                : "§eWatchdog manager unavailable — hit " + n + " targets WITHOUT a window (may flag)."));
        player.sendMessage(PREFIX + "§7Check staff alerts / §f/watchdog check " + player.getName()
                + "§7 — expect §fno§7 killaura/reach/autoclick increase.");

        Bukkit.getScheduler().runTaskLater(plugin, () -> stands.forEach(Entity::remove), 60L);
    }

    // ------------------------------------------------------------------ helpers

    private void doTp(Player player) {
        World w = ensureVoidWorld();
        if (w == null) {
            player.sendMessage(PREFIX + "§cFailed to create/find the dungeon world.");
            return;
        }
        player.teleport(new Location(w, 0.5, 100.0, 0.5));
        player.setAllowFlight(true);
        player.setFlying(true);
        player.sendMessage(PREFIX + "§aTeleported to the void dungeon world (flight on).");
    }

    private void help(Player player) {
        player.sendMessage(PREFIX + "§7Phase-0 prototype. Subcommands:");
        player.sendMessage("  §f/dungeonspike paste [size]§7 — paste a size³ box, report ms/tick");
        player.sendMessage("  §f/dungeonspike clear§7 — air-fill the last region");
        player.sendMessage("  §f/dungeonspike aoe [n]§7 — sanctioned multi-target hit (anti-cheat seam)");
        player.sendMessage("  §f/dungeonspike tp§7 — teleport into the void world");
    }

    /** Create (or fetch) the void {@code dungeon} world with dungeon gamerules — the Phase-0 stand-in for the
     *  module's LOCK #1 auto-create-on-enable. */
    private World ensureVoidWorld() {
        String name = plugin.getConfig().getString("dungeon.world", "dungeon");
        // Safety: never paste into a real/default world if dungeon.world is misconfigured to point at one.
        if (isProtectedWorld(name)) {
            plugin.getLogger().warning("[DungeonSpike] refusing to use dungeon.world '" + name
                    + "' — it is a real/default world. Point dungeon.world at a dedicated name (default 'dungeon').");
            return null;
        }
        World existing = Bukkit.getWorld(name);
        if (existing != null) return existing;
        WorldCreator wc = new WorldCreator(name)
                .generator(new VoidChunkGenerator())
                .environment(World.Environment.NORMAL);
        wc.generateStructures(false);
        World w = wc.createWorld();
        if (w != null) {
            w.setGameRule(GameRule.KEEP_INVENTORY, true);
            w.setGameRule(GameRule.DO_MOB_SPAWNING, false);
            w.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
            w.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
            w.setTime(6000);
            w.setDifficulty(Difficulty.NORMAL);
            w.setSpawnLocation(0, 100, 0);
            plugin.getLogger().info("[DungeonSpike] created void dungeon world '" + name + "'.");
        }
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

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static String fmt(double d) {
        return String.format(Locale.ROOT, "%.2f", d);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> out = new ArrayList<>();
            for (String s : new String[]{"paste", "clear", "aoe", "tp"}) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
            }
            return out;
        }
        return List.of();
    }
}
