package com.tricore.monument.api;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * Fired exactly once when the server reaches 11/12 — every relic except the final one has been inserted — and
 * the twelfth pedestal awakens. The final relic's acquisition (the Season 2 finale) is intentionally left
 * undesigned; this event is the hook a future module will listen on to begin it.
 */
public final class FinalRelicUnlockedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String finalRelicId;

    public FinalRelicUnlockedEvent(String finalRelicId) {
        this.finalRelicId = finalRelicId;
    }

    /** The id of the still-locked final relic (e.g. {@code final}). */
    public String getFinalRelicId() {
        return finalRelicId;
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
