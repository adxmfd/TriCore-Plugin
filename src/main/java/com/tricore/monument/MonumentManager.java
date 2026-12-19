package com.tricore.monument;

import com.tricore.monument.animation.AnimationManager;
import com.tricore.monument.api.MonumentCompletedEvent;
import com.tricore.monument.api.MonumentRelicInsertedEvent;
import com.tricore.monument.api.MonumentService;
import com.tricore.monument.api.MonumentStageChangedEvent;
import com.tricore.monument.blessing.BlessingManager;
import com.tricore.monument.config.CoreSettings;
import com.tricore.monument.config.MonumentConfig;
import com.tricore.monument.config.Pedestal;
import com.tricore.monument.config.RelicDefinition;
import com.tricore.monument.display.CoreDisplayManager;
import com.tricore.monument.display.RelicDisplayManager;
import com.tricore.monument.effects.LightManager;
import com.tricore.monument.effects.SoundManager;
import com.tricore.monument.relic.RelicItemFactory;
import com.tricore.monument.storage.MonumentDataStore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.Set;

/**
 * The Monument's brain: it owns activation state, computes the Core stage, drives the visual managers, fires
 * the public events, and implements {@link MonumentService}. Everything here runs on the main thread (called
 * from the interaction listener, commands, or the API).
 */
public final class MonumentManager implements MonumentService {

    private final Plugin plugin;
    private final MiniMessage mm = MiniMessage.miniMessage();

    private volatile MonumentConfig config;
    private final MonumentDataStore data;
    private final RelicItemFactory factory;
    private final LightManager lights;
    private final RelicDisplayManager displays;
    private final CoreDisplayManager coreDisplay;
    private final SoundManager sounds;
    private AnimationManager animation; // set after construction (no cycle needed, just ordering)
    private BlessingManager blessingManager; // set after construction
    /** Fired on any activation change (insert/deactivate/resetAll) so challenges + blessings re-evaluate. */
    private Runnable activationListener;

    /** Snapshot of the activated relic ids, kept in sync on every change so the per-tick effect loop and
     *  interaction checks never re-read YAML. Always replaced wholesale (never mutated in place). */
    private volatile Set<String> activatedCache;

    public MonumentManager(Plugin plugin, MonumentConfig config, MonumentDataStore data, RelicItemFactory factory,
                           LightManager lights, RelicDisplayManager displays, CoreDisplayManager coreDisplay,
                           SoundManager sounds) {
        this.plugin = plugin;
        this.config = config;
        this.data = data;
        this.factory = factory;
        this.lights = lights;
        this.displays = displays;
        this.coreDisplay = coreDisplay;
        this.sounds = sounds;
        this.activatedCache = data.activatedRelics();
    }

    private void refreshActivatedCache() {
        activatedCache = data.activatedRelics();
    }

    public void setAnimationManager(AnimationManager animation) {
        this.animation = animation;
    }

    public void setBlessingManager(BlessingManager blessingManager) {
        this.blessingManager = blessingManager;
    }

    /** Registers a callback fired whenever a relic's activation state changes (insert, deactivate, reset). */
    public void setActivationListener(Runnable activationListener) {
        this.activationListener = activationListener;
    }

    private void fireActivationChanged() {
        if (activationListener != null) {
            try {
                activationListener.run();
            } catch (Throwable t) {
                plugin.getLogger().warning("Monument activation listener failed: " + t);
            }
        }
    }

    public void applyConfig(MonumentConfig config) {
        this.config = config;
    }

    public MonumentConfig config() {
        return config;
    }

    // ------------------------------------------------------------------ MonumentService

    @Override
    public boolean isRelicActivated(String relicId) {
        return activatedCache.contains(relicId);
    }

    @Override
    public int getActivatedRelicCount() {
        return activatedCache.size();
    }

    @Override
    public int getCurrentStage() {
        return data.currentStage();
    }

    @Override
    public Set<String> getActivatedRelics() {
        return new java.util.LinkedHashSet<>(activatedCache);
    }

    /** Allocation-free read-only view of the activated ids for the per-tick effect loop. Do not mutate. */
    public Set<String> activatedView() {
        return activatedCache;
    }

    @Override
    public boolean isCompleted() {
        return data.completed();
    }

    @Override
    public boolean hasBlessing(String relicId) {
        if (blessingManager != null) return blessingManager.isActive(relicId);
        return isRelicActivated(relicId); // fallback before the blessing manager is wired
    }

    @Override
    public ItemStack createRelic(String relicId) {
        return factory.createRelic(relicId);
    }

    @Override
    public boolean isRelic(ItemStack item) {
        return factory.isRelic(item);
    }

    @Override
    public String getRelicId(ItemStack item) {
        return factory.getRelicId(item);
    }

    @Override
    public Set<String> getRelicIds() {
        return config.relics().keySet();
    }

    @Override
    public boolean activateRelic(String relicId, Player source) {
        if (config.relic(relicId) == null) return false;
        if (data.isActivated(relicId)) return false;
        activate(relicId, source, true);
        return true;
    }

