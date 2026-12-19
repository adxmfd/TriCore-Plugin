package com.tricore.dungeon.api;

import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

/**
 * The public Dungeons API, registered with Bukkit's {@link org.bukkit.plugin.ServicesManager} so other TriCore
 * modules can observe dungeon state without a hard dependency (mirrors {@code MonumentService} /
 * {@code FactionService}):
 *
 * <pre>{@code
 * RegisteredServiceProvider<DungeonService> rsp =
 *         Bukkit.getServicesManager().getRegistration(DungeonService.class);
 * if (rsp != null && rsp.getProvider().isInDungeon(player)) { ... }
 * }</pre>
 *
 * <p>Kept intentionally small; per-phase slices add read hooks (RNG-meter / records) as those systems land (P6).
 * The implementation is {@code DungeonManager}; nothing outside the plugin consumes this, so it may grow.
 */
public interface DungeonService {

    /** True if {@code world} is the dedicated void dungeon world the engine runs instances in. */
    boolean isDungeonWorld(@Nullable World world);

    /** True if {@code player} is currently inside a live dungeon instance (WAITING/ACTIVE/BOSS). */
    boolean isInDungeon(@Nullable Player player);

    /** The dungeon id of the instance {@code player} is in (e.g. {@code "crypt"}), or null if not in a run. */
    @Nullable
    String dungeonIdOf(@Nullable Player player);

    /** The difficulty of the instance {@code player} is in (e.g. {@code "normal"}), or null if not in a run. */
    @Nullable
    String difficultyOf(@Nullable Player player);
}
