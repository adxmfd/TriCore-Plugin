package com.tricore.rtp;

import com.tricore.config.Messages;
import com.tricore.teleport.TeleportManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

/**
 * Random-teleport ("/rtp") search. Picks a random column within a configured ring around a centre,
 * loads that chunk <em>asynchronously</em> (so teleporting to far, unloaded terrain never freezes the
 * main thread), then verifies the surface is a safe place to stand — solid ground, no hazards, two
 * blocks of air above — retrying other columns until one qualifies. The actual teleport goes through
 * {@link TeleportManager} so it shares the stand-still warm-up and cooldown.
 */
public final class RtpManager {

    /** Materials we never place a player on/in, even if the column's top block is "solid". */
    private static final Set<Material> UNSAFE = EnumSet.of(
            Material.LAVA, Material.WATER, Material.FIRE, Material.MAGMA_BLOCK,
            Material.CACTUS, Material.BEDROCK, Material.POWDER_SNOW, Material.SWEET_BERRY_BUSH);

    /** Blocks kept clear of the world border so we never land a player right on the edge. */
    private static final double BORDER_MARGIN = 3.0;

    private final JavaPlugin plugin;
    private final TeleportManager teleport;
    private final Messages messages;

    /** Players with an in-flight search, so spamming /rtp can't stack chunk loads. Main-thread only. */
    private final Set<UUID> searching = new HashSet<>();

    private String worldName;
    private int minRadius;
    private int maxRadius;
    private int centerX;
    private int centerZ;
    private int maxAttempts;

    public RtpManager(JavaPlugin plugin, TeleportManager teleport, Messages messages) {
        this.plugin = plugin;
        this.teleport = teleport;
        this.messages = messages;
        reload();
    }

    public void reload() {
        var c = plugin.getConfig();
        worldName = c.getString("rtp.world", "");
        minRadius = Math.max(0, c.getInt("rtp.min-radius", 200));
        maxRadius = Math.max(minRadius + 1, c.getInt("rtp.max-radius", 5000));
        centerX = c.getInt("rtp.center-x", 0);
        centerZ = c.getInt("rtp.center-z", 0);
        maxAttempts = Math.max(1, c.getInt("rtp.max-attempts", 40));
    }

    /** Kicks off a random-teleport search for {@code player}. */
    public void randomTeleport(Player player) {
        UUID id = player.getUniqueId();
        if (searching.contains(id)) {
            messages.send(player, "rtp.searching");
            return;
        }
        World world = resolveWorld(player);
        if (world == null) {
            messages.send(player, "rtp.world-invalid");
            return;
        }
        searching.add(id);
        messages.send(player, "rtp.searching");
        attempt(player, world, maxAttempts);
    }

    private World resolveWorld(Player player) {
        if (worldName != null && !worldName.isBlank()) return Bukkit.getWorld(worldName);
        return player.getWorld();
    }

    /** Tries one random column; on failure recurses (async) until a safe spot is found or attempts run out. */
    private void attempt(Player player, World world, int attemptsLeft) {
        UUID id = player.getUniqueId();
        if (!player.isOnline()) {
            searching.remove(id);
            return;
        }
        if (attemptsLeft <= 0) {
            searching.remove(id);
            messages.send(player, "rtp.failed");
            return;
        }

        int[] column = pickColumn(centerX, centerZ, minRadius, maxRadius, ThreadLocalRandom.current());
        int[] inBounds = clampToBorder(world.getWorldBorder(), column[0], column[1]);
        int x = inBounds[0];
        int z = inBounds[1];

        // Async chunk load, then resume on the main thread to touch blocks / teleport safely.
        world.getChunkAtAsync(x >> 4, z >> 4).thenAccept(chunk ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) {
                        searching.remove(id);
                        return;
                    }
                    Location safe = findSafe(world, x, z, player);
                    if (safe != null) {
                        searching.remove(id);
                        messages.send(player, "rtp.teleporting");
                        teleport.teleport(player, safe);
                    } else {
                        attempt(player, world, attemptsLeft - 1);
                    }
                })
        ).exceptionally(ex -> {
            Bukkit.getScheduler().runTask(plugin, () -> attempt(player, world, attemptsLeft - 1));
            return null;
        });
    }

    /**
     * Picks a random column in the ring {@code [minRadius, maxRadius]} around {@code (centerX, centerZ)}.
     * The radius is sampled area-uniformly ({@code r = sqrt(U*(max^2-min^2)+min^2)}) so landings spread
     * evenly across the ring instead of clustering toward the centre. Pure and deterministic given
     * {@code rnd}, so it can be unit-tested without a live server.
     *
     * @return {@code {x, z}} block coordinates.
     */
    static int[] pickColumn(int centerX, int centerZ, int minRadius, int maxRadius, RandomGenerator rnd) {
        double angle = rnd.nextDouble() * Math.PI * 2;
        double minSq = (double) minRadius * minRadius;
        double maxSq = (double) maxRadius * maxRadius;
        double dist = Math.sqrt(rnd.nextDouble() * (maxSq - minSq) + minSq);
        int x = centerX + (int) Math.round(Math.cos(angle) * dist);
        int z = centerZ + (int) Math.round(Math.sin(angle) * dist);
        return new int[]{x, z};
    }

    /** Clamps a candidate column inside the active world border (minus a margin) so it never lands out of bounds. */
    private static int[] clampToBorder(WorldBorder border, int x, int z) {
        double half = Math.max(0, border.getSize() / 2.0 - BORDER_MARGIN);
        double bx = border.getCenter().getX();
        double bz = border.getCenter().getZ();
        int cx = (int) Math.round(clamp(x, bx - half, bx + half));
        int cz = (int) Math.round(clamp(z, bz - half, bz + half));
        return new int[]{cx, cz};
    }

    private static double clamp(double value, double lo, double hi) {
        return value < lo ? lo : Math.min(value, hi);
    }

    /**
     * @return a safe standing location at the surface of column (x,z), or null if unsuitable: the top
     *         block must be solid and non-hazardous, with two passable, non-liquid blocks above it.
     *         Using the highest block guarantees we land on the surface, never underground.
     */
    private Location findSafe(World world, int x, int z, Player player) {
        int y = world.getHighestBlockYAt(x, z);
        if (y <= world.getMinHeight()) return null; // empty / void column
        Block ground = world.getBlockAt(x, y, z);
        Material type = ground.getType();
        if (!type.isSolid() || UNSAFE.contains(type)) return null;
        Block feet = world.getBlockAt(x, y + 1, z);
        Block head = world.getBlockAt(x, y + 2, z);
        if (!feet.isPassable() || !head.isPassable() || feet.isLiquid() || head.isLiquid()) return null;
        Location current = player.getLocation();
        return new Location(world, x + 0.5, y + 1, z + 0.5, current.getYaw(), current.getPitch());
    }
}
