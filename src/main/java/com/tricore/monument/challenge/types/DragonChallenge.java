package com.tricore.monument.challenge.types;

import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.challenge.RelicChallenge;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Relic of the Dragon — awarded the first time the server legitimately slays the Ender Dragon. The one-time
 * award guard ({@link ChallengeManager}) means re-killing respawned dragons never mints another relic.
 */
public final class DragonChallenge implements RelicChallenge, Listener {

    public static final String RELIC = "dragon";

    private final ChallengeManager cm;
    private boolean registered;

    public DragonChallenge(ChallengeManager cm) {
        this.cm = cm;
    }

    @Override
    public String relicId() {
        return RELIC;
    }

    @Override
    public String displayName() {
        return "Dragon";
    }

    @Override
    public void enable() {
        if (!registered) {
            Bukkit.getPluginManager().registerEvents(this, cm.plugin());
            registered = true;
        }
    }

    @Override
    public void disable() {
        if (registered) {
            HandlerList.unregisterAll(this);
            registered = false;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof EnderDragon)) return;
        Player killer = event.getEntity().getKiller(); // the player credited with the kill (may be null)
        cm.onObjectiveComplete(RELIC, killer); // one-time award; killer receives the relic if present
    }

    @Override
    public boolean isObjectiveComplete() {
        return cm.progress().isComplete(RELIC);
    }

    @Override
    public void forceComplete() {
        cm.onObjectiveComplete(RELIC, null);
    }

    @Override
    public void reset() {
        // progress wiped by the manager
    }

    @Override
    public int progressCurrent() {
        return isObjectiveComplete() ? 1 : 0;
    }

    @Override
    public int progressTarget() {
        return 1;
    }

    @Override
    public List<Component> statusLines(boolean reveal) {
        List<Component> out = new ArrayList<>();
        out.add(cm.mm().deserialize("<gray>" + cm.howTo(RELIC)));
        out.add(cm.mm().deserialize(isObjectiveComplete()
                ? "<green>The Dragon has fallen." : "<yellow>The Ender Dragon still lives."));
        return out;
    }
}
