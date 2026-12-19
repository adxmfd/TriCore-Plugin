package com.tricore.monument.challenge.types;

import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.challenge.RelicChallenge;
import io.papermc.paper.event.player.PlayerTradeEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityTransformEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * Relic of the Wanderer — earned by the whole server building bonds with villagers: completing trades and curing
 * zombie villagers. Progress is a single pool of "renown" (each trade = 1, each cure = {@code cure-points}); when
 * it reaches {@code renown-target} the relic is awarded (to the last trader, else dropped at the Core). Inserting
 * it grants the Wanderer's Bargain blessing — Hero-of-the-Village trade discounts for everyone — applied by the
 * {@link com.tricore.monument.blessing.BlessingManager}.
 *
 * <p>Internal id stays {@code "combat"} so the relic's existing pedestal, slot and config carry over from the old
 * Champion relic it replaces.
 */
public final class WandererChallenge implements RelicChallenge, Listener {

    public static final String RELIC = "combat";

    private final ChallengeManager cm;
    private boolean registered;

    public WandererChallenge(ChallengeManager cm) {
        this.cm = cm;
    }

    @Override
    public String relicId() {
        return RELIC;
    }

    @Override
    public String displayName() {
        return "The Wanderer";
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

    // ------------------------------------------------------------------ tracking

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrade(PlayerTradeEvent event) {
        if (isObjectiveComplete()) return;
        if (ChallengeManager.ignore(event.getPlayer())) return; // spectators don't earn renown
        add(1, event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCure(EntityTransformEvent event) {
        if (event.getTransformReason() != EntityTransformEvent.TransformReason.CURED) return;
        if (!(event.getEntity() instanceof ZombieVillager)) return;
        if (isObjectiveComplete()) return;
        add(curePoints(), null); // curing has no reliable player attribution — count it, don't credit
    }

    private void add(int points, Player trigger) {
        if (points <= 0) return;
        int now = cm.progress().addInt(RELIC, "renown", points);
        int target = target();
        cm.refreshDisplay(RELIC);
        if (now >= target) cm.onObjectiveComplete(RELIC, trigger);
    }

    // ------------------------------------------------------------------ RelicChallenge

    @Override
    public boolean isObjectiveComplete() {
        return cm.progress().isComplete(RELIC) || cm.progress().getInt(RELIC, "renown", 0) >= target();
    }

    @Override
    public void forceComplete() {
        cm.progress().setInt(RELIC, "renown", target());
        cm.onObjectiveComplete(RELIC, null);
    }

    @Override
    public void reset() {
        // renown wiped by the manager (progress.reset)
    }

    @Override
    public int progressCurrent() {
        return Math.min(target(), cm.progress().getInt(RELIC, "renown", 0));
    }

    @Override
    public int progressTarget() {
        return target();
    }

    @Override
    public List<Component> statusLines(boolean reveal) {
        List<Component> out = new ArrayList<>();
        out.add(cm.mm().deserialize("<gray>" + cm.howTo(RELIC)));
        int cur = cm.progress().getInt(RELIC, "renown", 0);
        out.add(cm.mm().deserialize("<yellow>Renown: <white>" + Math.min(cur, target()) + "</white> <gray>/ <white>" + target()));
        out.add(cm.mm().deserialize("<gray>Villager trade = <white>1</white> renown  ·  cured zombie villager = <white>"
                + curePoints() + "</white> renown."));
        out.add(cm.mm().deserialize(isObjectiveComplete()
                ? "<green>The Wanderer's trust has been earned."
                : "<yellow>Trade with and cure villagers across the server."));
        return out;
    }

    // ------------------------------------------------------------------ config

    private ConfigurationSection cfg() {
        return cm.challengeConfig(RELIC);
    }

    private int target() {
        ConfigurationSection c = cfg();
        return Math.max(1, c == null ? 500 : c.getInt("renown-target", 500));
    }

    private int curePoints() {
        ConfigurationSection c = cfg();
        return Math.max(1, c == null ? 25 : c.getInt("cure-points", 25));
    }
}
