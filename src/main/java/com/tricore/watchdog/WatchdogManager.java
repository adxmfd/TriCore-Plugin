package com.tricore.watchdog;

import com.tricore.audit.AuditLog;
import com.tricore.config.Messages;
import com.tricore.discord.DiscordBridge;
import com.tricore.util.BreakGuard;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static com.tricore.config.Messages.ph;

/**
 * TriCore's Watchdog — an automated, server-side anti-cheat modelled on Hypixel's Watchdog. It watches
 * for behaviour that isn't achievable in vanilla survival (impossible reach, kill-aura, inhuman click
 * rates, sustained flight, sustained speed, and block nuking), builds a per-player <em>violation level</em>
 * through {@link ViolationTracker}, and escalates: staff <b>alert</b> → <b>kick</b> → (only when the
 * master {@code enable-auto-ban} switch is on) <b>ban</b>.
 *
 * <p><b>False positives are the enemy.</b> Every check exempts the legitimate ways a player can move
 * unusually (creative/flight, elytra gliding, riptide, vehicles, levitation, ice, water, climbables), the
 * detector pauses while the server is lagging or just after a teleport/knockback, and a VL decays back to
 * zero over time — so only <em>sustained</em>, repeated anomalies ever reach a punishment.
 *
 * <p>Everything here runs on the main thread (Bukkit events + a synchronous stats task); the Discord and
 * audit relays are themselves thread-safe. Config is published through {@code volatile} fields so a
 * {@code /tricore reload} takes effect immediately.
 */
public final class WatchdogManager {

    // Check ids (also the config keys under watchdog.checks and the audit/message tokens).
    public static final String REACH = "reach";
    public static final String KILLAURA = "killaura";
    public static final String AUTOCLICK = "autoclick";
    public static final String FLY = "fly";
    public static final String SPEED = "speed";
    public static final String NUKER = "nuker";

    private static final String BYPASS_PERMISSION = "tricore.watchdog.bypass";
    private static final String ALERT_PERMISSION = "tricore.watchdog.alert";

    /** Don't re-alert for the same player+check more than this often (kicks/bans are never throttled). */
    private static final long ALERT_COOLDOWN_MILLIS = 5_000L;
    /** Movement checks (fly/speed) fire at most this often per player, so one flight = a steady VL climb. */
    private static final long MOVE_FLAG_COOLDOWN_MILLIS = 1_000L;

    private static final Set<Material> ICE = EnumSet.of(
            Material.ICE, Material.PACKED_ICE, Material.BLUE_ICE, Material.FROSTED_ICE);
    private static final Set<Material> CLIMBABLE = EnumSet.of(
            Material.LADDER, Material.VINE, Material.SCAFFOLDING, Material.TWISTING_VINES,
            Material.TWISTING_VINES_PLANT, Material.WEEPING_VINES, Material.WEEPING_VINES_PLANT,
            Material.CAVE_VINES, Material.CAVE_VINES_PLANT);

    /** Per-check thresholds: fire an alert at {@code alertVl}, kick at {@code kickVl}, ban at {@code banVl}. */
    public record CheckCfg(boolean enabled, int alertVl, int kickVl, int banVl) {}

    private final JavaPlugin plugin;
    private final Messages messages;
    private final DiscordBridge bridge; // never null; no-ops when the bot is down
    private final AuditLog auditLog;
    private final BreakGuard breakGuard; // true while VeinMiner is breaking blocks — ignore those
    private final ViolationTracker tracker = new ViolationTracker(1.0, 20);

    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    private final Deque<Long> removals = new ArrayDeque<>(); // timestamps of kicks/bans (for the stats broadcast)
    // Sanctioned-ability windows: while a player's window is open, the RPG layer's synthetic AoE/cleave/
    // multi-target hits are exempt from the combat checks. Opened server-side only (never a player bypass);
    // extracted into AbilityWindow so its timing/clamp behaviour is deterministically unit-testable.
    private final AbilityWindow abilityWindow = new AbilityWindow(1500L);

