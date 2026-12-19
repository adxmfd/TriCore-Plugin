package com.tricore.monument.api;

import com.tricore.monument.config.Pedestal;
import com.tricore.monument.config.RelicDefinition;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Fired after a relic has been permanently inserted into its pedestal (and state saved). Informational —
 * future modules (quests, finale, rewards) can react to progression here.
 */
public final class MonumentRelicInsertedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;        // who inserted it (null for admin/console activation)
    private final String relicId;
    private final RelicDefinition relic;
    private final Pedestal pedestal;
    private final int newProgress;

    public MonumentRelicInsertedEvent(@Nullable Player player, String relicId, RelicDefinition relic,
                                      Pedestal pedestal, int newProgress) {
        this.player = player;
        this.relicId = relicId;
        this.relic = relic;
        this.pedestal = pedestal;
        this.newProgress = newProgress;
    }

    @Nullable
    public Player getPlayer() {
        return player;
    }

    public String getRelicId() {
        return relicId;
    }

    public RelicDefinition getRelic() {
        return relic;
    }

    public Pedestal getPedestal() {
        return pedestal;
    }

    /** Total activated relics after this insertion. */
    public int getNewProgress() {
        return newProgress;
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
