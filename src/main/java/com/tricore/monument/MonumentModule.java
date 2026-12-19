package com.tricore.monument;

import com.tricore.auth.FloodgateHook;
import com.tricore.config.Messages;
import com.tricore.monument.animation.AnimationManager;
import com.tricore.monument.api.MonumentService;
import com.tricore.monument.blessing.BlessingManager;
import com.tricore.monument.boss.BossManager;
import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.challenge.ChallengeProgress;
import com.tricore.monument.command.MonumentCommand;
import com.tricore.monument.command.RelicCommand;
import com.tricore.monument.config.MonumentConfig;
import com.tricore.monument.recipe.RecipeManager;
import com.tricore.monument.display.CoreDisplayManager;
import com.tricore.monument.display.RelicDisplayManager;
import com.tricore.monument.effects.BeaconBeamPackets;
import com.tricore.monument.effects.DebugRenderer;
import com.tricore.monument.effects.LightManager;
import com.tricore.monument.effects.MonumentEffectScheduler;
import com.tricore.monument.effects.ParticleManager;
import com.tricore.monument.effects.SoundManager;
import com.tricore.monument.pedestal.MonumentProtectionListener;
import com.tricore.monument.pedestal.MonumentWorldListener;
import com.tricore.monument.pedestal.PedestalInteractionListener;
import com.tricore.monument.relic.RelicItemFactory;
import com.tricore.monument.setup.MonumentWand;
import com.tricore.monument.setup.OfferingWand;
import com.tricore.monument.setup.OfferingWandListener;
import com.tricore.monument.setup.SanctuaryWand;
import com.tricore.monument.setup.SanctuaryWandListener;
import com.tricore.monument.setup.SetupMarkerDisplayManager;
import com.tricore.monument.setup.UnitySetupListener;
import com.tricore.monument.setup.UnityWand;
import com.tricore.monument.setup.WandListener;
import com.tricore.monument.storage.MonumentDataStore;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;

/**
 * The Monument module's lifecycle owner. Constructed and enabled by {@link com.tricore.TriCore} only when
 * {@code modules.monument} is on, it wires up the relic/pedestal/display/effect/animation subsystems, registers
 * the interaction + protection listeners, exposes {@link MonumentService} through Bukkit's services manager,
 * and plugs into TriCore's reload and shutdown lifecycle — mirroring how the other TriCore managers work.
 *
 * <p>Config lives in {@code plugins/TriCore/monument.yml}; persistent state in
 * {@code plugins/TriCore/data/monument.yml}.
 */
public final class MonumentModule {

    private final JavaPlugin plugin;
    private final Messages messages;
    private final FloodgateHook floodgate; // for Bedrock-aware blessing mirrors (may be null → treated as all-Java)
    private final File configFile;

    private YamlConfiguration rawConfig;
    private volatile MonumentConfig config;

    private MonumentDataStore data;
    private RelicItemFactory factory;
    private LightManager lights;
    private SoundManager sounds;
    private ParticleManager particles;
    private RelicDisplayManager displays;
    private CoreDisplayManager coreDisplay;
    private AnimationManager animation;
    private MonumentManager manager;
    private MonumentEffectScheduler effects;
    private DebugRenderer debug;
    private MonumentProtectionListener protection;
    private MonumentWand wand;
    private UnityWand unityWand;
    private SanctuaryWand sanctuaryWand;
    private OfferingWand offeringWand;
    private SetupMarkerDisplayManager setupMarkers;
    private ChallengeProgress challengeProgress;
    private ChallengeManager challengeManager;
    private BlessingManager blessingManager;
    private BossManager bossManager;
    private RecipeManager recipeManager;

    private MonumentCommand monumentCommand;
    private RelicCommand relicCommand;

    public MonumentModule(JavaPlugin plugin, Messages messages, FloodgateHook floodgate) {
        this.plugin = plugin;
        this.messages = messages;
        this.floodgate = floodgate;
        this.configFile = new File(plugin.getDataFolder(), "monument.yml");
    }