    private BukkitTask statsTask;

    // --- config snapshot (volatile: written by reload() on the main thread, read by checks) ---
    private volatile boolean enabled;
    private volatile boolean enableAutoBan;
    private volatile String banCommand = "";
    private volatile boolean broadcastRemovals = true;
    private volatile String discordChannelId = "";
    private volatile double minTps = 18.0;
    private volatile long graceMillis = 1500L;
    private volatile boolean launchGraceEnabled = true;
    private volatile long launchGraceMillis = 4000L;
    // Items whose use produces legitimate extreme movement (mace Wind-Burst smash, trident/spear riptide,
    // custom lunge weapons). A launch is exempted only while the player is actually holding one of these.
    private volatile Set<Material> launchItems = EnumSet.of(Material.MACE, Material.TRIDENT);

    private volatile CheckCfg reachCfg = new CheckCfg(false, 0, 0, 0);
    private volatile double maxReach = 4.2;
    private volatile CheckCfg killauraCfg = new CheckCfg(false, 0, 0, 0);
    private volatile double maxAngle = 85.0;
    private volatile long multiMillis = 150L;
    private volatile CheckCfg autoclickCfg = new CheckCfg(false, 0, 0, 0);
    private volatile int maxCps = 22;
    private volatile CheckCfg flyCfg = new CheckCfg(false, 0, 0, 0);
    private volatile long flyMillis = 2500L;
    private volatile CheckCfg speedCfg = new CheckCfg(false, 0, 0, 0);
    private volatile double maxBps = 13.0;
    private volatile CheckCfg nukerCfg = new CheckCfg(false, 0, 0, 0);
    private volatile int maxPerTick = 4;
    private volatile double nukerMinHardness = 0.5; // blocks softer than this (snow, foliage, crops) don't count — they legitimately break several per tick

    private volatile boolean statsEnabled = true;
    private volatile int statsIntervalMinutes = 60;
    private volatile int statsWindowHours = 24;

    /** Transient, per-player detection state (positions, click times, airborne timer, grace). */
    private static final class State {
        double lastX, lastY, lastZ;
        boolean hasLast;
        long graceUntil;
        long airborneStart;      // 0 = supported/exempt; else when the player left support
        double airborneStartY;
        long lastMoveFlag;       // last time a fly/speed flag fired (throttle)
        long lastCpsFlag;        // last time an autoclick flag fired (throttle)
        final Deque<long[]> clicks = new ArrayDeque<>();      // click timestamps (autoclick window)
        final Deque<double[]> speedWindow = new ArrayDeque<>(); // {millis, horizontalDist} (speed window)
        UUID lastAttackTarget;
        long lastAttackMillis;
        int lastBreakTick = -1;
        int breaksThisTick;
        final Map<String, Long> lastAlert = new HashMap<>();
    }

