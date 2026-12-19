package com.tricore.monument.blessing;

import com.tricore.auth.FloodgateHook;
import com.tricore.monument.MonumentManager;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The centralized owner of Monument <b>Blessings</b> — the permanent, server-wide, <em>survival</em> benefits a
 * relic unlocks. A blessing is active iff its relic is inserted in the Monument <em>and</em> its
 * {@code blessings.<relicId>.enabled} toggle is on ({@link #isActive(String)}).
 *
 * <p><b>Nothing here bakes bonuses into player data.</b> Continuous effects are applied as transient
 * {@link AttributeModifier}s keyed by a stable plugin {@link NamespacedKey} ({@code MULTIPLY_SCALAR_1} so multiple
 * blessings stack <em>multiplicatively</em>), reconciled on join/respawn/world-change/relic-change/reload, and
 * stripped the instant a relic is reset or the plugin stops — so a player can always be returned to their vanilla
 * state. Location-sensitive pieces (Depths' below-Y mining, Ocean's in-water swim) are re-checked on a light
 * periodic pass. Event-driven blessings (Fortune, Nature, Unity, Wanderer, Ancient, Trial) live in
 * {@link BlessingEffectsListener}. All effects work naturally during play — no player commands are involved.
 *
 * <p>Other TriCore modules query blessings through {@code MonumentService.hasBlessing(relicId)} (backed by this
 * manager) so they never take a hard dependency on the Monument internals.
 */
public final class BlessingManager implements Listener {

    /** Vanilla default maximum air (ticks) — Ocean scales this up, and restores it exactly when inactive. */
    private static final int VANILLA_MAX_AIR = 300;

    private final JavaPlugin plugin;
    private final MonumentManager monument;
    private final FloodgateHook floodgate; // identifies Bedrock/Geyser players (may be null → treat all as Java)

    // Stable keys for our transient attribute modifiers (reconciled by key; never duplicated).
    private final NamespacedKey moveExploreKey;   // Traveler's Blessing (all dimensions)
    private final NamespacedKey moveNetherKey;    // Infernal Passage (Nether only)
    private final NamespacedKey maxHealthKey;     // Dragon's Vitality
    private final NamespacedKey miningKey;        // Deepborn (below the Y threshold)
    private final NamespacedKey legacyMoveKey;    // pre-3.0.3 combined movement modifier — cleaned up if present

    private volatile ConfigurationSection blessings; // monument.yml → "blessings" section (nullable → defaults)

    public BlessingManager(JavaPlugin plugin, MonumentManager monument, FileConfiguration raw, FloodgateHook floodgate) {
        this.plugin = plugin;
        this.monument = monument;
        this.floodgate = floodgate;
        this.moveExploreKey = new NamespacedKey(plugin, "blessing_move_explore");
        this.moveNetherKey = new NamespacedKey(plugin, "blessing_move_nether");
        this.maxHealthKey = new NamespacedKey(plugin, "blessing_max_health");
        this.miningKey = new NamespacedKey(plugin, "blessing_mining");
        this.legacyMoveKey = new NamespacedKey(plugin, "blessing_movement");
        applyRaw(raw);
    }

    public void applyRaw(FileConfiguration raw) {
        this.blessings = raw != null ? raw.getConfigurationSection("blessings") : null;
    }

    // ------------------------------------------------------------------ query API

    /** True if the blessing tied to {@code relicId} is currently active (relic inserted + config-enabled). */
    public boolean isActive(String relicId) {
        return relicId != null && Blessing.forRelic(relicId) != null
                && enabled(relicId) && monument.isRelicActivated(relicId);
    }

    public boolean isActive(Blessing blessing) {
        return blessing != null && isActive(blessing.relicId());
    }

    /** All currently-active blessings (recomputed live from Monument state). */
    public Set<Blessing> active() {
        Set<Blessing> out = EnumSet.noneOf(Blessing.class);
        for (Blessing b : Blessing.values()) {
            if (isActive(b)) out.add(b);
        }
        return out;
    }

    /** Whether a blessing is switched on in config (independent of whether its relic is inserted). Default true. */
    public boolean enabled(String relicId) {
        ConfigurationSection s = section(relicId);
        return s == null || s.getBoolean("enabled", true);
    }

    // ------------------------------------------------------------------ tunable accessors (for effect logic)

    public double d(String relicId, String key, double def) {
        ConfigurationSection s = section(relicId);
        return s == null ? def : s.getDouble(key, def);
    }

    public int i(String relicId, String key, int def) {
        ConfigurationSection s = section(relicId);
        return s == null ? def : s.getInt(key, def);
    }

    public boolean b(String relicId, String key, boolean def) {
        ConfigurationSection s = section(relicId);
        return s == null ? def : s.getBoolean(key, def);
    }

    /**
     * Reads a fractional tunable, preferring {@code newKey} but falling back to a legacy {@code oldKey} (may be
     * null) so a live {@code monument.yml} written by an earlier version keeps working without being overwritten.
     */
    public double frac(String relicId, String newKey, String oldKey, double def) {
        ConfigurationSection s = section(relicId);
        if (s == null) return def;
        if (s.isSet(newKey)) return s.getDouble(newKey, def);
        if (oldKey != null && s.isSet(oldKey)) return s.getDouble(oldKey, def);
        return def;
    }

    public java.util.List<String> stringList(String relicId, String key) {
        ConfigurationSection s = section(relicId);
        return s == null ? java.util.List.of() : s.getStringList(key);
    }

    private ConfigurationSection section(String relicId) {
        return blessings == null ? null : blessings.getConfigurationSection(relicId);
    }

    // ------------------------------------------------------------------ Bedrock (Geyser) mirror config

    private ConfigurationSection bedrockSection() {
        return blessings == null ? null : blessings.getConfigurationSection("bedrock");
    }

    /** Master switch for all Bedrock potion mirrors (default on). */
    private boolean bedrockMirrorsEnabled() {
        ConfigurationSection s = bedrockSection();
        return s == null || s.getBoolean("enabled", true);
    }

    private int bedrockInt(String key, int def) {
        ConfigurationSection s = bedrockSection();
        return s == null ? def : s.getInt(key, def);
    }

    private boolean bedrockBool(String key, boolean def) {
        ConfigurationSection s = bedrockSection();
        return s == null ? def : s.getBoolean(key, def);
    }

    // ------------------------------------------------------------------ lifecycle + continuous effects

    private org.bukkit.scheduler.BukkitTask periodicTask;

    public void start() {
        refreshAll();
        if (periodicTask == null) {
            int interval = Math.max(20, i("_meta", "periodic-ticks", 40));
            periodicTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::periodicEffects, interval, interval);
        }
    }

    public void stop() {
        if (periodicTask != null) {
            periodicTask.cancel();
            periodicTask = null;
        }
        // Strip every transient effect + restore vanilla air/health/swim so nothing lingers after a disable/reload.
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            setModifier(p, Attribute.MOVEMENT_SPEED, moveExploreKey, false, 0);
            setModifier(p, Attribute.MOVEMENT_SPEED, moveNetherKey, false, 0);
            setModifier(p, Attribute.MOVEMENT_SPEED, legacyMoveKey, false, 0);
            setModifier(p, Attribute.MAX_HEALTH, maxHealthKey, false, 0);
            setModifier(p, Attribute.BLOCK_BREAK_SPEED, miningKey, false, 0);
            p.setMaximumAir(VANILLA_MAX_AIR);
            clampHealth(p);
            clearOurSwimBuff(p);
        }
    }

    /**
     * Periodic re-check for the two <em>location-dependent</em> blessings: Deepborn's mining boost toggles as a
     * player crosses the Y threshold, and Blessing of the Tides' swim boost applies only while in water. Deliberately
     * light (default every 40 ticks) and idempotent.
     */
    private void periodicEffects() {
        int interval = Math.max(20, i("_meta", "periodic-ticks", 40));
        int dur = interval + 40;
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            reconcileMining(p);
            // Blessing of the Tides (Ocean): faster swimming while in water. Dolphin's Grace is the vanilla
            // swim-speed mechanic (NOT Conduit Power); applied only while submerged and refreshed silently.
            if (isActive(Blessing.OCEAN) && p.isInWater() && frac("ocean", "swim-speed", "swim-speed-bonus", 0.15) > 0) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.DOLPHINS_GRACE,
                        dur, Math.max(0, i("ocean", "swim-amplifier", 0)), true, false, false));
            }
            // Bedrock parity: mirror the attribute buffs Geyser can't forward as (re-applied) ambient potion effects.
            applyBedrockMirrors(p, dur);
        }
    }

    /** Re-applies all continuous blessing effects to every online player (call on any activation/config change). */
    public void refreshAll() {
        for (Player p : plugin.getServer().getOnlinePlayers()) applyToPlayer(p);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        applyToPlayer(event.getPlayer());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        applyToPlayer(event.getPlayer()); // Nether-gated speed depends on the current world
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        // Re-assert attribute modifiers a tick after the respawned entity's attributes settle.
        plugin.getServer().getScheduler().runTask(plugin, () -> applyToPlayer(event.getPlayer()));
    }

    /**
     * Reconciles the attribute-based blessings on one player to exactly match current Monument state (idempotent):
     * Traveler's + Infernal movement, Dragon's max-health, Deepborn's mining boost, and Ocean's air capacity.
     */
    public void applyToPlayer(Player p) {
        boolean inNether = p.getWorld().getEnvironment() == World.Environment.NETHER;

        // Movement — separate MULTIPLY_SCALAR_1 modifiers so Traveler's and Infernal stack multiplicatively.
        setModifier(p, Attribute.MOVEMENT_SPEED, legacyMoveKey, false, 0); // drop any pre-3.0.3 combined modifier
        setModifier(p, Attribute.MOVEMENT_SPEED, moveExploreKey,
                isActive(Blessing.EXPLORATION), frac("exploration", "movement-speed", "walk-speed-bonus", 0.05));
        setModifier(p, Attribute.MOVEMENT_SPEED, moveNetherKey,
                isActive(Blessing.NETHER) && inNether, frac("nether", "movement-speed", "speed-bonus", 0.12));

        // Dragon's Vitality — a small max-health boost; clamp current health so removal restores vanilla cleanly.
        setModifier(p, Attribute.MAX_HEALTH, maxHealthKey,
                isActive(Blessing.DRAGON), frac("dragon", "max-health", null, 0.05));
        clampHealth(p);

        // Deepborn — mining speed below the configured Y (also re-checked on the periodic pass as Y changes).
        reconcileMining(p);

        // Blessing of the Tides — larger underwater air capacity (restored to vanilla when inactive).
        if (isActive(Blessing.OCEAN)) {
            double airFrac = Math.max(0, frac("ocean", "air-capacity", "air-bonus", 0.25));
            p.setMaximumAir(Math.max(VANILLA_MAX_AIR, (int) Math.round(VANILLA_MAX_AIR * (1 + airFrac))));
        } else {
            p.setMaximumAir(VANILLA_MAX_AIR);
            clearOurSwimBuff(p); // strip our ambient Dolphin's Grace so deactivation is instant
        }

        // Bedrock parity — apply the potion mirrors immediately too (join/respawn/world-change), not only on the tick.
        int interval = Math.max(20, i("_meta", "periodic-ticks", 40));
        applyBedrockMirrors(p, interval + 40);
    }

    /**
     * Bedrock (Geyser) parity. Geyser forwards the movement-speed and max-health attributes and translated potion
     * effects to Bedrock clients, but it has <b>no equivalent for the {@code BLOCK_BREAK_SPEED} attribute or a custom
     * maximum-air</b>, so Deepborn's mining boost and the Tides' air-capacity boost never reach Bedrock as attributes.
     * For Bedrock players we mirror those with ambient potion effects (which Geyser <em>does</em> translate): Haste for
     * mining below Y, and Water Breathing while underwater. Movement/health/swim already reach Bedrock through Geyser's
     * own attribute/effect translation, so their mirrors default OFF (amplifier {@code -1}); enabling one would
     * double-buff. They exist only as a config escape hatch for setups where attribute translation is incomplete.
     *
     * <p><b>Magnitude caveat:</b> potion effects have no fractional level, so the two default mirrors slightly
     * <em>over</em>-deliver vs the Java blessings (there is no exact potion equivalent): Haste I is ~+20% mining vs
     * Java's +10%, and Water Breathing is effectively unlimited air vs Java's +25% capacity. This is deliberate —
     * Bedrock ends up marginally stronger, never weaker; operators who prefer strict parity can disable either mirror.
     *
     * <p>Effects are short-duration and simply re-applied each periodic pass — never actively removed — so they fade
     * naturally a couple of seconds after a blessing deactivates and can never strip a beacon/conduit effect the player
     * legitimately holds (a stronger existing effect always wins, since {@code addPotionEffect} keeps the higher one).
     * No-ops for Java players and when Floodgate is absent, so Java behaviour is entirely unchanged.
     */
    private void applyBedrockMirrors(Player p, int dur) {
        if (floodgate == null || !floodgate.isBedrock(p.getUniqueId())) return;
        if (!bedrockMirrorsEnabled()) return;

        // Deepborn — Haste below the Y threshold, mirroring BLOCK_BREAK_SPEED (which Geyser cannot forward). Default ON.
        int hasteAmp = bedrockInt("depths-haste-amplifier", 0);
        double belowY = d("depths", "below-y", i("depths", "y-threshold", 0));
        if (hasteAmp >= 0 && isActive(Blessing.DEPTHS) && p.getLocation().getY() < belowY) {
            mirror(p, PotionEffectType.HASTE, dur, hasteAmp);
        }

        // Blessing of the Tides — Water Breathing underwater, mirroring the +air capacity Geyser cannot forward. Default ON.
        if (bedrockBool("ocean-water-breathing", true) && isActive(Blessing.OCEAN) && p.isInWater()) {
            mirror(p, PotionEffectType.WATER_BREATHING, dur, 0);
        }

        // Movement speed — Geyser ALREADY forwards this attribute, so default OFF (-1). Escape hatch only.
        int exploreAmp = bedrockInt("exploration-speed-amplifier", -1);
        if (exploreAmp >= 0 && isActive(Blessing.EXPLORATION)) mirror(p, PotionEffectType.SPEED, dur, exploreAmp);
        int netherAmp = bedrockInt("nether-speed-amplifier", -1);
        if (netherAmp >= 0 && isActive(Blessing.NETHER)
                && p.getWorld().getEnvironment() == World.Environment.NETHER) {
            mirror(p, PotionEffectType.SPEED, dur, netherAmp);
        }

        // Max health — Geyser ALREADY forwards this attribute, so default OFF (-1). Escape hatch only.
        int hpAmp = bedrockInt("dragon-health-boost-amplifier", -1);
        if (hpAmp >= 0 && isActive(Blessing.DRAGON)) mirror(p, PotionEffectType.HEALTH_BOOST, dur, hpAmp);
    }

    /** Re-applies one silent, ambient mirror effect (no particles/icon); a stronger existing effect is left to win. */
    private void mirror(Player p, PotionEffectType type, int durationTicks, int amplifier) {
        p.addPotionEffect(new PotionEffect(type, durationTicks, Math.max(0, amplifier), true, false, false));
    }

    /** Clamps current health down to the current max, so removing Dragon's Vitality can't leave health > max. */
    private void clampHealth(Player p) {
        AttributeInstance hp = p.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null && p.getHealth() > hp.getValue()) p.setHealth(hp.getValue());
    }

    /** Removes only OUR (ambient) Dolphin's Grace, leaving a naturally-obtained (non-ambient) one untouched. */
    private void clearOurSwimBuff(Player p) {
        PotionEffect dg = p.getPotionEffect(PotionEffectType.DOLPHINS_GRACE);
        if (dg != null && dg.isAmbient()) p.removePotionEffect(PotionEffectType.DOLPHINS_GRACE);
    }

    /** Toggles Deepborn's block-break-speed modifier based on whether the player is below the Y threshold. */
    private void reconcileMining(Player p) {
        double belowY = d("depths", "below-y", i("depths", "y-threshold", 0));
        boolean active = isActive(Blessing.DEPTHS) && p.getLocation().getY() < belowY;
        setModifier(p, Attribute.BLOCK_BREAK_SPEED, miningKey, active,
                frac("depths", "mining-speed", null, 0.10));
    }

    /**
     * Idempotently sets (or clears) a single keyed {@code MULTIPLY_SCALAR_1} modifier on an attribute: removes any
     * existing copy first, then adds it back only when {@code present} and {@code amount > 0}.
     */
    private void setModifier(Player p, Attribute attribute, NamespacedKey key, boolean present, double amount) {
        AttributeInstance inst = p.getAttribute(attribute);
        if (inst == null) return;
        for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) {
            if (key.equals(m.getKey())) inst.removeModifier(m);
        }
        if (present && amount > 0) {
            inst.addModifier(new AttributeModifier(key, amount, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        }
    }

    // ------------------------------------------------------------------ display

    /** Short one-line description(s) of a blessing's current effect, for {@code /tricore monument blessings}. */
    public List<String> describe(String relicId) {
        Blessing b = Blessing.forRelic(relicId);
        if (b == null) return List.of();
        List<String> out = new ArrayList<>();
        switch (b) {
            case EXPLORATION -> out.add("+" + pct(frac("exploration", "movement-speed", "walk-speed-bonus", 0.05))
                    + "% movement speed (all dimensions)");
            case DRAGON -> out.add("+" + pct(frac("dragon", "max-health", null, 0.05)) + "% maximum health");
            case NETHER -> out.add("+" + pct(frac("nether", "movement-speed", "speed-bonus", 0.12))
                    + "% movement speed in the Nether");
            case OCEAN -> out.add("faster swimming + " + pct(frac("ocean", "air-capacity", "air-bonus", 0.25))
                    + "% underwater air");
            case DEPTHS -> out.add("+" + pct(frac("depths", "mining-speed", null, 0.10)) + "% mining speed below Y "
                    + (int) d("depths", "below-y", i("depths", "y-threshold", 0)));
            case FORTUNE -> out.add(pct(frac("fortune", "bonus-drop-chance", null, 0.05))
                    + "% chance of a bonus ore drop when mining");
            case UNITY -> out.add("up to +" + pct(frac("unity", "max-resistance", null, 0.05))
                    + "% resistance near other players (PvE only, never PvP)");
            case COMBAT -> out.add(pct(frac("combat", "trade-discount", null, 0.20)) + "% cheaper villager trades");
            case ANCIENT -> out.add("+" + pct(frac("ancient", "xp-bonus", null, 0.10)) + "% experience from survival");
            case NATURE -> out.add("+" + pct(frac("nature", "crop-growth", "crop-growth-bonus", 0.15)) + "% crop growth");
            case TRIAL -> out.add("+" + pct(frac("trial", "pve-damage", "pve-damage-bonus", 0.10)) + "% damage & +"
                    + pct(frac("trial", "pve-resistance", "mob-resistance", 0.10)) + "% resistance vs hostile mobs (not PvP)");
        }
        return out;
    }

    private static int pct(double frac) {
        return (int) Math.round(frac * 100);
    }
}
