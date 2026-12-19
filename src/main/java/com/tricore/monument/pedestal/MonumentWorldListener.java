package com.tricore.monument.pedestal;

import com.tricore.monument.MonumentModule;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;

/**
 * Recovers Monument geometry when its world loads <em>after</em> TriCore enabled. Locations are resolved to a
 * {@link org.bukkit.World} at parse time; if the world (e.g. one created by another plugin's onEnable) isn't
 * loaded yet, those Locations parse as null. When such a world finally loads, we re-parse so displays, the
 * Core and energy paths appear correctly instead of staying silently unset.
 */
public final class MonumentWorldListener implements Listener {

    private final MonumentModule module;

    public MonumentWorldListener(MonumentModule module) {
        this.module = module;
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        if (module.config().unresolvedWorlds().contains(event.getWorld().getName())) {
            module.reload();
        }
    }
}