    public WatchdogManager(JavaPlugin plugin, Messages messages, DiscordBridge bridge, AuditLog auditLog,
                           BreakGuard breakGuard) {
        this.plugin = plugin;
        this.messages = messages;
        this.bridge = bridge;
        this.auditLog = auditLog;
        this.breakGuard = breakGuard;
        reload();
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** Re-reads the {@code watchdog.*} config section. Safe to call on the main thread at any time. */
    public void reload() {
        var c = plugin.getConfig();
        enabled = c.getBoolean("watchdog.enabled", true);
        enableAutoBan = c.getBoolean("watchdog.enable-auto-ban", false);
        banCommand = c.getString("watchdog.ban-command",
                "ban {player} Unfair advantage detected (Watchdog: {check})");
        broadcastRemovals = c.getBoolean("watchdog.broadcast-removals", true);
        discordChannelId = c.getString("watchdog.discord-channel-id", "");
        minTps = c.getDouble("watchdog.min-tps", 18.0);
        graceMillis = Math.max(0, c.getLong("watchdog.grace-millis", 1500));
        launchGraceEnabled = c.getBoolean("watchdog.launch-grace.enabled", true);
        launchGraceMillis = Math.max(0, c.getLong("watchdog.launch-grace.millis", 4000));
        abilityWindow.setMaxMillis(Math.max(0, c.getLong("watchdog.ability-window.max-millis", 1500)));
        launchItems = readLaunchItems(c);
        tracker.setDecay(c.getDouble("watchdog.vl-decay.amount", 1.0),
                Math.max(0, c.getLong("watchdog.vl-decay.every-seconds", 20)));

        reachCfg = readCheck(c, REACH);
        maxReach = c.getDouble("watchdog.checks.reach.max-distance", 4.2);
        killauraCfg = readCheck(c, KILLAURA);
        maxAngle = c.getDouble("watchdog.checks.killaura.max-angle", 85.0);
        multiMillis = Math.max(0, c.getLong("watchdog.checks.killaura.multi-target-millis", 50));
        autoclickCfg = readCheck(c, AUTOCLICK);
        maxCps = Math.max(1, c.getInt("watchdog.checks.autoclick.max-cps", 22));
        flyCfg = readCheck(c, FLY);
        flyMillis = Math.max(500, c.getLong("watchdog.checks.fly.airborne-millis", 2500));
        speedCfg = readCheck(c, SPEED);
        maxBps = c.getDouble("watchdog.checks.speed.max-blocks-per-second", 13.0);
        nukerCfg = readCheck(c, NUKER);
        maxPerTick = Math.max(1, c.getInt("watchdog.checks.nuker.max-blocks-per-tick", 4));
        nukerMinHardness = c.getDouble("watchdog.checks.nuker.min-hardness", 0.5);

        statsEnabled = c.getBoolean("watchdog.stats-broadcast.enabled", true);
        statsIntervalMinutes = Math.max(1, c.getInt("watchdog.stats-broadcast.interval-minutes", 60));
        statsWindowHours = Math.max(1, c.getInt("watchdog.stats-broadcast.window-hours", 24));

        if (statsTask != null) scheduleStats(); // re-arm with the (possibly new) interval
    }

    private CheckCfg readCheck(org.bukkit.configuration.file.FileConfiguration c, String name) {
        String base = "watchdog.checks." + name + ".";
        return new CheckCfg(
                c.getBoolean(base + "enabled", true),
                c.getInt(base + "alert-vl", 0),
                c.getInt(base + "kick-vl", 0),
                c.getInt(base + "ban-vl", 0));
    }

    /**
     * The launch-grace item set. When the key is absent entirely (e.g. an older config on a live server we
     * never overwrite) the sensible default MACE + TRIDENT is used; an explicitly-empty list disables it.
     */
    private Set<Material> readLaunchItems(org.bukkit.configuration.file.FileConfiguration c) {
        if (!c.contains("watchdog.launch-grace.items")) {
            return EnumSet.of(Material.MACE, Material.TRIDENT);
        }
        Set<Material> items = EnumSet.noneOf(Material.class);
        for (String name : c.getStringList("watchdog.launch-grace.items")) {
            Material m = Material.matchMaterial(name);
            if (m != null) items.add(m);
            else plugin.getLogger().warning("[Watchdog] unknown launch-grace item ignored: " + name);
        }
        return items;
    }

    /** True if the item carries the Wind Burst enchantment (matched by vanilla key, no registry lookup). */
    private static boolean hasWindBurst(ItemStack item) {
        for (var e : item.getEnchantments().keySet()) {
            if (e.getKey().getKey().equals("wind_burst")) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ lifecycle

    /** Starts the periodic "Watchdog removed N cheaters" broadcast. */
    public void start() {
        scheduleStats();
    }

    public void stop() {
        if (statsTask != null) {
            statsTask.cancel();
            statsTask = null;
        }
    }

    private void scheduleStats() {
        if (statsTask != null) {
            statsTask.cancel();
            statsTask = null;
        }
        long period = statsIntervalMinutes * 60L * 20L; // minutes -> ticks
        statsTask = Bukkit.getScheduler().runTaskTimer(plugin, this::broadcastStats, period, period);
    }

    private void broadcastStats() {
        if (!enabled || !statsEnabled) return;
        int count = recentRemovalCount();
        if (count <= 0) return;
        Bukkit.getServer().broadcast(messages.get("watchdog.stats-broadcast",
                ph("count", Integer.toString(count)),
                ph("window", statsWindowHours + (statsWindowHours == 1 ? " hour" : " hours"))));
    }

    /** Evicts a player's transient state + VL when they disconnect. */
    public void unloadPlayer(UUID uuid) {
        states.remove(uuid);
        tracker.clear(uuid);
        abilityWindow.close(uuid);
    }

    /** Resets movement baselines + arms a grace window (call on join, teleport, or velocity change). */
    public void grace(Player player) {
        State s = state(player.getUniqueId());
        s.graceUntil = System.currentTimeMillis() + graceMillis;
        s.hasLast = false;
        s.airborneStart = 0;
        s.speedWindow.clear();
    }

    /**
     * Arms the longer <em>launch</em> grace after a mace smash, riptide, or launch-item knockback, so the
     * whole leap/ballistic arc it produces is exempt from the fly/speed checks. Never <em>shortens</em> an
     * already-armed grace window.
     */
    public void launchGrace(Player player) {
        if (!launchGraceEnabled) return;
        State s = state(player.getUniqueId());
        long until = System.currentTimeMillis() + launchGraceMillis;
        if (until > s.graceUntil) s.graceUntil = until;
        s.hasLast = false;
        s.airborneStart = 0;
        s.speedWindow.clear();
    }

    /**
     * A trident/"spear" riptide launch. {@code item} is the tool used; grace is armed only when it's a
     * configured launch item (so a custom riptide weapon can be opted in/out via {@code launch-grace.items}).
     * Riptiding is already movement-exempt during the spin ({@link #isExemptMovement}); this only covers the
     * short ballistic arc after the spin ends.
     */
    public void handleRiptide(Player player, ItemStack item) {
        if (!enabled || !launchGraceEnabled) return;
        if (item != null && !launchItems.contains(item.getType())) return;
        launchGrace(player);
    }

    private State state(UUID id) {
        return states.computeIfAbsent(id, k -> new State());
    }

    // ------------------------------------------------------------------ sanctioned-ability window

    /**
     * Opens a short <em>sanctioned-ability window</em> for a player. While it is open, {@link #handleAttack}
     * skips the reach / kill-aura / autoclick checks, so the RPG layer's <b>server-dealt</b> synthetic hits
     * (AoE, cleave, multi-target ability damage) do not false-flag anti-cheat. The dispatcher must open this
     * <em>immediately before</em> dealing such damage. The duration is clamped to
     * {@code watchdog.ability-window.max-millis} so a caller bug can never become a long bypass. This is the
     * ONLY sanctioned way to deal synthetic combat damage — never grant players {@code tricore.watchdog.bypass}.
     */
    public void beginAbilityWindow(Player player, long millis) {
        if (player != null) abilityWindow.open(player.getUniqueId(), millis);
    }

    /** True while a sanctioned-ability window is open for this player (see {@link #beginAbilityWindow}). */
    public boolean isInAbilityWindow(UUID id) {
        return abilityWindow.isOpen(id);
    }

    /** Closes any open sanctioned-ability window immediately (optional; windows also expire on their own). */
    public void endAbilityWindow(UUID id) {
        abilityWindow.close(id);
    }

    // ------------------------------------------------------------------ combat checks

    /**
     * Handles a <em>direct</em> melee hit (cause {@code ENTITY_ATTACK}; sweep/projectile are filtered out
     * by the listener) — the reach, kill-aura angle, and multi-target aura checks, plus a click for CPS.
     */
    public void handleAttack(Player attacker, Entity target) {
        if (!enabled || target == null || isExemptCombat(attacker)) return;
        // Sanctioned-ability window: the RPG layer opens a short window (beginAbilityWindow) around a synthetic
        // AoE/cleave/multi-target burst so those server-dealt hits don't read as reach/kill-aura/autoclick. The
        // window is short + capped and only ever opened for PvE hits, so this can't mask a real cheat.
        if (isInAbilityWindow(attacker.getUniqueId())) return;
        long now = System.currentTimeMillis();

        // Reach: distance from the attacker's eye to the nearest surface of the target's hitbox.
        if (reachCfg.enabled()) {
            Location eye = attacker.getEyeLocation();
            BoundingBox box = target.getBoundingBox();
            double dist = WatchdogMath.distancePointToBox(eye.getX(), eye.getY(), eye.getZ(),
                    box.getMinX(), box.getMinY(), box.getMinZ(), box.getMaxX(), box.getMaxY(), box.getMaxZ());
            if (dist > maxReach) {
                flag(attacker, REACH, reachCfg,
                        String.format(Locale.ROOT, "%.2f blocks (max %.2f)", dist, maxReach));
            }
        }

        // Kill-aura angle: hitting a target far outside where the attacker is looking.
        if (killauraCfg.enabled()) {
            Location eye = attacker.getEyeLocation();
            Vector look = eye.getDirection();
            Location tc = target.getLocation().add(0, target.getHeight() / 2.0, 0);
            double angle = WatchdogMath.lookAngleDegrees(look.getX(), look.getY(), look.getZ(),
                    tc.getX() - eye.getX(), tc.getY() - eye.getY(), tc.getZ() - eye.getZ());
            if (angle > maxAngle) {
                flag(attacker, KILLAURA,
                        killauraCfg, String.format(Locale.ROOT, "look %.0f° off target", angle));
            }

            // Multi-target aura: two different entities hit within multi-target-millis.
            State s = state(attacker.getUniqueId());
            UUID tid = target.getUniqueId();
            if (s.lastAttackTarget != null && !s.lastAttackTarget.equals(tid)
                    && (now - s.lastAttackMillis) <= multiMillis) {
                flag(attacker, KILLAURA, killauraCfg,
                        "hit 2 targets within " + (now - s.lastAttackMillis) + "ms");
            }
            s.lastAttackTarget = tid;
            s.lastAttackMillis = now;
        }

        recordClick(attacker, now); // an attack is also a click for CPS purposes

        // A mace Wind-Burst SMASH re-launches the attacker skyward — pause movement checks so the leap it
        // causes isn't read as flight. Gated tightly so it can't become a fly bypass: the mace must carry Wind
        // Burst (a plain mace never self-launches) AND the hit must be a falling smash (fallDistance > 0) — a
        // normal ground swing launches nothing and gets no grace.
        if (launchGraceEnabled && launchItems.contains(Material.MACE) && attacker.getFallDistance() > 0f) {
            ItemStack hand = attacker.getInventory().getItemInMainHand();
            if (hand.getType() == Material.MACE && hasWindBurst(hand)) launchGrace(attacker);
        }
    }

    /** Handles a left-click on air/a block (feeds the autoclick CPS counter). */
    public void handleClick(Player player) {
        if (!enabled || isExemptCombat(player)) return;
        recordClick(player, System.currentTimeMillis());
    }

    private void recordClick(Player player, long now) {
        if (!autoclickCfg.enabled()) return;
        State s = state(player.getUniqueId());
        s.clicks.addLast(new long[]{now});
        while (!s.clicks.isEmpty() && now - s.clicks.peekFirst()[0] > 1000L) s.clicks.pollFirst();
        int cps = s.clicks.size();
        if (cps > maxCps && now - s.lastCpsFlag >= MOVE_FLAG_COOLDOWN_MILLIS) {
            s.lastCpsFlag = now;
            flag(player, AUTOCLICK, autoclickCfg, cps + " CPS (max " + maxCps + ")");
        }
    }

    // ------------------------------------------------------------------ movement checks

    /** Handles a positional move (fly + speed). {@code from}/{@code to} are the event's locations. */
    public void handleMove(Player player, Location from, Location to) {
        if (!enabled || to == null || from == null) return;
        State s = state(player.getUniqueId());
        long now = System.currentTimeMillis();

        boolean exempt = isExemptMovement(player) || now < s.graceUntil || lowTps();
        if (exempt) {
            s.airborneStart = 0;
            s.speedWindow.clear();
            s.lastX = to.getX();
            s.lastY = to.getY();
            s.lastZ = to.getZ();
            s.hasLast = true;
            return;
        }

        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        // ---- Speed: sustained horizontal blocks/second over a ~1s window ----
        if (speedCfg.enabled() && !isSpeedExempt(player, to)) {
            s.speedWindow.addLast(new double[]{now, horizontal});
            while (!s.speedWindow.isEmpty() && now - (long) s.speedWindow.peekFirst()[0] > 1000L) {
                s.speedWindow.pollFirst();
            }
            long span = now - (long) s.speedWindow.peekFirst()[0];
            if (s.speedWindow.size() >= 3 && span >= 400L) {
                double sum = 0;
                for (double[] e : s.speedWindow) sum += e[1];
                double bps = sum / (span / 1000.0);
                double allowed = maxBps * speedMultiplier(player);
                if (bps > allowed && now - s.lastMoveFlag >= MOVE_FLAG_COOLDOWN_MILLIS) {
                    s.lastMoveFlag = now;
                    flag(player, SPEED, speedCfg,
                            String.format(Locale.ROOT, "%.1f b/s (max %.1f)", bps, allowed));
                }
            }
        } else {
            s.speedWindow.clear();
        }

        // ---- Fly: unsupported (server-side) for too long without descending ----
        if (flyCfg.enabled() && !isFlyExempt(player, to)) {
            if (serverSupported(to)) {
                s.airborneStart = 0;
            } else {
                if (s.airborneStart == 0) {
                    s.airborneStart = now;
                    s.airborneStartY = to.getY();
                } else if (now - s.airborneStart > flyMillis && to.getY() >= s.airborneStartY - 0.5
                        && now - s.lastMoveFlag >= MOVE_FLAG_COOLDOWN_MILLIS) {
                    s.lastMoveFlag = now;
                    long airborne = now - s.airborneStart;
                    flag(player, FLY, flyCfg, "airborne " + airborne + "ms without support");
                }
            }
        } else {
            s.airborneStart = 0;
        }

        s.lastX = to.getX();
        s.lastY = to.getY();
        s.lastZ = to.getZ();
        s.hasLast = true;
    }

    // ------------------------------------------------------------------ world checks

    /** Handles a successful block break (nuker: too many distinct blocks broken in one server tick). */
    public void handleBlockBreak(Player player, org.bukkit.block.Block block) {
        if (!enabled || !nukerCfg.enabled() || isExemptCombat(player)) return;
        if (breakGuard.active()) return; // synthetic VeinMiner breaks aren't nuking
        // Instant/soft blocks (snow layers, foliage, crops, torches…) legitimately break several per tick when a
        // player sweeps through them, so they must not count toward nuker — only blocks that normally take time do.
        if (block != null && block.getType().getHardness() < nukerMinHardness) return;
        int tick = Bukkit.getCurrentTick();
        State s = state(player.getUniqueId());
        if (tick == s.lastBreakTick) {
            s.breaksThisTick++;
        } else {
            s.lastBreakTick = tick;
            s.breaksThisTick = 1;
        }
        if (s.breaksThisTick > maxPerTick) {
            flag(player, NUKER, nukerCfg, s.breaksThisTick + " blocks in one tick (max " + maxPerTick + ")");
        }
    }

    // ------------------------------------------------------------------ escalation funnel

    private void flag(Player player, String check, CheckCfg cfg, String details) {
        long now = System.currentTimeMillis();
        double vl = tracker.add(player.getUniqueId(), check, 1.0, now);
        switch (ViolationTracker.decide(vl, cfg.alertVl(), cfg.kickVl(), cfg.banVl(), enableAutoBan)) {
            case BAN -> {
                doBan(player, check, details, vl);
                tracker.reset(player.getUniqueId(), check);
            }
            case KICK -> {
                doKick(player, check, details, vl);
                tracker.reset(player.getUniqueId(), check);
            }
            case ALERT -> {
                State s = state(player.getUniqueId());
                Long last = s.lastAlert.get(check);
                if (last == null || now - last >= ALERT_COOLDOWN_MILLIS) {
                    s.lastAlert.put(check, now);
                    alertStaff(player.getName(), check, details, vl);
                }
            }
            case NONE -> { }
        }
    }

    private void alertStaff(String name, String check, String details, double vl) {
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (!staff.hasPermission(ALERT_PERMISSION)) continue;
            messages.send(staff, "watchdog.alert",
                    ph("player", name),
                    ph("check", pretty(check)),
                    ph("vl", Integer.toString((int) Math.round(vl))),
                    ph("details", details));
        }
        plugin.getLogger().info("[Watchdog] " + name + " flagged " + check + " (vl "
                + (int) Math.round(vl) + "): " + details);
        bridge.relayWatchdogAlert(discordChannelId, name, pretty(check), (int) Math.round(vl), details);
    }

    private void doKick(Player player, String check, String details, double vl) {
        player.kick(messages.get("watchdog.kick-screen", ph("check", pretty(check))));
        announceRemoval(player.getName(), "kick", check, details, vl);
    }

    private void doBan(Player player, String check, String details, double vl) {
        String cmd = banCommand.replace("{player}", player.getName()).replace("{check}", check);
        try {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
        } catch (Throwable t) {
            plugin.getLogger().warning("[Watchdog] ban command failed (" + cmd + "): " + t);
        }
        if (player.isOnline()) player.kick(messages.get("watchdog.kick-screen", ph("check", pretty(check))));
        announceRemoval(player.getName(), "ban", check, details, vl);
    }

    private void announceRemoval(String name, String action, String check, String details, double vl) {
        recordRemoval(System.currentTimeMillis());
        if (broadcastRemovals) {
            Bukkit.getServer().broadcast(messages.get("watchdog.removed",
                    ph("player", name), ph("check", pretty(check))));
        }
        plugin.getLogger().info("[Watchdog] " + action.toUpperCase(Locale.ROOT) + " " + name
                + " (" + check + ", vl " + (int) Math.round(vl) + "): " + details);
        // Persist to the audit log (non-high: the dedicated Watchdog Discord channel is the mirror).
        auditLog.record("watchdog-" + action, "Watchdog", null, name, pretty(check) + " — " + details);
        bridge.relayWatchdogPunish(discordChannelId, name, action, pretty(check), details);
    }

    // ------------------------------------------------------------------ stats

    private void recordRemoval(long now) {
        removals.addLast(now);
        pruneRemovals(now);
    }

    private int recentRemovalCount() {
        pruneRemovals(System.currentTimeMillis());
        return removals.size();
    }

    private void pruneRemovals(long now) {
        long window = statsWindowHours * 3600_000L;
        while (!removals.isEmpty() && now - removals.peekFirst() > window) removals.pollFirst();
    }

    // ------------------------------------------------------------------ exemptions

    /** Blanket exemptions for combat/world checks: trusted staff and non-survival modes. */
    private boolean isExemptCombat(Player p) {
        if (p.hasPermission(BYPASS_PERMISSION)) return true;
        GameMode gm = p.getGameMode();
        return gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR;
    }

    /** Blanket exemptions shared by both movement checks (things that legitimately alter motion). */
    private boolean isExemptMovement(Player p) {
        if (p.hasPermission(BYPASS_PERMISSION) || p.isDead()) return true;
        GameMode gm = p.getGameMode();
        if (gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR) return true;
        return p.getAllowFlight() || p.isFlying() || p.isGliding() || p.isRiptiding()
                || p.getVehicle() != null;
    }

    private boolean isSpeedExempt(Player p, Location loc) {
        return inLiquid(loc) || onIce(loc) || has(p, PotionEffectType.DOLPHINS_GRACE);
    }

    private boolean isFlyExempt(Player p, Location loc) {
        return inLiquid(loc) || onClimbable(loc)
                || has(p, PotionEffectType.LEVITATION) || has(p, PotionEffectType.SLOW_FALLING);
    }

    /** Allowed-speed multiplier from the Speed potion (Speed I ≈ +20%). */
    private double speedMultiplier(Player p) {
        PotionEffect eff = p.getPotionEffect(PotionEffectType.SPEED);
        return eff == null ? 1.0 : 1.0 + 0.2 * (eff.getAmplifier() + 1);
    }

    private static boolean has(Player p, PotionEffectType type) {
        return type != null && p.getPotionEffect(type) != null;
    }

    private boolean lowTps() {
        try {
            return Bukkit.getTPS()[0] < minTps;
        } catch (Throwable t) {
            return false;
        }
    }

    /** True if any non-air block sits within ~2 blocks below the player's feet (very lenient → low FP). */
    private static boolean serverSupported(Location loc) {
        World w = loc.getWorld();
        if (w == null) return true;
        int by = (int) Math.floor(loc.getY() - 0.02);
        for (double ox : new double[]{-0.3, 0.3}) {
            for (double oz : new double[]{-0.3, 0.3}) {
                int bx = (int) Math.floor(loc.getX() + ox);
                int bz = (int) Math.floor(loc.getZ() + oz);
                for (int d = 0; d <= 1; d++) {
                    if (!isAir(w.getBlockAt(bx, by - d, bz).getType())) return true;
                }
            }
        }
        return false;
    }

    private static boolean inLiquid(Location loc) {
        World w = loc.getWorld();
        if (w == null) return false;
        int x = loc.getBlockX(), y = loc.getBlockY(), z = loc.getBlockZ();
        return w.getBlockAt(x, y, z).isLiquid() || w.getBlockAt(x, y + 1, z).isLiquid();
    }

    private static boolean onIce(Location loc) {
        World w = loc.getWorld();
        if (w == null) return false;
        int by = (int) Math.floor(loc.getY() - 0.02);
        return ICE.contains(w.getBlockAt(loc.getBlockX(), by, loc.getBlockZ()).getType());
    }

    private static boolean onClimbable(Location loc) {
        World w = loc.getWorld();
        if (w == null) return false;
        return CLIMBABLE.contains(w.getBlockAt(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ()).getType());
    }

    private static boolean isAir(Material m) {
        return m == Material.AIR || m == Material.CAVE_AIR || m == Material.VOID_AIR;
    }

    // ------------------------------------------------------------------ /watchdog command support

    /** A snapshot line of a player's current (decayed) VL per check, for {@code /watchdog check}. */
    public Map<String, Integer> violationSummary(UUID id) {
        long now = System.currentTimeMillis();
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        for (String check : new String[]{REACH, KILLAURA, AUTOCLICK, FLY, SPEED, NUKER}) {
            out.put(check, (int) Math.round(tracker.peek(id, check, now)));
        }
        return out;
    }

    public int recentRemovals() {
        return recentRemovalCount();
    }

    public boolean autoBanEnabled() {
        return enableAutoBan;
    }

    public int statsWindowHours() {
        return statsWindowHours;
    }

    private static String pretty(String check) {
        return switch (check) {
            case REACH -> "Reach";
            case KILLAURA -> "KillAura";
            case AUTOCLICK -> "AutoClicker";
            case FLY -> "Fly";
            case SPEED -> "Speed";
            case NUKER -> "Nuker";
            default -> check;
        };
    }
}
