package com.tricore.monument.pedestal;

import com.tricore.monument.MonumentManager;
import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.setup.SetupMarkerDisplayManager;
import org.bukkit.Chunk;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;

/**
 * Instantly restores Monument holograms when their chunk loads. Persistent {@code Display} entities are normally
 * restored by the server on chunk load, but a third-party entity-clear plugin (e.g. LagFixer) can delete them
 * while loaded; when a player then walks back into the area, this re-spawns any missing floating relic display
 * and how-to hologram immediately instead of waiting for the slow self-heal pass. Scoped to the loaded chunk, so
 * it's effectively free for the constant churn of chunk loads elsewhere.
 */
public final class MonumentDisplayHealListener implements Listener {

    private final MonumentManager manager;
    private final ChallengeManager challenges;
    private final SetupMarkerDisplayManager setupMarkers;

    public MonumentDisplayHealListener(MonumentManager manager, ChallengeManager challenges,
                                       SetupMarkerDisplayManager setupMarkers) {
        this.manager = manager;
        this.challenges = challenges;
        this.setupMarkers = setupMarkers;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunkLoad(ChunkLoadEvent event) {
        Chunk c = event.getChunk();
        int x = c.getX();
        int z = c.getZ();
        try {
            manager.reconcileChunk(c.getWorld(), x, z);
            challenges.displays().reconcileChunk(c.getWorld(), x, z);
            if (setupMarkers != null) setupMarkers.reconcileChunk(c.getWorld(), x, z);
        } catch (Throwable ignored) {
            // Never let a display hiccup break world/chunk loading.
        }
    }
}
