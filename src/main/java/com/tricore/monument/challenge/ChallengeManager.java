package com.tricore.monument.challenge;

import com.tricore.monument.MonumentManager;
import com.tricore.monument.api.ChallengeCompletedEvent;
import com.tricore.monument.api.FinalRelicUnlockedEvent;
import com.tricore.monument.challenge.types.AncientChallenge;
import com.tricore.monument.challenge.types.DragonChallenge;
import com.tricore.monument.challenge.types.ExplorationChallenge;
import com.tricore.monument.challenge.types.FortuneChallenge;
import com.tricore.monument.challenge.types.NatureChallenge;
import com.tricore.monument.challenge.types.NetherChallenge;
import com.tricore.monument.challenge.types.OceanChallenge;
import com.tricore.monument.challenge.types.DepthsChallenge;
import com.tricore.monument.challenge.types.TrialChallenge;
import com.tricore.monument.challenge.types.WandererChallenge;
import com.tricore.monument.challenge.types.UnityChallenge;
import com.tricore.monument.config.MonumentConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The hub of the Monument's server-wide progression system. It owns every {@link RelicChallenge}, gates them on
 * configurable prerequisites, awards the physical relic exactly once when a challenge's objective is met,
 * announces milestones, drives the persistent progress {@link ChallengeProgressDisplayManager holograms}, and
 * fires the {@link ChallengeCompletedEvent} / {@link FinalRelicUnlockedEvent} API hooks. Challenges only track
 * their objective and call {@link #onObjectiveComplete}; everything shared lives here.
 *
 * <p>All balance (targets, prerequisites, blessing values, how-to text, announcements) is read from
 * {@code monument.yml → challenges.*} with safe defaults, so the Java provides mechanics and YAML provides
 * balance.
 */
public final class ChallengeManager {

    /** Short per-relic "how to obtain" summaries (overridable via {@code challenges.<id>.how-to}). */
    private static final Map<String, String> DEFAULT_HOW_TO = Map.ofEntries(
            Map.entry("exploration", "Discover the required biomes across the world."),
            Map.entry("dragon", "Defeat the Ender Dragon."),
            Map.entry("nether", "Complete the Infernal Gauntlet: Fortress, Bastion, then The Infernal."),
            Map.entry("ocean", "Slay 3 Elder Guardians for a Heart of the Tides, then use it in water to defeat the Drowned Admiral."),
            Map.entry("depths", "Conquer the Deep Dark and survive its Warden."),
            Map.entry("fortune", "Complete the Great Offering at the Vault."),
            Map.entry("unity", "Unite enough players' Unity Fragments."),
            Map.entry("combat", "Earn the Wanderer's trust: trade with villagers and cure zombie villagers across the server."),
            Map.entry("ancient", "Recover the Lost Artifacts from the world's structures."),
            Map.entry("nature", "Fill the Sanctuary with living creatures."),
            Map.entry("trial", "Survive the Final Trial gauntlet."),
            Map.entry("final", "???"));

    private final JavaPlugin plugin;
    private final MonumentManager monument;
    private final ChallengeProgress progress;
    private final ChallengeProgressDisplayManager displays;
    private final MiniMessage mm = MiniMessage.miniMessage();

    private volatile MonumentConfig config;
    private volatile ConfigurationSection challenges; // monument.yml → "challenges" section (nullable → defaults)
    private com.tricore.monument.boss.BossManager bossManager; // set after construction (bosses need cm)
    private com.tricore.monument.setup.SetupMarkerDisplayManager setupMarkers; // set after construction

    private final Map<String, RelicChallenge> registry = new LinkedHashMap<>();
    private final Set<String> running = new java.util.HashSet<>();
    private BukkitTask healTask; // periodically re-reconciles displays so holograms never stay gone

    public ChallengeManager(JavaPlugin plugin, MonumentManager monument, ChallengeProgress progress,
                            MonumentConfig config, FileConfiguration raw) {
        this.plugin = plugin;
        this.monument = monument;
        this.progress = progress;
        this.config = config;
        this.displays = new ChallengeProgressDisplayManager(plugin, this);
        applyRaw(raw);

        // Built-in challenges. Others are added in later slices; relics without a challenge still show status.
        register(new ExplorationChallenge(this));
        register(new DragonChallenge(this));
        register(new FortuneChallenge(this));
        register(new UnityChallenge(this));
        register(new NatureChallenge(this));
        register(new AncientChallenge(this));
        register(new NetherChallenge(this));
        register(new OceanChallenge(this));
        register(new DepthsChallenge(this));
        register(new TrialChallenge(this));
        register(new WandererChallenge(this));
    }

    private void register(RelicChallenge c) {
        registry.put(c.relicId(), c);
    }

    public void applyConfig(MonumentConfig config) {
        this.config = config;
    }

    public void applyRaw(FileConfiguration raw) {
        this.challenges = raw != null ? raw.getConfigurationSection("challenges") : null;
    }

    // ------------------------------------------------------------------ lifecycle

    public void start() {
        displays.setSuppressed(false); // fresh boot always shows the how-to holograms
        displays.reconcileAll();
        reevaluate();
        // Self-heal: some servers see Display entities vanish (chunk churn, third-party entity-clear plugins like
        // LagFixer). Re-reconcile on a brisk cadence so BOTH the how-to holograms and the floating relic items
        // always come back quickly. Only touches already-loaded chunks, so it's cheap.
        if (healTask == null) {
            healTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
                displays.reconcileAll();
                monument.healDisplays();
            }, 200L, 200L);
        }
    }

    public void stop() {
        if (healTask != null) {
            healTask.cancel();
            healTask = null;
        }
        for (String id : new ArrayList<>(running)) {
            RelicChallenge c = registry.get(id);
            if (c != null) c.disable();
        }
        running.clear();
    }

    /**
     * Enables every challenge that is now workable (config-enabled, prerequisites met, relic not yet awarded or
     * inserted) and disables any that no longer is. Also refreshes displays and checks the 11/12 final unlock.
     * Call after any activation change.
     */
    public void reevaluate() {
        for (RelicChallenge c : registry.values()) {
            String id = c.relicId();
            boolean workable = isChallengeEnabled(id) && prerequisitesMet(id)
                    && !progress.isAwarded(id) && !monument.isRelicActivated(id);
            // Some challenges keep running after their relic is won (Nature keeps its Sanctuary animals contained):
            // stay enabled while config-enabled even once awarded/inserted. disable() still fires on stop()/reset().
            boolean keepAfterAward = isChallengeEnabled(id) && c.runsAfterAward();
            if (workable || keepAfterAward) {
                if (running.add(id)) c.enable();
            } else if (running.remove(id)) {
                c.disable();
            }
        }
        checkFinalUnlock();
        displays.reconcileAll();
    }

    // ------------------------------------------------------------------ completion + award

    /** Called by a challenge when the server meets its objective. Idempotent: awards the relic exactly once. */
    public void onObjectiveComplete(String relicId, Player trigger) {
        if (progress.isAwarded(relicId)) return;
        if (!progress.isComplete(relicId)) {
            progress.setComplete(relicId, trigger != null ? trigger.getUniqueId() : null, System.currentTimeMillis());
        }
        awardRelic(relicId, trigger);
    }

    private void awardRelic(String relicId, Player to) {
        if (progress.isAwarded(relicId)) return;
        progress.setAwarded(relicId, true);
        setSummonItemOut(relicId, false); // relic won — drop any lingering summon-item lock
        RelicChallenge c = registry.get(relicId);
        if (c == null || !c.runsAfterAward()) {
            // Normal case: the challenge is done, so stop it. (Nature & other post-award upkeep challenges stay in
            // `running` and keep going — their internal scan self-stops on completion; see sample().)
            if (running.remove(relicId) && c != null) c.disable();
        }
        ItemStack relic = monument.createRelic(relicId);
        if (relic != null) deliver(relic, to, relicId);
        announceCompletion(relicId);
        Bukkit.getPluginManager().callEvent(
                new ChallengeCompletedEvent(relicId, to != null ? to.getUniqueId() : null));
        displays.reconcileAll();
    }

    private void deliver(ItemStack relic, Player to, String relicId) {
        if (to != null && to.isOnline()) {
            to.getInventory().addItem(relic).values()
                    .forEach(rest -> to.getWorld().dropItemNaturally(to.getLocation(), rest));
            return;
        }
        Location core = config.core().location();
        if (core != null && core.getWorld() != null) {
            core.getWorld().dropItemNaturally(core.clone().add(0, 1, 0), relic);
        } else {
            plugin.getLogger().warning("Monument: challenge '" + relicId
                    + "' completed but there is no delivery target or Core location — relic item not placed.");
        }
    }

    // ------------------------------------------------------------------ announcements

    public void announce(String mini, TagResolver... ph) {
        if (mini == null || mini.isBlank()) return;
        Bukkit.broadcast(mm.deserialize(mini, ph));
    }

    private void announceCompletion(String relicId) {
        ConfigurationSection c = challengeConfig(relicId);
        String def = "<newline><gradient:#FFD700:#FFFFFF><b>✦ " + displayName(relicId).toUpperCase(java.util.Locale.ROOT)
                + " COMPLETE ✦</b></gradient><newline><yellow>The relic has awakened — carry it to the Monument.<newline>";
        String msg = c != null ? c.getString("complete-announce", def) : def;
        announce(msg);
        Title title = Title.title(
                mm.deserialize("<gradient:#FFD700:#FFFFFF><b>RELIC AWAKENED</b></gradient>"),
                mm.deserialize("<yellow>" + displayName(relicId)),
                Title.Times.times(Duration.ofMillis(400), Duration.ofSeconds(3), Duration.ofMillis(800)));
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(title);
            playSound(p, "block.beacon.activate", 0.7f);
        }
    }

    private void checkFinalUnlock() {
        String finalId = "final";
        if (config.relic(finalId) == null) return;
        if (progress.getBoolean(finalId, "unlocked", false)) return;
        if (monument.isRelicActivated(finalId)) return;

        int need = 0, have = 0;
        for (String id : config.relics().keySet()) {
            if (id.equals(finalId)) continue;
            need++;
            if (monument.isRelicActivated(id)) have++;
        }
        if (need == 0 || have < need) return;

        progress.setBoolean(finalId, "unlocked", true);
        Bukkit.getPluginManager().callEvent(new FinalRelicUnlockedEvent(finalId));
        announce("<newline><gradient:#AA00FF:#FF55FF><b>✦ THE FINAL PEDESTAL HAS AWAKENED ✦</b></gradient>"
                + "<newline><light_purple>The Monument demands one final trial…<newline>");
        Title title = Title.title(
                mm.deserialize("<gradient:#AA00FF:#FF55FF><b>THE FINAL PEDESTAL HAS AWAKENED</b></gradient>"),
                mm.deserialize("<light_purple>???"),
                Title.Times.times(Duration.ofMillis(500), Duration.ofSeconds(4), Duration.ofSeconds(1)));
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(title);
            playSound(p, "block.end_portal.spawn", 0.8f);
        }
    }

    private void playSound(Player p, String key, float volume) {
        try {
            p.playSound(net.kyori.adventure.sound.Sound.sound(
                    net.kyori.adventure.key.Key.key(key), net.kyori.adventure.sound.Sound.Source.MASTER, volume, 1f));
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ status / queries

    public ChallengeStatus statusOf(String relicId) {
        if ("final".equals(relicId)) {
            if (monument.isRelicActivated(relicId)) return ChallengeStatus.ACTIVATED;
            return progress.getBoolean("final", "unlocked", false)
                    ? ChallengeStatus.IN_PROGRESS : ChallengeStatus.HIDDEN;
        }
        if (monument.isRelicActivated(relicId)) return ChallengeStatus.ACTIVATED;
        if (progress.isAwarded(relicId) || progress.isComplete(relicId)) return ChallengeStatus.COMPLETE;
        if (!prerequisitesMet(relicId)) return ChallengeStatus.LOCKED;
        return ChallengeStatus.IN_PROGRESS;
    }

    /** True if every prerequisite relic (from config) is currently inserted. */
    public boolean prerequisitesMet(String relicId) {
        ConfigurationSection c = challengeConfig(relicId);
        if (c == null) return true;
        List<String> prereqs = c.getStringList("prerequisites");
        for (String req : prereqs) {
            if (!monument.isRelicActivated(req)) return false;
        }
        return true;
    }

    public List<String> prerequisites(String relicId) {
        ConfigurationSection c = challengeConfig(relicId);
        return c == null ? List.of() : c.getStringList("prerequisites");
    }

    public boolean isChallengeEnabled(String relicId) {
        ConfigurationSection c = challengeConfig(relicId);
        return c == null || c.getBoolean("enabled", true);
    }

    /** The short "how to obtain" summary for a relic (config override or built-in default). */
    public String howTo(String relicId) {
        ConfigurationSection c = challengeConfig(relicId);
        String def = DEFAULT_HOW_TO.getOrDefault(relicId, "A great trial awaits.");
        return c != null ? c.getString("how-to", def) : def;
    }

    public String displayName(String relicId) {
        RelicChallenge c = registry.get(relicId);
        if (c != null) return c.displayName();
        var def = config.relic(relicId);
        return def != null ? relicId : relicId;
    }

    // ------------------------------------------------------------------ admin/debug

    public boolean adminComplete(String relicId) {
        if (config.relic(relicId) == null) return false;
        RelicChallenge c = registry.get(relicId);
        if (c != null) c.forceComplete(); // fills progress, then calls onObjectiveComplete
        else onObjectiveComplete(relicId, null); // relic with no challenge impl yet — just award
        return true;
    }

    /** Admin: reset every relic's challenge progress at once (so all challenges can be re-earned). */
    public void resetAllChallenges() {
        for (String id : new ArrayList<>(registry.keySet())) {
            if (running.remove(id)) {
                RelicChallenge c = registry.get(id);
                if (c != null) c.disable();
            }
            RelicChallenge c = registry.get(id);
            if (c != null) c.reset();
        }
        progress.resetAll();
        reevaluate();
    }

    public boolean adminReset(String relicId) {
        if (config.relic(relicId) == null) return false;
        if (running.remove(relicId)) {
            RelicChallenge c = registry.get(relicId);
            if (c != null) c.disable();
        }
        RelicChallenge c = registry.get(relicId);
        if (c != null) c.reset();
        progress.reset(relicId);
        reevaluate();
        return true;
    }

    /** Detailed status lines for a relic (used by /monument relic <id> and the admin status command). */
    public List<Component> statusLines(String relicId, boolean reveal) {
        RelicChallenge c = registry.get(relicId);
        if (c != null) return c.statusLines(reveal);
        // No challenge implementation yet — show a generic summary.
        List<Component> out = new ArrayList<>();
        out.add(mm.deserialize("<gray>" + howTo(relicId)));
        return out;
    }

    // ------------------------------------------------------------------ accessors for challenges + displays

    public JavaPlugin plugin() {
        return plugin;
    }

    public MonumentManager monument() {
        return monument;
    }

    public ChallengeProgress progress() {
        return progress;
    }

    public MonumentConfig config() {
        return config;
    }

    public MiniMessage mm() {
        return mm;
    }

    public ConfigurationSection challengeConfig(String relicId) {
        return challenges == null ? null : challenges.getConfigurationSection(relicId);
    }

    public RelicChallenge challenge(String relicId) {
        return registry.get(relicId);
    }

    public Collection<RelicChallenge> challenges() {
        return registry.values();
    }

    /** All configured relic ids (whether or not they have a challenge implementation). */
    public Set<String> relicIds() {
        return config.relics().keySet();
    }

    /** Spectators must never advance a challenge — their actions and presence are ignored. */
    public static boolean ignore(Player p) {
        return p != null && p.getGameMode() == org.bukkit.GameMode.SPECTATOR;
    }

    public void refreshDisplay(String relicId) {
        displays.refreshText(relicId);
        // The Sanctuary (nature) and Vault (fortune) setup holograms show live progress — keep them in sync.
        if (setupMarkers != null && ("nature".equals(relicId) || "fortune".equals(relicId))) {
            setupMarkers.refreshText();
        }
    }

    public void setSetupMarkers(com.tricore.monument.setup.SetupMarkerDisplayManager setupMarkers) {
        this.setupMarkers = setupMarkers;
    }

    // ------------------------------------------------------------------ boss summon items (one-at-a-time)

    /**
     * True while a boss-summon item for {@code relicId} is "out" — dropped/held and not yet used. Challenges use
     * this to enforce that only ONE summon item exists server-wide at a time (so one player holding it blocks
     * everyone else from obtaining another until it is used). Persisted so it survives restarts.
     */
    public boolean summonItemOut(String relicId) {
        return progress.getBoolean(relicId, "summon-item-out", false);
    }

    /** Marks the summon item for {@code relicId} as out (true) or consumed/gone (false). Refreshes the podium. */
    public void setSummonItemOut(String relicId, boolean out) {
        if (out == summonItemOut(relicId)) return;
        progress.setBoolean(relicId, "summon-item-out", out);
        refreshDisplay(relicId);
    }

    /**
     * Called when {@code relicId}'s summoned boss despawns because all its attackers died. Clears the
     * one-at-a-time flag and lets the challenge re-open its summon-item path, so players can earn a fresh one.
     */
    public void notifyBossFailed(String relicId) {
        setSummonItemOut(relicId, false);
        RelicChallenge c = registry.get(relicId);
        if (c != null) {
            try {
                c.onBossFailed();
            } catch (Throwable t) {
                plugin.getLogger().warning("Monument challenge '" + relicId + "' onBossFailed error: " + t);
            }
        }
        refreshDisplay(relicId);
    }

    /**
     * True if this entity-removal cause means a dropped summon item is genuinely GONE (destroyed/despawned/void),
     * as opposed to still existing (picked up, merged into another stack, chunk-unloaded, or the owner logging
     * out). Item-summon challenges use this to free the one-at-a-time lock ONLY on real loss — a held or
     * container-stored item never fires a removal, so it keeps its lock and never spawns a duplicate.
     */
    public static boolean isSummonItemLost(org.bukkit.event.entity.EntityRemoveEvent.Cause cause) {
        return switch (cause) {
            case PICKUP, MERGE, UNLOAD, PLAYER_QUIT, TRANSFORMATION -> false;
            default -> true; // DESPAWN, OUT_OF_WORLD, EXPLODE, HIT, ENTER_BLOCK, DEATH, DISCARD, PLUGIN
        };
    }

    public ChallengeProgressDisplayManager displays() {
        return displays;
    }

    public void setBossManager(com.tricore.monument.boss.BossManager bossManager) {
        this.bossManager = bossManager;
    }

    public com.tricore.monument.boss.BossManager bossManager() {
        return bossManager;
    }
}