    // ------------------------------------------------------------------ player insertion

    /** @return the pedestal whose interaction region contains {@code loc}, or null if none. */
    public Pedestal pedestalAt(Location loc) {
        if (loc == null) return null;
        for (Pedestal p : config.pedestals().values()) {
            if (p.region() != null && p.region().contains(loc)) return p;
        }
        return null;
    }

    /** Shows a transient setup hologram over the relic's pedestal block (skipped if it's already placed). */
    public void showRelicPreview(String relicId) {
        if (isRelicActivated(relicId)) return;
        displays.showPreview(relicId);
    }

    /** Clears all setup preview displays. */
    public void clearPreviews() {
        displays.clearAllPreviews();
    }

    /** True if the pedestal is mid-animation and shouldn't accept another interaction right now. */
    public boolean isBusy(String relicId) {
        return animation != null && animation.isLocked(relicId);
    }

    /**
     * Attempts to insert the relic the player is holding into {@code pedestal}. Returns an outcome the
     * listener turns into feedback. Consumes exactly one relic on success.
     */
    public InsertResult tryInsert(Player player, Pedestal pedestal) {
        String relicId = pedestal.relicId();
        ItemStack hand = player.getInventory().getItemInMainHand();
        String held = factory.getRelicId(hand);
        if (held == null) return InsertResult.NOT_A_RELIC;         // not holding a relic at all
        if (!held.equals(relicId)) return InsertResult.WRONG_PEDESTAL;
        if (!pedestal.isSetUp()) return InsertResult.NOT_SET_UP;
        if (data.isActivated(relicId)) return InsertResult.ALREADY_PLACED;
        if (isBusy(relicId)) return InsertResult.BUSY;

        // Consume exactly one relic (write the stack back explicitly — don't rely on getItemInMainHand()
        // returning a live reference).
        int amount = hand.getAmount();
        if (amount <= 1) {
            player.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(amount - 1);
            player.getInventory().setItemInMainHand(hand);
        }

        activate(relicId, player, true);
        return InsertResult.SUCCESS;
    }

    public enum InsertResult { SUCCESS, NOT_A_RELIC, WRONG_PEDESTAL, ALREADY_PLACED, NOT_SET_UP, BUSY }

    // ------------------------------------------------------------------ core activation path

    /** The shared activation routine for both player insertion and admin/API activation. */
    private void activate(String relicId, Player source, boolean cinematic) {
        RelicDefinition def = config.relic(relicId);
        Pedestal pedestal = config.pedestal(relicId);

        // Persist immediately — losing "a relic was placed" to a crash would be a serious regression.
        data.setActivated(relicId, source == null ? null : source.getUniqueId(), System.currentTimeMillis());
        refreshActivatedCache();

        // Physical state: lights on now. The floating display appears at the cinematic's reveal beat (so the
        // relic doesn't pop in before the "appears" moment); if there's no cinematic, spawn it immediately.
        if (pedestal != null) lights.activate(pedestal);
        boolean cinematicPlayed = cinematic && animation != null && pedestal != null;
        if (!cinematicPlayed) displays.ensureDisplay(relicId, true);

        int progress = getActivatedRelicCount();

        // Fire the public event before visuals so listeners see the fresh state.
        Bukkit.getPluginManager().callEvent(
                new MonumentRelicInsertedEvent(source, relicId, def, pedestal, progress));

        broadcastPlacement(def, source, progress);

        if (cinematicPlayed) {
            animation.playInsertion(pedestal, def);
        }

        recalcStage(true);
        fireActivationChanged();
    }

    // ------------------------------------------------------------------ admin operations

    /** Admin: undo a single relic's activation (removes its display, dims its lights). */
    public boolean deactivate(String relicId) {
        if (!data.isActivated(relicId)) return false;
        data.clear(relicId);
        refreshActivatedCache();
        Pedestal pedestal = config.pedestal(relicId);
        if (pedestal != null) lights.deactivate(pedestal);
        displays.removeDisplay(relicId);
        recalcStage(false);
        fireActivationChanged();
        return true;
    }

    /** Admin: full reset — clears all relics, displays, lights and Core stage. */
    public void resetAll() {
        displays.clearAllPreviews();
        for (String relicId : getActivatedRelics()) {
            Pedestal pedestal = config.pedestal(relicId);
            if (pedestal != null) lights.deactivate(pedestal);
            displays.removeDisplay(relicId);
        }
        int old = data.currentStage();
        data.clearAll();
        refreshActivatedCache();
        lights.restoreCore();
        coreDisplay.remove();
        if (old != 0) {
            Bukkit.getPluginManager().callEvent(new MonumentStageChangedEvent(old, 0, 0));
        }
        fireActivationChanged();
    }

