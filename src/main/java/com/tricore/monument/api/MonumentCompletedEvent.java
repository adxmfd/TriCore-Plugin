package com.tricore.monument.api;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

import java.util.Set;

/**
 * Fired once when the final relic is inserted and the Monument becomes fully awakened. Intended as the hook
 * a future "season finale" module listens for.
 */
public final class MonumentCompletedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final long timestamp;
    private final Set<String> activatedRelics;

    public MonumentCompletedEvent(long timestamp, Set<String> activatedRelics) {
        this.timestamp = timestamp;
        this.activatedRelics = Set.copyOf(activatedRelics);
    }

    /** Epoch millis when completion occurred. */
    public long getTimestamp() {
        return timestamp;
    }

    public Set<String> getActivatedRelics() {
        return activatedRelics;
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
