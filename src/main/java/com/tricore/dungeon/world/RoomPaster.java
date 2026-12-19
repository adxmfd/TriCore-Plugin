package com.tricore.dungeon.world;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * The throttled, physics-off region writer for the void {@code dungeon} world ({@code dungeons-design.md} §4 /
 * roadmap P0→P3). It writes a region across ticks under a strict <b>per-tick block budget</b>, using
 * {@code setBlockData(data, false)} (<b>physics off</b>) so no cascade updates fire, after optionally
 * <b>pre-loading</b> the spanned chunks async so a write never stalls on chunk I/O. Timing is recorded so we can
 * confirm no measurable TPS dip.
 *
 * <p>The core is {@link #build(World, Region, BlockPlan, int, boolean, Consumer)}: a {@link BlockPlan} decides the
 * block at each local coordinate (or {@code null} to leave that cell untouched). {@link #fill}/{@link #clear} are
 * thin constant-plan wrappers (the Phase-0 perf-spike API). Greybox room assembly ({@link GreyboxGenerator}) and,
 * later, structure-NBT room paste are just other {@link BlockPlan}s over the same throttle/physics/cleanup path.
 */
public final class RoomPaster {

    private final JavaPlugin plugin;

    /**
     * Per-tick <b>cells-scanned</b> budget as a multiple of the placement budget. A plan may return {@code null} for
     * long contiguous runs (e.g. the void gaps in an authored L-/branch-route's union AABB, where {@code blockAt} is
     * O(rooms) per cell); a placement-only budget would let one tick scan millions of skipped cells before it reaches
     * {@code perTick} placements, spiking the main thread. Capping scanned cells too keeps every tick bounded. Chosen
     * so a dense plan (the greybox path, ~3:1 scanned:placed) always hits the placement cap first → unchanged there.
     */
    private static final int SCAN_BUDGET_MULTIPLIER = 8;

    public RoomPaster(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /** An axis-aligned block region (inclusive bounds) in a named world — the tracked write footprint. */
    public record Region(String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public long volume() {
            return (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        }

        public static Region cube(World world, int ox, int oy, int oz, int size) {
            return new Region(world.getName(), ox, oy, oz, ox + size - 1, oy + size - 1, oz + size - 1);
        }

        /** A box from an origin with independent horizontal ({@code sizeXZ}) and vertical ({@code sizeY}) extents. */
        public static Region box(World world, int ox, int oy, int oz, int sizeXZ, int sizeY) {
            return new Region(world.getName(), ox, oy, oz, ox + sizeXZ - 1, oy + sizeY - 1, oz + sizeXZ - 1);
        }
    }

    /** The measured cost of one write pass. */
    public record Result(long blocks, int ticks, double totalPlaceMs, double maxTickMs) {
        public double avgTickMs() {
            return ticks == 0 ? 0 : totalPlaceMs / ticks;
        }
    }

    /**
     * A cancellation handle for an in-flight {@link #build} — lets the caller abort a paste that is still queued
     * (async chunk preload) or mid-write. Once cancelled, the pending write never starts / stops on its next tick
     * and {@code onDone} is <b>not</b> fired. This is what lets a teardown during {@code CREATING} guarantee no
     * greybox block is written into a region after its slot has been released (the paste-vs-clear race guard).
     */
    public static final class PasteHandle {
        private volatile boolean cancelled;
        private volatile BukkitRunnable task;

        public void cancel() {
            cancelled = true;
            BukkitRunnable t = task;
            if (t != null) {
                try {
                    t.cancel();
                } catch (IllegalStateException ignored) {
                    // never scheduled / already cancelled — nothing to do
                }
            }
        }

        boolean cancelled() {
            return cancelled;
        }

        void bind(BukkitRunnable t) {
            this.task = t;
        }
    }

    /**
     * Decides the block at a local coordinate within the region ({@code 0..dx-1} etc.). Return {@code null} to
     * leave that cell untouched (e.g. the hollow interior of a room, which in the void world is already air).
     */
    @FunctionalInterface
    public interface BlockPlan {
        BlockData blockAt(int lx, int ly, int lz, int dx, int dy, int dz);
    }

    /**
     * Write {@code region} per {@code plan}, physics off, spread across ticks at {@code blocksPerTick}. When
     * {@code preloadChunks} is set the spanned chunks are loaded async first. {@code onDone} fires on the main
     * thread with the timing result (blocks counts only cells the plan actually placed).
     */
    public PasteHandle build(World world, Region region, BlockPlan plan, int blocksPerTick,
                             boolean preloadChunks, Consumer<Result> onDone) {
        PasteHandle handle = new PasteHandle();
        Runnable start = () -> {
            if (handle.cancelled()) return; // aborted while the preload was still in flight — never write
            runBuild(world, region, plan, Math.max(1, blocksPerTick), onDone, handle);
        };
        if (preloadChunks) {
            // whenComplete (not thenRun) fires even on a failed future, so a failed getChunkAtAsync never leaves
            // the write silently stalled with onDone uncalled (setBlockData loads any missing chunk lazily anyway).
            preload(world, region).whenComplete((v, ex) -> Bukkit.getScheduler().runTask(plugin, start));
        } else {
            start.run();
        }
        return handle;
    }

    /** Fill {@code region} solid with {@code material} — the Phase-0 perf-spike path. */
    public void fill(World world, Region region, Material material, int blocksPerTick,
                     boolean preloadChunks, Consumer<Result> onDone) {
        BlockData data = material.createBlockData();
        build(world, region, (lx, ly, lz, dx, dy, dz) -> data, blocksPerTick, preloadChunks, onDone);
    }

    /** Air-fill (clear) a tracked region — the CLEANING step that resets a built area in the void world. */
    public void clear(World world, Region region, int blocksPerTick, boolean preloadChunks, Consumer<Result> onDone) {
        fill(world, region, Material.AIR, blocksPerTick, preloadChunks, onDone);
    }

    /** Async-load every chunk the region spans; the returned future completes once all are loaded. */
    private CompletableFuture<Void> preload(World world, Region region) {
        List<CompletableFuture<Chunk>> futures = new ArrayList<>();
        int minCx = region.minX() >> 4, maxCx = region.maxX() >> 4;
        int minCz = region.minZ() >> 4, maxCz = region.maxZ() >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                futures.add(world.getChunkAtAsync(cx, cz));
            }
        }
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]));
    }

    /** The batched, physics-off placement loop — at most {@code perTick} placed blocks per server tick. */
    private void runBuild(World world, Region region, BlockPlan plan, int perTick, Consumer<Result> onDone,
                          PasteHandle handle) {
        final int dx = region.maxX() - region.minX() + 1;
        final int dy = region.maxY() - region.minY() + 1;
        final int dz = region.maxZ() - region.minZ() + 1;
        final long cells = (long) dx * dy * dz;
        final int scanBudget = perTick * SCAN_BUDGET_MULTIPLIER; // also cap by cells scanned, not just placed

        BukkitRunnable runnable = new BukkitRunnable() {
            long cursor = 0;
            long placed = 0;
            int ticks = 0;
            double totalMs = 0;
            double maxTickMs = 0;

            @Override
            public void run() {
                if (handle.cancelled()) { // torn down mid-paste — stop writing, do not fire onDone
                    cancel();
                    return;
                }
                long tickStart = System.nanoTime();
                int thisTick = 0;
                int scanned = 0;
                // Stop this tick on EITHER budget: perTick blocks placed OR scanBudget cells scanned (the latter
                // bounds work when the plan skips long null runs). cursor advances every iteration, so the next
                // tick resumes exactly where this one stopped and the paste still completes when cursor >= cells.
                while (cursor < cells && thisTick < perTick && scanned < scanBudget) {
                    int lx = (int) (cursor % dx);
                    int ly = (int) ((cursor / dx) % dy);
                    int lz = (int) (cursor / ((long) dx * dy));
                    cursor++;
                    scanned++;
                    BlockData data = plan.blockAt(lx, ly, lz, dx, dy, dz);
                    if (data == null) continue; // leave this cell untouched
                    world.getBlockAt(region.minX() + lx, region.minY() + ly, region.minZ() + lz)
                            .setBlockData(data, false); // physics OFF — no cascade updates
                    placed++;
                    thisTick++;
                }
                double tickMs = (System.nanoTime() - tickStart) / 1_000_000.0;
                totalMs += tickMs;
                if (tickMs > maxTickMs) maxTickMs = tickMs;
                ticks++;

                if (cursor >= cells) {
                    cancel();
                    onDone.accept(new Result(placed, ticks, totalMs, maxTickMs));
                }
            }
        };
        handle.bind(runnable);
        runnable.runTaskTimer(plugin, 1L, 1L);
    }
}
