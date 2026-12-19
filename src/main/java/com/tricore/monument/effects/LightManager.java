package com.tricore.monument.effects;

import com.tricore.monument.config.CoreSettings;
import com.tricore.monument.config.LightBlock;
import com.tricore.monument.config.MonumentConfig;
import com.tricore.monument.config.Pedestal;

/**
 * Applies and restores the block/light changes that make an activated pedestal (or Core stage) glow. Purely
 * event-driven — blocks are only touched on activation, reset, or startup reconciliation, never scanned on a
 * timer. The dormant material configured for each block is what a reset restores to (invisible light blocks
 * are simply removed).
 */
public final class LightManager {

    private volatile MonumentConfig config;

    public LightManager(MonumentConfig config) {
        this.config = config;
    }

    public void applyConfig(MonumentConfig config) {
        this.config = config;
    }

    // ------------------------------------------------------------------ pedestals

    public void activate(Pedestal pedestal) {
        if (pedestal == null) return;
        for (LightBlock lb : pedestal.lights()) lb.applyActive();
    }

    public void deactivate(Pedestal pedestal) {
        if (pedestal == null) return;
        for (LightBlock lb : pedestal.lights()) lb.applyDormant();
    }

    // ------------------------------------------------------------------ core stages

    /** Lights up every Core stage block up to and including {@code stage} (1..4). */
    public void applyCoreUpTo(int stage) {
        CoreSettings core = config.core();
        for (int i = 1; i <= stage; i++) {
            CoreSettings.Stage s = core.stage(i);
            if (s == null) continue;
            for (LightBlock lb : s.lights()) lb.applyActive();
        }
    }

    /** Lights up only the blocks introduced at {@code stage} (used when crossing a single threshold). */
    public void applyCoreStage(int stage) {
        CoreSettings.Stage s = config.core().stage(stage);
        if (s == null) return;
        for (LightBlock lb : s.lights()) lb.applyActive();
    }

    /** Restores all Core stage blocks to dormant (used on resetall / dropping below a stage). */
    public void restoreCore() {
        CoreSettings core = config.core();
        for (int i = 1; i <= 4; i++) {
            CoreSettings.Stage s = core.stage(i);
            if (s == null) continue;
            for (LightBlock lb : s.lights()) lb.applyDormant();
        }
    }
}
