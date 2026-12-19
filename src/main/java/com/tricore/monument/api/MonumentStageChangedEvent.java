package com.tricore.monument.api;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * Fired when the Monument crosses a stage threshold (in either direction — activation raises it, an admin
 * reset can lower it). Stage 0 = dormant … 4 = fully awakened.
 */
public final class MonumentStageChangedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final int oldStage;
    private final int newStage;
    private final int activatedCount;

    public MonumentStageChangedEvent(int oldStage, int newStage, int activatedCount) {
        this.oldStage = oldStage;
        this.newStage = newStage;
        this.activatedCount = activatedCount;
    }

    public int getOldStage() {
        return oldStage;
    }

    public int getNewStage() {
        return newStage;
    }

    public int getActivatedCount() {
        return activatedCount;
    }

    /** True when the stage rose (a milestone was reached) rather than fell (an admin reset). */
    public boolean isAdvancement() {
        return newStage > oldStage;
    }

    @NotNull
    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
