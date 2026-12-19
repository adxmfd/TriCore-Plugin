package com.tricore.monument.api;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Fired when a relic's server-wide challenge objective is met and its physical relic is awarded (once). This is
 * distinct from {@link MonumentRelicInsertedEvent}, which fires later when a player carries the relic back and
 * inserts it. Listeners can use this to hook further rewards or logging.
 */
public final class ChallengeCompletedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String relicId;
    private final UUID completedBy; // the player who triggered completion, or null (server-wide / console)

    public ChallengeCompletedEvent(String relicId, @Nullable UUID completedBy) {
        this.relicId = relicId;
        this.completedBy = completedBy;
    }

    public String getRelicId() {
        return relicId;
    }

    @Nullable
    public UUID getCompletedBy() {
        return completedBy;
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