    // ------------------------------------------------------------------ lifecycle

    public void enable() {
        if (!configFile.exists()) plugin.saveResource("monument.yml", false);
        rawConfig = YamlConfiguration.loadConfiguration(configFile);
        config = MonumentConfig.load(rawConfig);

        data = new MonumentDataStore(plugin);
        factory = new RelicItemFactory(plugin, config);
        lights = new LightManager(config);
        sounds = new SoundManager(config);
        particles = new ParticleManager(config);
        displays = new RelicDisplayManager(plugin, config, factory);
        coreDisplay = new CoreDisplayManager(plugin, config);
        animation = new AnimationManager(plugin, config, particles, sounds, displays);
        manager = new MonumentManager(plugin, config, data, factory, lights, displays, coreDisplay, sounds);
        manager.setAnimationManager(animation);
        // Server-wide progression: challenges (earn relics) + blessings (permanent perks while a relic is placed).
        blessingManager = new BlessingManager(plugin, manager, rawConfig, floodgate);
        manager.setBlessingManager(blessingManager);
        challengeProgress = new ChallengeProgress(plugin);
        challengeManager = new ChallengeManager(plugin, manager, challengeProgress, config, rawConfig);
        bossManager = new BossManager(plugin, challengeManager, rawConfig);
        challengeManager.setBossManager(bossManager);
        recipeManager = new RecipeManager(plugin, blessingManager, rawConfig);
        // Any activation change re-evaluates which challenges run and refreshes blessing effects.
        manager.setActivationListener(() -> {
            challengeManager.reevaluate();
            blessingManager.refreshAll();
        });
        BeaconBeamPackets beacon = new BeaconBeamPackets(plugin);
        effects = new MonumentEffectScheduler(plugin, config, manager, particles, displays, coreDisplay, beacon);
        debug = new DebugRenderer(plugin, config);
        protection = new MonumentProtectionListener(plugin, config);
        wand = new MonumentWand(plugin);
        unityWand = new UnityWand(plugin);
        sanctuaryWand = new SanctuaryWand(plugin);
        offeringWand = new OfferingWand(plugin);
        setupMarkers = new SetupMarkerDisplayManager(plugin, this);
        challengeManager.setSetupMarkers(setupMarkers); // live progress on the Sanctuary/Vault holograms

        var pm = plugin.getServer().getPluginManager();
        pm.registerEvents(new PedestalInteractionListener(manager, challengeManager), plugin);
        pm.registerEvents(new com.tricore.monument.pedestal.MonumentDisplayHealListener(manager, challengeManager, setupMarkers), plugin);
        pm.registerEvents(protection, plugin);
        pm.registerEvents(new WandListener(this, wand, messages), plugin);
        pm.registerEvents(new UnitySetupListener(this, unityWand, messages), plugin);
        pm.registerEvents(new SanctuaryWandListener(this, sanctuaryWand, messages), plugin);
        pm.registerEvents(new OfferingWandListener(this, offeringWand, messages), plugin);
        pm.registerEvents(new MonumentWorldListener(this), plugin);
        pm.registerEvents(blessingManager, plugin);
        pm.registerEvents(new com.tricore.monument.blessing.BlessingEffectsListener(plugin, blessingManager), plugin);
        pm.registerEvents(bossManager, plugin);
        pm.registerEvents(recipeManager, plugin);

        plugin.getServer().getServicesManager().register(MonumentService.class, manager, plugin, ServicePriority.Normal);

        monumentCommand = new MonumentCommand(this, manager, messages, wand);
        relicCommand = new RelicCommand(manager, messages);

        // Reconcile once the server has fully settled (all worlds loaded), then start the effects loop, the
        // challenge trackers, and the blessing effects.
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            manager.reconcile();
            effects.start();
            challengeManager.start();
            blessingManager.start();
            recipeManager.registerAll();
            setupMarkers.reconcileAll();
        });

        plugin.getLogger().info("Monument module enabled (" + config.relicCount() + " relics configured).");
    }

    /** Reloads {@code monument.yml} and pushes the fresh snapshot into every subsystem. */
    public void reload() {
        rawConfig = YamlConfiguration.loadConfiguration(configFile);
        config = MonumentConfig.load(rawConfig);
        factory.applyConfig(config);
        lights.applyConfig(config);
        sounds.applyConfig(config);
        particles.applyConfig(config);
        displays.applyConfig(config);
        coreDisplay.applyConfig(config);
        animation.applyConfig(config);
        manager.applyConfig(config);
        effects.applyConfig(config);
        debug.applyConfig(config);
        protection.applyConfig(config);
        blessingManager.applyRaw(rawConfig);
        challengeManager.applyConfig(config);
        challengeManager.applyRaw(rawConfig);
        bossManager.applyRaw(rawConfig);
        recipeManager.applyRaw(rawConfig);
        recipeManager.registerAll();
        animation.clearLocks();
        effects.stop();
        effects.start();
        manager.reconcile();
        challengeManager.displays().setSuppressed(false); // a reload restores how-to holograms a resetall cleared
        challengeManager.reevaluate(); // re-enable/disable challenges + refresh progress holograms
        blessingManager.refreshAll();
        if (setupMarkers != null) setupMarkers.reconcileAll(); // refresh Unity spot / Bond Point / Sanctuary labels
    }

    public void disable() {
        if (effects != null) effects.stop();
        if (bossManager != null) bossManager.stop();
        if (recipeManager != null) recipeManager.unregisterAll();
        if (challengeManager != null) challengeManager.stop();
        if (blessingManager != null) blessingManager.stop();
        if (challengeProgress != null) challengeProgress.save();
        if (debug != null) debug.setEnabled(false);
        if (animation != null) animation.clearLocks();
        if (data != null) data.save();
        try {
            plugin.getServer().getServicesManager().unregister(MonumentService.class, manager);
        } catch (Throwable ignored) {
        }
        // Display entities are persistent and intentionally left in the world across restarts.
    }

    // ------------------------------------------------------------------ used by commands

    /** The mutable in-memory {@code monument.yml} for setup commands to edit. */
    public YamlConfiguration raw() {
        return rawConfig;
    }

    /** The current config snapshot (used by the WorldLoad listener to check for unresolved worlds). */
    public MonumentConfig config() {
        return config;
    }

    /** Persists edits made via {@link #raw()} and reloads the module so they take effect. */
    public void saveConfigChanges() {
        try {
            rawConfig.save(configFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save monument.yml: " + e.getMessage());
        }
        reload();
    }

    public void saveData() {
        if (data != null) data.save();
    }

    /** The persistent Monument relic-activation store (used by the player-transfer tool). */
    public MonumentDataStore dataStore() {
        return data;
    }

    public void setDebug(boolean on) {
        debug.setEnabled(on);
    }

    public AnimationManager animation() {
        return animation;
    }

    public MonumentManager manager() {
        return manager;
    }

    public MonumentCommand monumentCommand() {
        return monumentCommand;
    }

    public RelicCommand relicCommand() {
        return relicCommand;
    }

    public ChallengeManager challengeManager() {
        return challengeManager;
    }

    public BlessingManager blessingManager() {
        return blessingManager;
    }

    public UnityWand unityWand() {
        return unityWand;
    }

    public SanctuaryWand sanctuaryWand() {
        return sanctuaryWand;
    }

    public OfferingWand offeringWand() {
        return offeringWand;
    }

    public SetupMarkerDisplayManager setupMarkers() {
        return setupMarkers;
    }

    public BossManager bossManager() {
        return bossManager;
    }
}