    /** Admin/debug: force the Core to a stage's visuals without changing relic activation. */
    public void forceStage(int stage) {
        int s = Math.max(0, Math.min(4, stage));
        int old = data.currentStage();
        data.setCurrentStage(s);
        lights.restoreCore();
        lights.applyCoreUpTo(s);
        coreDisplay.reconcile(s);
        // Note: this is a visual/debug override — it does NOT mark the Monument completed, so the genuine
        // 12/12 finale still fires on real activation (recalcStage fires completion when not yet completed).
        if (old != s) {
            Bukkit.getPluginManager().callEvent(new MonumentStageChangedEvent(old, s, getActivatedRelicCount()));
        }
    }

    // ------------------------------------------------------------------ stage recomputation

    /**
     * Recomputes the Core stage from the activated count and applies the difference. When {@code announce}
     * is true (a live change), milestone sounds/announcements and — at 12/12 — the completion cinematic fire.
     */
    private void recalcStage(boolean announce) {
        int count = getActivatedRelicCount();
        int newStage = MonumentStage.stageFor(count, config.thresholds);
        int oldStage = data.currentStage();

        if (newStage != oldStage) {
            data.setCurrentStage(newStage);
            // Reapply Core lights from scratch so both raising and lowering the stage are correct.
            lights.restoreCore();
            lights.applyCoreUpTo(newStage);
            coreDisplay.reconcile(newStage);
            if (announce && newStage > oldStage) {
                for (int i = oldStage + 1; i <= newStage; i++) announceStage(i);
            } else if (newStage < oldStage && newStage < 4) {
                data.setCompleted(false);
            }
            Bukkit.getPluginManager().callEvent(new MonumentStageChangedEvent(oldStage, newStage, count));
        } else {
            coreDisplay.reconcile(newStage);
        }

        // Completion is driven by reaching stage 4 while not yet completed — regardless of whether the stage
        // number changed this call, so a forced/pre-set stage 4 can't swallow the genuine 12/12 finale.
        if (announce && newStage >= 4 && !data.completed()) {
            data.setCompleted(true);
            Bukkit.getPluginManager().callEvent(
                    new MonumentCompletedEvent(System.currentTimeMillis(), getActivatedRelics()));
            if (animation != null) animation.playCompletion(getActivatedRelics());
        }
    }

    private void announceStage(int stage) {
        CoreSettings.Stage s = config.core().stage(stage);
        Location coreLoc = config.core().location();
        if (s != null && s.announce() != null && !s.announce().isBlank()) {
            Bukkit.broadcast(mm.deserialize(s.announce(),
                    Placeholder.unparsed("stage", String.valueOf(stage)),
                    Placeholder.unparsed("count", String.valueOf(getActivatedRelicCount())),
                    Placeholder.unparsed("total", String.valueOf(config.relicCount()))));
        }
        if (coreLoc != null) {
            if (s != null && s.sound().isPresent()) sounds.play(s.sound(), coreLoc);
            else sounds.play("stage-up", coreLoc);
        }
        if (animation != null) animation.playCoreStagePulse(stage);
    }

    // ------------------------------------------------------------------ broadcast

    private void broadcastPlacement(RelicDefinition def, Player source, int progress) {
        String rawName = def != null ? def.nameMini() : "a relic";
        Component relicName = mm.deserialize(rawName);
        String who = source != null ? source.getName() : "The server";
        TagResolver[] ph = {
                Placeholder.unparsed("player", who),
                Placeholder.component("relic", relicName),
                Placeholder.unparsed("count", String.valueOf(progress)),
                Placeholder.unparsed("total", String.valueOf(config.relicCount())),
        };
        Bukkit.broadcast(mm.deserialize(config.msgBroadcast, ph));
    }

    // ------------------------------------------------------------------ startup reconciliation

    /**
     * Brings the world in line with saved state on enable/reload: one display per activated relic, pedestal
     * and Core lights restored, and the stored stage reconciled to the current thresholds. No sounds,
     * announcements or cinematics — this is a silent catch-up.
     */
    public void reconcile() {
        refreshActivatedCache();
        Set<String> activated = getActivatedRelics();
        displays.reconcile(activated);
        for (String relicId : activated) {
            Pedestal pedestal = config.pedestal(relicId);
            if (pedestal != null) lights.activate(pedestal);
        }
        int stage = MonumentStage.stageFor(activated.size(), config.thresholds);
        if (stage != data.currentStage()) data.setCurrentStage(stage);
        data.setCompleted(stage >= 4); // keep the completed flag consistent with the reconciled stage
        lights.restoreCore();
        lights.applyCoreUpTo(stage);
        coreDisplay.reconcile(stage);
    }

    /**
     * Cheap periodic self-heal for the floating relic displays: respawns any that a third-party entity-clear
     * plugin removed, touching only already-loaded chunks (never force-loads). Called from the challenge heal loop.
     */
    public void healDisplays() {
        displays.heal(getActivatedRelics());
    }

    /** Instantly recovers the floating relic display for any activated relic in the just-loaded chunk. */
    public void reconcileChunk(org.bukkit.World world, int chunkX, int chunkZ) {
        displays.reconcileChunk(getActivatedRelics(), world, chunkX, chunkZ);
    }
}
