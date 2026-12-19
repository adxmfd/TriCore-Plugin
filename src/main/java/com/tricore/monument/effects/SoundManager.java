package com.tricore.monument.effects;

import com.tricore.monument.config.MonumentConfig;
import com.tricore.monument.config.SoundSpec;
import org.bukkit.Location;
import org.bukkit.World;

/** Plays the module's configurable sounds at world locations (so nearby players hear activations). */
public final class SoundManager {

    private volatile MonumentConfig config;

    public SoundManager(MonumentConfig config) {
        this.config = config;
    }

    public void applyConfig(MonumentConfig config) {
        this.config = config;
    }

    /** Plays the named configured sound (see {@code sounds:} in monument.yml) at {@code loc}. No-op if silent. */
    public void play(String eventName, Location loc) {
        if (loc == null || loc.getWorld() == null) return;
        play(config.sound(eventName), loc);
    }

    public void play(SoundSpec spec, Location loc) {
        if (spec == null || !spec.isPresent() || loc == null) return;
        World w = loc.getWorld();
        if (w == null) return;
        w.playSound(spec.adventure(), loc.getX(), loc.getY(), loc.getZ());
    }
}
