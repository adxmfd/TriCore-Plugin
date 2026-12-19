package com.tricore.auth;

import com.tricore.audit.AuditLog;
import com.tricore.config.Messages;
import com.tricore.discord.DiscordBot;
import com.tricore.storage.Account;
import com.tricore.storage.AuditEntry;
import com.tricore.storage.LoginPrefs;
import com.tricore.storage.LoginThrottle;
import com.tricore.storage.Storage;
import com.tricore.sync.SyncManager;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import net.kyori.adventure.text.Component;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import static com.tricore.config.Messages.ph;

/**
 * Authentication combining Discord linking with a password login.
 *
 * <p><b>Register</b> ({@code /register}) is Discord-driven: the player gets a one-time code, DMs it to
 * TriCore's bot, and the bot links their Discord account, generates a password, DMs it to them, and
 * auto-logs them in. <b>Login</b> ({@code /login <password>}) then uses that bot-issued password — so
 * returning players can log in even when Discord is unavailable. Players can rotate their password by
 * DMing the bot {@code changepassword <new>} (subject to a strength policy). Sessions are bound to the
 * account (linked Discord ID + password hash), so a reconnect from the same IP inside the window skips
 * the prompt.
 *
 * <p>Threading: the bot handler runs on a JDA thread and may touch the (synchronized) {@link Database}
 * directly; every player-facing / game-state change is bounced onto the main thread. In-memory state
 * uses concurrent collections because {@link #isAuthenticated} is read from the async chat event.
 */
public final class AuthManager {

    private final JavaPlugin plugin;
    private final Storage db;
    private final Messages messages;
    private final FloodgateHook floodgate;
    private final AuditLog audit;
    private volatile DiscordBot discord; // set once, right after construction
    private volatile Consumer<UUID> authCallback = u -> {}; // notified when a player becomes authenticated
    private volatile Consumer<UUID> accountDeletedCallback = u -> {}; // notified when an account is deleted (faction cleanup)
    private volatile SyncManager sync; // cross-server auth-state propagation (P5-3); null / no-op on a single server

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final char[] PASSWORD_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789".toCharArray();

    // ---- config-derived settings (refreshed by reload) ----
    private volatile boolean enabled;          // read cross-thread from the async chat handler
    private int registerTimeoutSeconds;
    private int loginTimeoutSeconds;
    private int maxLoginAttempts;
    private long attemptWindowMillis;
    private long lockoutMillis;          // base lockout duration
    private long lockoutMaxMillis;       // cap when backoff escalates
    private boolean lockoutBackoff;      // escalate lockout duration on repeat offenses
    private int sessionDurationMinutes;
    private boolean ipLoginEnabled;      // IP-based auto-login: remembered IPs authenticate automatically
    private boolean applyBlindness;
    private boolean floodgateAutoLogin;
    private int codeLength;
    private long codeExpiryMillis;
    private int generatedPasswordLength;
    private int codeMaxAttempts;         // failed registration-code DMs before a per-user cooldown
    private int registerCooldownSeconds; // between /register invocations
    private int forgotCooldownSeconds;   // between /forgotpassword invocations (the reset is impactful)
    private int altThreshold;            // alert staff when > N accounts share an IP (0 = off)
    private boolean trustedIpEnabled;    // P2-6: gate 2FA on a per-account trusted-IP set instead of just lastIp
    // ---- dynamic per-IP protection (temporary blocks; in-memory) ----
    private boolean ipProtEnabled;
    private boolean takeoverEnabled;
    private long reclaimWindowMillis;    // victim must reclaim within this to flag the aggressor
    private long takeoverBlockMillis;    // block the aggressor for this long on its next attempt
    private long flagWindowMillis;       // how long the aggressor stays flagged after a reclaim
    private boolean postLogoutBfEnabled;
    private int postLogoutMaxFails;      // failed passwords from one IP (post-logout) before a block
    private long postLogoutBlockMillis;  // block duration for the post-logout brute-force rule
    // ---- 2FA (Discord approval for logins) ----
    private volatile boolean twoFactorEnabled;
    private boolean twoFactorAlways;     // true = every login; false = only new IPs
    private int twoFactorTimeoutSeconds;
    private long twoFactorTimeoutMillis;
    private boolean twoFactorFailOpen;   // when the bot is down: true = allow login, false = deny
    private String twoFactorPrompt;      // DM text (plain, {ip} substituted)
    // ---- role-gated registration (P4-6) ----
    private Set<String> requireRoleIds = Set.of(); // if non-empty, /register requires one of these Discord roles
    private boolean requireRoleFailOpen;           // allow registration when member roles can't be verified
    // Discord DM reply templates (plain text — these go to Discord, not through MiniMessage).
    private String dmInvalidCode;
    private String dmRegistered;
    private String dmAlreadyLinked;
    private String dmAlreadyRegistered;
    private String dmChangeUsage;
    private String dmChangeSuccess;
    private String dmChangeNoAccount;
    private String dmPasswordPolicy;
    private String dmReset;
    private String dmCodeThrottled;
    private String dmLinked;
    private String dmRequireRole;

    // ---- live per-player state ----
    private final Map<UUID, Account> accounts = new ConcurrentHashMap<>();        // cached DB rows
    private final Set<UUID> authenticated = ConcurrentHashMap.newKeySet();        // logged-in players
    private final Set<UUID> loginInProgress = ConcurrentHashMap.newKeySet();      // serialize concurrent /login per account
    private final Map<UUID, BukkitTask> timeoutTasks = new ConcurrentHashMap<>(); // register/login kick timers
    private final Set<UUID> unregisterConfirm = ConcurrentHashMap.newKeySet();    // pending /unregister confirm
    // Outstanding registration codes, indexed both ways so re-running /register replaces the old code.
    private final Map<String, Pending> pendingByCode = new ConcurrentHashMap<>();
    private final Map<UUID, String> pendingByUuid = new ConcurrentHashMap<>();
    // Pending Discord 2FA approvals, keyed by the linked Discord user id.
    private final Map<String, Pending2fa> pending2fa = new ConcurrentHashMap<>();
    // Per-Discord-user registration-code attempt throttle: id -> {failCount, windowStart}.
    private final Map<String, long[]> codeAttempts = new ConcurrentHashMap<>();
    // Per-player /register cooldown (epoch millis until which they may not request a new code).
    private final Map<UUID, Long> registerCooldownUntil = new ConcurrentHashMap<>();
    private final Map<UUID, Long> forgotCooldownUntil = new ConcurrentHashMap<>();
    private BukkitTask sweepTask; // periodic expiry sweep of pending codes/approvals

    // ---- dynamic IP-protection state (takeover-reclaim + post-logout brute force) ----
    // Per-account access history. Kept even after the player disconnects (so a takeover/kick doesn't erase
    // who was last here); bounded by the number of distinct accounts that have authed since start.
    private final Map<UUID, Access> access = new ConcurrentHashMap<>();
    // Temporary per-IP blocks: ip -> epoch millis the block expires. Consulted at PlayerLoginEvent.
    private final Map<String, Long> ipBlocks = new ConcurrentHashMap<>();

    /** Mutable per-account access history; guard multi-field reads/writes by synchronizing on the instance. */
    private static final class Access {
        String lastAuthedIp;      // IP that last successfully authenticated on this account
        long lastAuthedTime;
        String aggressorIp;       // IP that took over the account from the victim
        String victimIp;          // IP that was displaced by the aggressor
        long takeoverTime;        // when the aggressor took over
        String flaggedIp;         // aggressor flagged for a block after the victim reclaimed
        long flagUntil;           // the flag is live until this epoch-millis
        long logoutTime;          // when the account was last logged out (0 = not in a post-logout window)
        final Map<String, Integer> postLogoutFails = new HashMap<>(); // ip -> failed passwords since logout
    }

    public AuthManager(JavaPlugin plugin, Storage db, Messages messages, FloodgateHook floodgate, AuditLog audit) {
        this.plugin = plugin;
        this.db = db;
        this.messages = messages;
        this.floodgate = floodgate;
        this.audit = audit;
        reload();
    }

    /** Injected once by the main class after the bot is constructed (avoids a constructor cycle). */
    public void setDiscordBot(DiscordBot discord) {
        this.discord = discord;
    }

    public void reload() {
        var c = plugin.getConfig();
        enabled = c.getBoolean("auth.enabled", true);
        registerTimeoutSeconds = c.getInt("auth.register-timeout-seconds", 120);
        loginTimeoutSeconds = c.getInt("auth.login-timeout-seconds", 120);
        maxLoginAttempts = c.getInt("auth.max-login-attempts", 5);
        attemptWindowMillis = Math.max(1, c.getInt("auth.attempt-window-minutes", 10)) * 60_000L;
        lockoutMillis = Math.max(1, c.getInt("auth.lockout-minutes", 15)) * 60_000L;
        lockoutMaxMillis = Math.max(1, c.getInt("auth.lockout-max-minutes", 1440)) * 60_000L;
        lockoutBackoff = c.getBoolean("auth.lockout-backoff", true);
        sessionDurationMinutes = c.getInt("auth.session-duration-minutes", 180); // 3 hours
        ipLoginEnabled = c.getBoolean("auth.ip-login.enabled", true); // remembered IPs auto-authenticate
        applyBlindness = c.getBoolean("auth.restrictions.apply-blindness", true);
        floodgateAutoLogin = c.getBoolean("floodgate.auto-login", true);
        codeLength = Math.max(4, c.getInt("discord.code-length", 6));
        codeExpiryMillis = Math.max(30, c.getInt("discord.code-expiry-seconds", 300)) * 1000L;
        generatedPasswordLength = Math.max(8, c.getInt("discord.generated-password-length", 16));
        codeMaxAttempts = c.getInt("discord.code-max-attempts", 5);
        registerCooldownSeconds = Math.max(0, c.getInt("auth.register-cooldown-seconds", 30));
        forgotCooldownSeconds = Math.max(0, c.getInt("auth.forgot-cooldown-seconds", 300));
        altThreshold = c.getInt("auth.alt-threshold", 0);
        trustedIpEnabled = c.getBoolean("auth.trusted-ip.enabled", true);
        ipProtEnabled = c.getBoolean("auth.ip-protection.enabled", true);
        takeoverEnabled = c.getBoolean("auth.ip-protection.takeover-reclaim.enabled", true);
        reclaimWindowMillis = Math.max(1, c.getInt("auth.ip-protection.takeover-reclaim.reclaim-window-seconds", 60)) * 1000L;
        takeoverBlockMillis = Math.max(1, c.getInt("auth.ip-protection.takeover-reclaim.block-minutes", 5)) * 60_000L;
        flagWindowMillis = takeoverBlockMillis; // aggressor stays flagged as long as the block would last
        postLogoutBfEnabled = c.getBoolean("auth.ip-protection.post-logout-bruteforce.enabled", true);
        postLogoutMaxFails = Math.max(1, c.getInt("auth.ip-protection.post-logout-bruteforce.max-fails", 3));
        postLogoutBlockMillis = Math.max(1, c.getInt("auth.ip-protection.post-logout-bruteforce.block-minutes", 20)) * 60_000L;
        twoFactorEnabled = c.getBoolean("discord.2fa.enabled", false);
        twoFactorAlways = "always".equalsIgnoreCase(c.getString("discord.2fa.mode", "new-ip"));
        twoFactorTimeoutSeconds = Math.max(15, c.getInt("discord.2fa.timeout-seconds", 120));
        twoFactorTimeoutMillis = twoFactorTimeoutSeconds * 1000L;
        twoFactorFailOpen = c.getBoolean("discord.2fa.fail-open", true);
        twoFactorPrompt = c.getString("discord.2fa.dm-prompt",
                "A login to your Minecraft account was requested from IP {ip}. Reply YES to approve or NO to deny.");
        requireRoleIds = Set.copyOf(c.getStringList("discord.require-role-ids"));
        requireRoleFailOpen = c.getBoolean("discord.require-role-fail-open", true);

        dmInvalidCode = c.getString("discord.messages.invalid-code",
                "That code is invalid or has expired. Run /register in-game for a new one.");
        dmRegistered = c.getString("discord.messages.registered",
                "You're registered and logged in! Your password is: {password}\nLog in in-game with /login <password>.");
        dmAlreadyLinked = c.getString("discord.messages.already-linked",
                "This Discord account is already linked to a different player.");
        dmAlreadyRegistered = c.getString("discord.messages.already-registered",
                "That account is already registered. Log in in-game with /login <password>.");
        dmChangeUsage = c.getString("discord.messages.change-usage",
                "Usage: changepassword <newPassword>");
        dmChangeSuccess = c.getString("discord.messages.change-success",
                "Your password has been changed. Use it in-game with /login <password>.");
        dmChangeNoAccount = c.getString("discord.messages.change-no-account",
                "You don't have a linked account yet. Register in-game with /register first.");
        dmPasswordPolicy = c.getString("discord.messages.password-policy",
                "Password must be at least 7 characters and include a number, a symbol, and a capital letter.");
        dmReset = c.getString("discord.messages.reset",
                "Your password has been reset to: {password}\nLog in in-game with /login <password>.");
        dmCodeThrottled = c.getString("discord.messages.code-throttled",
                "Too many invalid codes. Please wait a bit, then run /register in-game for a fresh code.");
        dmLinked = c.getString("discord.messages.linked",
                "Your Discord is now linked to your Minecraft account.");
        dmRequireRole = c.getString("discord.messages.require-role",
                "You don't have the required Discord role to register on this server.");
    }

    /** Injects the callback fired when a player becomes authenticated (used to trigger role sync). */
    public void setAuthCallback(Consumer<UUID> authCallback) {
        this.authCallback = authCallback;
    }

    /** Injects the callback fired when an account is deleted (used to clean up faction membership). */
    public void setAccountDeletedCallback(Consumer<UUID> accountDeletedCallback) {
        this.accountDeletedCallback = accountDeletedCallback;
    }

    /** Injects the cross-server sync manager so auth state (login/logout/unregister) propagates (P5-3). */
    public void setSyncManager(SyncManager sync) {
        this.sync = sync;
    }

    private void onAccountDeleted(UUID uuid) {
        try {
            accountDeletedCallback.accept(uuid);
        } catch (Throwable ignored) {
            // faction cleanup must never break account deletion
        }
    }

    private void onAuthenticated(UUID uuid) {
        try {
            authCallback.accept(uuid);
        } catch (Throwable ignored) {
            // a role-sync hook must never break auth
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isAuthenticated(Player player) {
        return isAuthenticated(player.getUniqueId());
    }

    public boolean isAuthenticated(UUID uuid) {
        return authenticated.contains(uuid);
    }

    // ------------------------------------------------------------------ join / quit

    /**
     * Decides what happens on connect: nothing if auth is disabled, an instant pass for verified
     * Bedrock players, a silent session restore for returning players from the same IP, otherwise a
     * lockdown that prompts to log in (registered) or register (new).
     */
    public void handleJoin(Player player) {
        UUID uuid = player.getUniqueId();
        if (!enabled) {
            authenticated.add(uuid);
            return;
        }
        // Bedrock (Floodgate) players are already platform-authenticated by Xbox Live, so auth ignores
        // them entirely — done SYNCHRONOUSLY, before the async account load, so no restriction is ever
        // applied to them (not even during the load window).
        if (floodgateAutoLogin && floodgate.isEnabled() && floodgate.isBedrock(uuid)) {
            authenticated.add(uuid);
            clearRestrictions(player);
            messages.send(player, "auth.floodgate-autologin");
            ensureBedrockAccount(player);
            onAuthenticated(uuid);
            return;
        }
        final String ip = ipOf(player);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Account account = db.loadAccount(uuid);
            // Resolve session validity off the main thread (indexed lookup) so the join tick stays cheap.
            boolean sessionOk = account != null && sessionDurationMinutes > 0
                    && db.sessionValid(uuid, ip, System.currentTimeMillis());
            // IP-based auto-login: this account remembers this IP and hasn't opted out.
            boolean ipOk = account != null && ipLoginEnabled
                    && db.loadLoginPrefs(uuid).rememberIp() && db.isLoginIp(uuid, ip);
            Bukkit.getScheduler().runTask(plugin, () -> finishJoin(player, ip, account, sessionOk, ipOk));
        });
    }

    /** Makes sure a Floodgate player has a backing account (created lazily, off the main thread). */
    private void ensureBedrockAccount(Player player) {
        UUID uuid = player.getUniqueId();
        String ip = ipOf(player);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Account account = db.loadAccount(uuid);
            if (account == null) {
                account = new Account(uuid, player.getName(),
                        PasswordHasher.hash(generatedPassword()), null, false, ip, ip, System.currentTimeMillis());
                db.saveAccount(account);
            }
            Account loaded = account;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) accounts.put(uuid, loaded);
            });
        });
    }

    private void finishJoin(Player player, String ip, Account account, boolean sessionOk, boolean ipOk) {
        if (!player.isOnline()) return;
        UUID uuid = player.getUniqueId();
        if (account != null) accounts.put(uuid, account);
        // (Bedrock/Floodgate players are handled synchronously in handleJoin and never reach here.)

        // 1) Admin force-registered / auto-login accounts (e.g. an AI bot) skip auth entirely.
        if (account != null && account.autoLogin()) {
            authenticated.add(uuid);
            clearRestrictions(player);
            onAuthenticated(uuid);
            return;
        }

        // 2) IP-based auto-login: a remembered IP authenticates the player with no password (opt-out via
        //    /loginwithip). Like a session restore, this bypasses the password prompt permanently for that IP.
        if (account != null && ipOk) {
            authenticated.add(uuid);
            clearRestrictions(player);
            audit.record("ip-autologin", account.name(), ip, account.name(), null);
            messages.send(player, "auth.ip-login-restored");
            onAuthSuccess(uuid, account.name(), ip);
            onAuthenticated(uuid);
            return;
        }

        // 3) Returning player whose managed session is still valid (non-revoked, unexpired, same IP).
        if (account != null && sessionOk) {
            authenticated.add(uuid);
            clearRestrictions(player);
            audit.record("session-restore", account.name(), ip, account.name(), null);
            messages.send(player, "auth.session-restored");
            onAuthSuccess(uuid, account.name(), ip); // a reclaim can complete via a restored session too
            onAuthenticated(uuid);
            return;
        }

        // 4) Otherwise: lock down and prompt to log in (registered) or register (new).
        applyRestrictions(player);
        if (account != null) {
            messages.send(player, "auth.prompt-login");
            startTimeout(player, true);
        } else {
            messages.send(player, "auth.prompt-register");
            startTimeout(player, false);
        }
    }

    public void handleQuit(Player player) {
        UUID uuid = player.getUniqueId();
        cancelTimeout(uuid);
        authenticated.remove(uuid);
        accounts.remove(uuid);
        unregisterConfirm.remove(uuid);
        clearPending(uuid);
        cancelPending2fa(uuid); // a disconnect must invalidate any pending Discord approval + its timer
        loginInProgress.remove(uuid);
    }

    // ------------------------------------------------------------------ cross-server inbound (P5-3)

    /**
     * Applies auth state received from another backend over the sync channel. All run on the main thread
     * (plugin messages are delivered there) and only act on a player who happens to be online here — the
     * shared {@code sessions} table remains the primary cross-server auth carrier; these keep in-memory
     * state coherent so a logout/unregister elsewhere takes effect immediately on this server too.
     */
    public void applyRemoteAuthed(UUID uuid) {
        if (!enabled) return;
        Player p = Bukkit.getPlayer(uuid);
        if (p == null || !p.isOnline() || isAuthenticated(uuid)) return;
        authenticated.add(uuid);
        cancelTimeout(uuid);
        clearRestrictions(p);
    }

    public void applyRemoteLogout(UUID uuid) {
        authenticated.remove(uuid);
        Player p = Bukkit.getPlayer(uuid);
        if (enabled && p != null && p.isOnline()) {
            applyRestrictions(p);
            messages.send(p, "auth.prompt-login");
            startTimeout(p, true);
        }
    }

    public void applyRemoteUnregister(UUID uuid) {
        accounts.remove(uuid);
        authenticated.remove(uuid);
        Player p = Bukkit.getPlayer(uuid);
        if (enabled && p != null && p.isOnline()) {
            applyRestrictions(p);
            messages.send(p, "auth.prompt-register");
            startTimeout(p, false);
        }
    }

    /** Cancels and drops any pending 2FA approval for a player (called on quit so it can't be reused). */
    private void cancelPending2fa(UUID uuid) {
        pending2fa.values().removeIf(p -> {
            if (p.uuid().equals(uuid)) {
                if (p.timeout() != null) p.timeout().cancel();
                return true;
            }
            return false;
        });
    }

    // ------------------------------------------------------------------ register (Discord) / login (password)

    /** Starts the Discord registration flow (issues a code to DM the bot). */
    public void register(Player player) {
        UUID uuid = player.getUniqueId();
        if (isAuthenticated(uuid)) {
            messages.send(player, "auth.already-registered");
            return;
        }
        if (registerCooldownSeconds > 0) {
            long now = System.currentTimeMillis();
            long until = registerCooldownUntil.getOrDefault(uuid, 0L);
            if (now < until) {
                messages.send(player, "auth.register-cooldown", ph("time", Long.toString((until - now + 999) / 1000)));
                return;
            }
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Account account = db.loadAccount(uuid);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                if (account != null && account.discordId() != null) {
                    messages.send(player, "auth.already-registered");
                    return;
                }
                beginRegisterFlow(player);
            });
        });
    }

    /**
     * Verifies the bot-issued password and logs the player in. Discord is NOT required for this. Failed
     * attempts feed a persisted per-account+IP lockout (survives reconnects), so brute forcing can't be
     * reset by rejoining. {@code max-login-attempts <= 0} disables the lockout (unlimited attempts).
     */
    public void login(Player player, String password) {
        UUID uuid = player.getUniqueId();
        if (isAuthenticated(uuid)) {
            messages.send(player, "auth.already-logged-in");
            return;
        }
        final String ip = ipOf(player);
        // Capture permission on the main thread. tricore.auth.bypass.lockout exempts a player from the
        // brute-force lockout entirely (both the check and the recording of failures).
        final boolean lockoutOn = maxLoginAttempts > 0 && !player.hasPermission("tricore.auth.bypass.lockout");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            // Serialize the check -> verify -> record sequence per account. Without this, a burst of
            // /login tasks would all read "not locked" before any records a failure (the PBKDF2 verify
            // is deliberately slow), letting an attacker slip more guesses past the lockout than allowed.
            if (!loginInProgress.add(uuid)) return; // another /login for this account is mid-flight
            try {
                Account account = db.loadAccount(uuid);
                if (account == null) {
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (player.isOnline()) messages.send(player, "auth.not-registered");
                    });
                    return;
                }
                long now = System.currentTimeMillis();

                // Refuse (without even verifying) while this account+IP is locked out.
                if (lockoutOn) {
                    long lockedUntil = db.loginLockedUntil(uuid, ip, now);
                    if (lockedUntil > now) {
                        long minutes = minutesUntil(lockedUntil, now);
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            if (player.isOnline()) {
                                messages.send(player, "auth.locked-out", ph("time", Long.toString(minutes)));
                            }
                        });
                        return;
                    }
                }

                boolean ok = PasswordHasher.verify(password, account.passwordHash());
                if (ok) {
                    db.clearLoginAttempts(uuid);
                    // Discord approval (2FA) before authenticating: for a linked account, when configured
                    // for every login or when this IP is not one the account has been verified from before.
                    // P2-6: with trusted-IP pinning on, "new IP" means "not in the account's trusted set"
                    // (stronger than the old bare lastIp comparison, which only remembered one address).
                    boolean newIp = trustedIpEnabled
                            ? !db.isTrustedIp(uuid, ip)
                            : (account.lastIp() == null || !account.lastIp().equals(ip));
                    boolean require2fa = twoFactorEnabled && account.discordId() != null && (twoFactorAlways || newIp);
                    if (require2fa) {
                        DiscordBot d = discord;
                        if (d == null || !d.isReady()) {
                            if (twoFactorFailOpen) {
                                completeLogin(player, account, ip, now); // degrade gracefully when the bot is down
                            } else {
                                audit.record("2fa-unavailable", account.name(), ip, account.name(), "bot down (fail-closed)", true);
                                Bukkit.getScheduler().runTask(plugin, () -> {
                                    if (player.isOnline()) player.kick(messages.get("auth.2fa-unavailable"));
                                });
                            }
                            return;
                        }
                        beginTwoFactor(player, account, ip);
                        return;
                    }
                    completeLogin(player, account, ip, now);
                    return;
                }

                // Wrong password.
                if (!lockoutOn) {
                    audit.record("login-fail", account.name(), ip, account.name(), null);
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (player.isOnline()) messages.send(player, "auth.wrong-password", ph("attempts", "∞"));
                    });
                    return;
                }
                LoginThrottle throttle = db.recordFailedLogin(uuid, ip, now, attemptWindowMillis,
                        maxLoginAttempts, lockoutMillis, lockoutMaxMillis, lockoutBackoff);
                if (throttle.locked()) {
                    audit.record("lockout", account.name(), ip, account.name(),
                            "locked " + minutesUntil(throttle.lockedUntil(), now) + "m", true);
                } else {
                    audit.record("login-fail", account.name(), ip, account.name(), throttle.remaining() + " left");
                }
                // Post-logout brute-force rule: N fails from one IP after a logout → temp-block the IP.
                boolean ipBlocked = onLoginFailure(uuid, account.name(), ip);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!player.isOnline()) return;
                    if (ipBlocked) {
                        player.kick(messages.get("auth.ip-temp-blocked",
                                ph("time", Long.toString(postLogoutBlockMillis / 60_000L))));
                    } else if (throttle.locked()) {
                        player.kick(messages.get("auth.kick-too-many-attempts"));
                    } else {
                        messages.send(player, "auth.wrong-password", ph("attempts", Integer.toString(throttle.remaining())));
                    }
                });
            } finally {
                loginInProgress.remove(uuid);
            }
        });
    }

    /** Whole minutes remaining until {@code until} (at least 1, so "0 minutes" never shows). */
    private static long minutesUntil(long until, long now) {
        return Math.max(1, (until - now + 59_999) / 60_000);
    }

    /**
     * Finalises a successful login: updates the account's last IP/login, opens a managed session,
     * audits, checks for alt accounts sharing the IP, and marks the player authenticated on the main
     * thread. Safe to call from either an async task or the main thread.
     */
    private void completeLogin(Player player, Account account, String ip, long now) {
        UUID uuid = player.getUniqueId();
        account.lastIp(ip);
        account.lastLogin(now);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            db.saveAccount(account);
            if (sessionDurationMinutes > 0) {
                db.saveSession(uuid, ip, now, now + sessionDurationMinutes * 60_000L);
            }
            if (trustedIpEnabled) db.addTrustedIp(uuid, ip); // this IP is now trusted (skips 2FA next time)
            rememberFirstIp(uuid, ip); // IP-based auto-login: remember the very first login IP (one-shot)
            checkAltAccounts(account.name(), ip); // after save, so the query includes this login's IP
        });
        audit.record("login-success", account.name(), ip, account.name(), null);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) return;
            accounts.put(uuid, account);
            authenticated.add(uuid);
            cancelTimeout(uuid);
            clearRestrictions(player);
            messages.send(player, "auth.login-success");
            onAuthSuccess(uuid, account.name(), ip); // takeover-reclaim / post-logout tracking
            onAuthenticated(uuid);
            SyncManager s = sync;
            if (s != null) s.publishAuth("AUTHED", uuid); // trust this player on other backends (P5-3)
        });
    }

    /**
     * IP-based auto-login: on the very first successful authentication (login or registration), remember the
     * connecting IP so future joins from it authenticate automatically. One-shot — once an account has been
     * initialised (or the player manages IPs manually), new IPs are NOT auto-remembered; they must be added
     * via the Discord DM {@code addip}. Respects the per-account {@code remember_ip} opt-out. Runs on a DB thread.
     */
    private void rememberFirstIp(UUID uuid, String ip) {
        if (!ipLoginEnabled || ip == null || ip.isBlank()) return;
        LoginPrefs prefs = db.loadLoginPrefs(uuid);
        if (!prefs.rememberIp() || prefs.ipInitialized()) return;
        db.addLoginIp(uuid, ip);
        db.saveLoginPrefs(uuid, true, true); // mark initialised so later new IPs aren't auto-saved
    }

    /** Alerts staff (in-game + audit/security channel) when more than {@code alt-threshold} accounts share an IP. */
    private void checkAltAccounts(String name, String ip) {
        if (altThreshold <= 0 || ip == null || ip.isBlank()) return;
        java.util.List<String> names = db.namesWithLastIp(ip);
        if (names.size() <= altThreshold) return;
        String joined = String.join(", ", names);
        audit.record("alt-alert", name, ip, name, names.size() + " accounts share this IP: " + joined, true);
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (Player staff : Bukkit.getOnlinePlayers()) {
                if (staff.hasPermission("tricore.auth.alerts")) {
                    messages.send(staff, "auth.alt-alert", ph("player", name), ph("ip", ip),
                            ph("count", Integer.toString(names.size())), ph("players", joined));
                }
            }
        });
    }

    // ================================================================= dynamic IP protection
    //  Two rules, both enforced via short-lived per-IP blocks screened at PlayerLoginEvent:
    //   1) Account-takeover reclaim — a new IP takes an account over (kicking the original), the original
    //      reclaims within the window, and the takeover IP's next attempt is blocked.
    //   2) Post-logout brute force — after a logout, N failed passwords from one IP block that IP.

    private Access accessOf(UUID uuid) {
        return access.computeIfAbsent(uuid, k -> new Access());
    }

    /** Adds/extends a temporary block for {@code ip} until {@code until} (epoch millis). */
    public void blockIp(String ip, long until) {
        if (ip == null || ip.isBlank()) return;
        ipBlocks.merge(ip, until, Math::max);
    }

    /** @return epoch millis this IP is blocked until, or 0 if not blocked (expired entries are pruned). */
    public long ipBlockedUntil(String ip) {
        if (ip == null) return 0L;
        Long until = ipBlocks.get(ip);
        if (until == null) return 0L;
        if (until <= System.currentTimeMillis()) {
            ipBlocks.remove(ip, until);
            return 0L;
        }
        return until;
    }

    /**
     * Records a successful authentication of {@code uuid} from {@code ip} and updates takeover/reclaim
     * state. Called on the main thread from {@code completeLogin} and the session-restore path.
     */
    private void onAuthSuccess(UUID uuid, String name, String ip) {
        if (!ipProtEnabled || ip == null || ip.isBlank()) return;
        long now = System.currentTimeMillis();
        Access a = accessOf(uuid);
        synchronized (a) {
            // A successful auth ends any post-logout vulnerable window.
            a.logoutTime = 0L;
            a.postLogoutFails.clear();

            String prev = a.lastAuthedIp;
            if (takeoverEnabled && prev != null && !prev.equals(ip)) {
                boolean reclaim = ip.equals(a.victimIp) && a.aggressorIp != null
                        && a.aggressorIp.equals(prev) && now - a.takeoverTime <= reclaimWindowMillis;
                if (reclaim) {
                    // The displaced original IP has returned in time — flag the aggressor for its next try.
                    a.flaggedIp = a.aggressorIp;
                    a.flagUntil = now + flagWindowMillis;
                    a.aggressorIp = null;
                    a.victimIp = null;
                    audit.record("takeover-reclaim", name, ip, name,
                            "reclaimed from " + prev + "; flagged " + a.flaggedIp, true);
                } else {
                    // A different IP has taken this account over from the previous holder.
                    a.victimIp = prev;
                    a.aggressorIp = ip;
                    a.takeoverTime = now;
                }
            }
            a.lastAuthedIp = ip;
            a.lastAuthedTime = now;
        }
    }

    /**
     * Records a failed password for {@code uuid} from {@code ip}. Called on the async login task.
     * @return true if this failure just tripped a post-logout IP block (caller should kick with the block message).
     */
    private boolean onLoginFailure(UUID uuid, String name, String ip) {
        if (!ipProtEnabled || !postLogoutBfEnabled || ip == null || ip.isBlank()) return false;
        Access a = accessOf(uuid);
        synchronized (a) {
            if (a.logoutTime <= 0) return false; // only counts while the account is in a post-logout window
            int n = a.postLogoutFails.merge(ip, 1, Integer::sum);
            if (n < postLogoutMaxFails) return false;
            a.postLogoutFails.remove(ip);
        }
        blockIp(ip, System.currentTimeMillis() + postLogoutBlockMillis);
        audit.record("post-logout-block", name, ip, name,
                "blocked " + (postLogoutBlockMillis / 60_000L) + "m after " + postLogoutMaxFails + " fails", true);
        return true;
    }

    /** Marks {@code uuid} as freshly logged out, opening the post-logout brute-force window. */
    private void onLogout(UUID uuid) {
        if (!ipProtEnabled || !postLogoutBfEnabled) return;
        Access a = accessOf(uuid);
        synchronized (a) {
            a.logoutTime = System.currentTimeMillis();
            a.postLogoutFails.clear();
        }
    }

    /**
     * Screens an incoming connection (called from {@code PlayerLoginEvent}). Returns a kick component when
     * the connection must be refused — either the IP is under a temporary block, or it is the flagged
     * aggressor from a recent account takeover returning to the scene (which also arms the block so that
     * refusing here prevents it from kicking the reclaimed owner again).
     */
    public Component screenLogin(UUID uuid, String name, String ip) {
        if (!enabled || !ipProtEnabled || ip == null || ip.isBlank()) return null;
        long now = System.currentTimeMillis();

        long until = ipBlockedUntil(ip);
        if (until > now) {
            return messages.get("auth.ip-temp-blocked", ph("time", Long.toString(minutesUntil(until, now))));
        }

        if (takeoverEnabled) {
            Access a = access.get(uuid);
            if (a != null) {
                boolean trip = false;
                synchronized (a) {
                    if (a.flaggedIp != null && a.flaggedIp.equals(ip) && now < a.flagUntil) {
                        a.flaggedIp = null;
                        a.flagUntil = 0L;
                        trip = true;
                    }
                }
                if (trip) {
                    blockIp(ip, now + takeoverBlockMillis);
                    audit.record("takeover-block", name, ip, name,
                            "aggressor re-attempt blocked " + (takeoverBlockMillis / 60_000L) + "m", true);
                    return messages.get("auth.ip-temp-blocked",
                            ph("time", Long.toString(takeoverBlockMillis / 60_000L)));
                }
            }
        }
        return null;
    }

    /** Sends the Discord approval DM and registers a pending 2FA request with a timeout. */
    private void beginTwoFactor(Player player, Account account, String ip) {
        UUID uuid = player.getUniqueId();
        String discordId = account.discordId();
        audit.record("2fa-requested", account.name(), ip, account.name(), null);
        DiscordBot d = discord;
        if (d != null) d.dmUser(discordId, twoFactorPrompt.replace("{ip}", ip == null ? "?" : ip));
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) return;
            cancelTimeout(uuid); // the 2FA timeout governs now, not the login-prompt timeout
            // Supersede any earlier pending approval for this Discord id (repeat /login), cancelling its
            // orphaned timer so it can't later remove the newer entry and kick the live session.
            Pending2fa prev = pending2fa.remove(discordId);
            if (prev != null && prev.timeout() != null) prev.timeout().cancel();
            BukkitTask timeout = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                Pending2fa p = pending2fa.remove(discordId);
                if (p == null) return; // already resolved
                audit.record("2fa-timeout", account.name(), ip, account.name(), null, true);
                if (player.isOnline() && !isAuthenticated(uuid)) {
                    player.kick(messages.get("auth.2fa-timeout"));
                }
            }, twoFactorTimeoutSeconds * 20L);
            // Bind to THIS Player instance: a reconnect is a new object, so a stale approval can never
            // authenticate a different holder of the same (offline) UUID.
            pending2fa.put(discordId,
                    new Pending2fa(uuid, player, ip, account, System.currentTimeMillis() + twoFactorTimeoutMillis, timeout));
            messages.send(player, "auth.2fa-pending");
        });
    }

    /** Resolves a pending 2FA approval from the linked user's DM reply. */
    private void resolveTwoFactor(Pending2fa p, boolean approved, Consumer<String> reply) {
        reply.accept(approved ? "✅ Login approved." : "🚫 Login denied.");
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.timeout() != null) p.timeout().cancel();
            // Use the exact Player that entered the password; a reconnected/other session is a different
            // object (and would be offline here), so the approval can only complete its own login.
            Player player = p.player();
            if (player == null || !player.isOnline() || isAuthenticated(p.uuid())) return;
            if (approved) {
                audit.record("2fa-approved", p.account().name(), p.ip(), p.account().name(), null);
                completeLogin(player, p.account(), p.ip(), System.currentTimeMillis());
            } else {
                audit.record("2fa-denied", p.account().name(), p.ip(), p.account().name(), null, true);
                player.kick(messages.get("auth.2fa-denied-kick"));
            }
        });
    }

    /** Issues a one-time registration code and tells the player to DM it to the bot. Main thread. */
    private void beginRegisterFlow(Player player) {
        if (discord == null || !discord.isReady()) {
            messages.send(player, "auth.discord-unavailable");
            return; // no kick timeout: it isn't the player's fault Discord is down
        }
        String code = newCode(player.getUniqueId(), player.getName(), false);
        if (registerCooldownSeconds > 0) {
            registerCooldownUntil.put(player.getUniqueId(), System.currentTimeMillis() + registerCooldownSeconds * 1000L);
        }
        messages.send(player, "auth.register-code", ph("code", code), ph("bot", discord.botName()));
        startTimeout(player, false);
    }

    // ------------------------------------------------------------------ link / unlink (P4-1)

    /**
     * {@code /link}: issues a one-time code an already-registered player DMs to the bot to attach a
     * Discord account — WITHOUT rotating the password (unlike /register). Lets Floodgate/force-registered
     * and pre-Discord accounts (discordId == null) gain a link, which role-sync and 2FA need.
     */
    public void linkAccount(Player player) {
        UUID uuid = player.getUniqueId();
        if (!isAuthenticated(uuid)) {
            messages.send(player, "auth.not-logged-in");
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Account account = db.loadAccount(uuid);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!player.isOnline()) return;
                if (account == null) {
                    messages.send(player, "auth.not-registered");
                    return;
                }
                if (account.discordId() != null) {
                    messages.send(player, "auth.link-already");
                    return;
                }
                if (discord == null || !discord.isReady()) {
                    messages.send(player, "auth.discord-unavailable");
                    return;
                }
                String code = newCode(uuid, player.getName(), true);
                messages.send(player, "auth.link-code", ph("code", code), ph("bot", discord.botName()));
            });
        });
    }

    /** {@code /unlink}: clears the account's linked Discord id (does not touch the password). */
    public void unlink(Player player) {
        UUID uuid = player.getUniqueId();
        if (!isAuthenticated(uuid)) {
            messages.send(player, "auth.not-logged-in");
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Account account = db.loadAccount(uuid);
            if (account == null || account.discordId() == null) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) messages.send(player, "auth.link-none");
                });
                return;
            }
            account.discordId(null);
            db.saveAccount(account);
            audit.record("unlink", player.getName(), ipOf(player), account.name(), null, true);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (accounts.containsKey(uuid)) accounts.put(uuid, account);
                if (player.isOnline()) messages.send(player, "auth.unlinked");
            });
        });
    }

    /** Handles a link code DMed to the bot: attaches {@code discordId} to the account (no password change). */
    private void handleLinkDm(String discordId, Pending pending, Consumer<String> reply) {
        UUID existingLink = db.lookupUuidByDiscordId(discordId);
        if (existingLink != null && !existingLink.equals(pending.uuid)) {
            reply.accept(dmAlreadyLinked);
            return;
        }
        Account account = db.loadAccount(pending.uuid);
        if (account == null) {
            reply.accept(dmChangeNoAccount);
            return;
        }
        if (account.discordId() != null) {
            reply.accept(dmAlreadyRegistered);
            return;
        }
        account.discordId(discordId);
        db.saveAccount(account);
        audit.record("link", account.name(), null, account.name(), "via Discord DM", true);
        audit.staffNotice("🔗 New Discord link: **" + account.name() + "**");
        reply.accept(dmLinked);
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayer(pending.uuid);
            if (player != null && player.isOnline()) {
                accounts.put(pending.uuid, account);
                messages.send(player, "auth.linked");
            }
        });
    }

    // ------------------------------------------------------------------ Discord DM handling (bot side)

    /**
     * Bot callback: a player DMed {@code content} from Discord user {@code userId}. Handles the
     * {@code changepassword} command and otherwise treats the message as a registration code. Runs on a
     * JDA thread; DB reads/hashing happen here, game-state changes hop to the main thread, and
     * {@code reply} (thread-safe) sends the DM response.
     */
    public void handleDiscordDm(String userId, String username, String content, Consumer<String> reply) {
        String trimmed = content == null ? "" : content.strip();
        String lower = trimmed.toLowerCase(Locale.ROOT);

        // 1) A pending 2FA approval takes priority: a plain yes/no from that user resolves it.
        Pending2fa approval = pending2fa.get(userId);
        if (approval != null && isYes(lower)) {
            pending2fa.remove(userId);
            resolveTwoFactor(approval, true, reply);
            return;
        }
        if (approval != null && isNo(lower)) {
            pending2fa.remove(userId);
            resolveTwoFactor(approval, false, reply);
            return;
        }

        // 2) changepassword <new>
        if (lower.startsWith("changepassword") || lower.startsWith("/changepassword")
                || lower.startsWith("changepass") || lower.startsWith("/changepass")) {
            handleChangePasswordDm(userId, trimmed, reply);
            return;
        }

        // 3) forgotpassword / resetpassword — re-issue a password to a linked account.
        if (lower.equals("forgotpassword") || lower.equals("/forgotpassword")
                || lower.equals("resetpassword") || lower.equals("/resetpassword")) {
            handleForgotPasswordDm(userId, reply);
            return;
        }

        // 4) IP-based auto-login management (operates on the account linked to this Discord user).
        if (lower.equals("iplist") || lower.equals("/iplist")) {
            handleIpListDm(userId, reply);
            return;
        }
        if (lower.startsWith("addip") || lower.startsWith("/addip")) {
            handleAddIpDm(userId, trimmed, reply);
            return;
        }
        if (lower.startsWith("removeip") || lower.startsWith("/removeip")) {
            handleRemoveIpDm(userId, trimmed, reply);
            return;
        }
        if (lower.startsWith("loginwithip") || lower.startsWith("/loginwithip")) {
            handleLoginWithIpDm(userId, trimmed, reply);
            return;
        }

        // 5) Otherwise treat as a registration code, throttled per Discord user to blunt code-guessing.
        if (isCodeThrottled(userId)) {
            reply.accept(dmCodeThrottled);
            return;
        }
        String code = normalizeCode(trimmed);
        Pending pending = pendingByCode.remove(code);
        if (pending == null || System.currentTimeMillis() > pending.expiresAt) {
            if (pending != null) pendingByUuid.remove(pending.uuid, code);
            recordCodeFailure(userId);
            reply.accept(dmInvalidCode);
            return;
        }
        pendingByUuid.remove(pending.uuid, code);
        codeAttempts.remove(userId); // a valid code clears the throttle
        if (pending.linkOnly()) {
            handleLinkDm(userId, pending, reply);
        } else {
            handleRegisterDm(userId, pending, reply);
        }
    }

    private static boolean isYes(String s) {
        return s.equals("yes") || s.equals("y") || s.equals("approve") || s.equals("/yes") || s.equals("confirm");
    }

    private static boolean isNo(String s) {
        return s.equals("no") || s.equals("n") || s.equals("deny") || s.equals("/no") || s.equals("cancel");
    }

    /** @return true if this Discord user has spent their invalid-code allowance within the current window. */
    private boolean isCodeThrottled(String userId) {
        if (codeMaxAttempts <= 0) return false;
        long[] a = codeAttempts.get(userId);
        if (a == null) return false;
        if (System.currentTimeMillis() - a[1] > codeExpiryMillis) {
            codeAttempts.remove(userId);
            return false;
        }
        return a[0] >= codeMaxAttempts;
    }

    private void recordCodeFailure(String userId) {
        if (codeMaxAttempts <= 0) return;
        long now = System.currentTimeMillis();
        codeAttempts.compute(userId, (k, a) -> {
            if (a == null || now - a[1] > codeExpiryMillis) return new long[]{1, now};
            a[0]++;
            return a;
        });
    }

    // ------------------------------------------------------------------ IP-based auto-login (Discord DM)

    /** DM {@code iplist}: shows the linked account's remembered auto-login IPs + the toggle state. */
    private void handleIpListDm(String discordId, Consumer<String> reply) {
        UUID uuid = db.lookupUuidByDiscordId(discordId);
        if (uuid == null) { reply.accept(dmChangeNoAccount); return; }
        java.util.List<String> ips = db.listLoginIps(uuid);
        LoginPrefs prefs = db.loadLoginPrefs(uuid);
        StringBuilder sb = new StringBuilder();
        sb.append("Auto-login by IP is ").append(prefs.rememberIp() ? "ON" : "OFF").append(".\n");
        if (ips.isEmpty()) {
            sb.append("You have no remembered IPs — you'll be asked for your password each time.");
        } else {
            sb.append("Remembered IPs (these log you in automatically):\n");
            for (String ip : ips) sb.append(" • ").append(ip).append("\n");
        }
        sb.append("\nCommands: addip [ip] · removeip <ip> · loginwithip <on|off>");
        reply.accept(sb.toString().trim());
    }

    /** DM {@code addip [ip]}: remembers an IP (defaults to the account's last login IP) for auto-login. */
    private void handleAddIpDm(String discordId, String content, Consumer<String> reply) {
        UUID uuid = db.lookupUuidByDiscordId(discordId);
        if (uuid == null) { reply.accept(dmChangeNoAccount); return; }
        String[] parts = content.split("\\s+");
        String ip;
        if (parts.length >= 2 && !parts[1].isBlank()) {
            ip = parts[1].trim();
        } else {
            Account acc = db.loadAccount(uuid);
            ip = acc != null ? acc.lastIp() : null; // default to the IP they last logged in from
            if (ip == null || ip.isBlank()) {
                reply.accept("I don't know your current IP yet. Log in in-game once, then run `addip`, or use `addip <ip>`.");
                return;
            }
        }
        db.addLoginIp(uuid, ip);
        db.saveLoginPrefs(uuid, db.loadLoginPrefs(uuid).rememberIp(), true); // mark initialised
        reply.accept("Added `" + ip + "` to your auto-login IPs — you'll be logged in automatically from it.");
    }

    /** DM {@code removeip <ip>}: forgets an auto-login IP (that IP then requires the password again). */
    private void handleRemoveIpDm(String discordId, String content, Consumer<String> reply) {
        UUID uuid = db.lookupUuidByDiscordId(discordId);
        if (uuid == null) { reply.accept(dmChangeNoAccount); return; }
        String[] parts = content.split("\\s+");
        if (parts.length < 2 || parts[1].isBlank()) {
            reply.accept("Usage: `removeip <ip>` — see your IPs with `iplist`.");
            return;
        }
        String ip = parts[1].trim();
        boolean removed = db.removeLoginIp(uuid, ip);
        db.saveLoginPrefs(uuid, db.loadLoginPrefs(uuid).rememberIp(), true); // stay initialised (no re-auto-save)
        reply.accept(removed
                ? "Removed `" + ip + "`. If that was the IP you auto-login from, you'll be asked for your password there now."
                : "`" + ip + "` wasn't in your list. Use `iplist` to see your IPs.");
    }

    /** DM {@code loginwithip <on|off>} (also accepts {@code toggle:true/false}): sets the auto-login toggle. */
    private void handleLoginWithIpDm(String discordId, String content, Consumer<String> reply) {
        UUID uuid = db.lookupUuidByDiscordId(discordId);
        if (uuid == null) { reply.accept(dmChangeNoAccount); return; }
        String[] parts = content.split("\\s+");
        LoginPrefs prefs = db.loadLoginPrefs(uuid);
        if (parts.length < 2 || parts[1].isBlank()) {
            reply.accept("Auto-login by IP is currently " + (prefs.rememberIp() ? "ON" : "OFF") + ". Use `loginwithip <on|off>`.");
            return;
        }
        String arg = parts[1];
        if (arg.contains(":")) arg = arg.substring(arg.indexOf(':') + 1); // tolerate "toggle:true"
        Boolean on = parseToggle(arg);
        if (on == null) { reply.accept("Usage: `loginwithip <on|off>`"); return; }
        db.saveLoginPrefs(uuid, on, true);
        reply.accept(on
                ? "Auto-login by IP is now ON — remembered IPs will log you in automatically."
                : "Auto-login by IP is now OFF — you'll enter your password every time.");
    }

    private static Boolean parseToggle(String s) {
        String v = s.trim().toLowerCase(Locale.ROOT);
        if (v.equals("on") || v.equals("true") || v.equals("yes") || v.equals("enable") || v.equals("enabled")) return true;
        if (v.equals("off") || v.equals("false") || v.equals("no") || v.equals("disable") || v.equals("disabled")) return false;
        return null;
    }

    /**
     * In-game {@code /loginwithip [on|off]}: shows or sets the caller's IP auto-login toggle. Turning it on
     * also remembers the player's current IP so it takes effect on their next join.
     */
    public void setLoginWithIp(Player player, Boolean on) {
        UUID uuid = player.getUniqueId();
        if (!isAuthenticated(uuid)) {
            messages.send(player, "auth.not-logged-in");
            return;
        }
        final String ip = ipOf(player); // captured on the main thread
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            LoginPrefs prefs = db.loadLoginPrefs(uuid);
            if (on == null) {
                boolean cur = prefs.rememberIp();
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) messages.send(player, cur ? "auth.ip-login-status-on" : "auth.ip-login-status-off");
                });
                return;
            }
            db.saveLoginPrefs(uuid, on, true);
            if (on && ip != null && !ip.isBlank()) db.addLoginIp(uuid, ip); // effective from this IP next join
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) messages.send(player, on ? "auth.ip-login-enabled" : "auth.ip-login-disabled");
            });
        });
    }

    /** DM keyword {@code forgotpassword}: re-issues a password to the linked account and DMs it back. */
    private void handleForgotPasswordDm(String discordId, Consumer<String> reply) {
        UUID uuid = db.lookupUuidByDiscordId(discordId);
        if (uuid == null) {
            reply.accept(dmChangeNoAccount);
            return;
        }
        Account account = db.loadAccount(uuid);
        if (account == null) {
            reply.accept(dmChangeNoAccount);
            return;
        }
        String password = generatedPassword();
        account.passwordHash(PasswordHasher.hash(password)); // hashing on the JDA thread is fine
        db.saveAccount(account);
        db.revokeSessions(uuid); // a reset invalidates existing sessions
        if (accounts.containsKey(uuid)) accounts.put(uuid, account);
        audit.record("password-reset", account.name(), null, account.name(), "self-serve (Discord DM)", true);
        reply.accept(dmReset.replace("{password}", password));
    }

    private void handleRegisterDm(String discordId, Pending pending, Consumer<String> reply) {
        UUID existingLink = db.lookupUuidByDiscordId(discordId);
        if (existingLink != null && !existingLink.equals(pending.uuid)) {
            reply.accept(dmAlreadyLinked);
            return;
        }
        // Role-gated registration (P4-6): the DMing Discord user must hold one of the required roles.
        if (!requireRoleIds.isEmpty()) {
            Set<String> memberRoles = discord != null ? discord.cachedMemberRoleIds(discordId) : Set.of();
            boolean hasRole = memberRoles.stream().anyMatch(requireRoleIds::contains);
            boolean unverifiable = memberRoles.isEmpty(); // not in cache / bot lacks the member intent
            if (!hasRole && !(unverifiable && requireRoleFailOpen)) {
                reply.accept(dmRequireRole);
                return;
            }
        }
        Account existing = db.loadAccount(pending.uuid);
        if (existing != null && existing.discordId() != null) {
            reply.accept(dmAlreadyRegistered);
            return;
        }
        // Generate + hash the password on this (JDA) thread — off the main thread; PBKDF2 is slow.
        String password = generatedPassword();
        String hash = PasswordHasher.hash(password);
        reply.accept(dmRegistered.replace("{password}", password));

        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayer(pending.uuid);
            String ip = player != null ? ipOf(player) : "";
            long now = System.currentTimeMillis();
            Account account = existing != null ? existing
                    : new Account(pending.uuid, pending.playerName, hash, discordId, false, ip, ip, now);
            account.passwordHash(hash);
            account.discordId(discordId);
            account.lastIp(ip);
            account.lastLogin(now);
            if (player != null) account.name(player.getName());
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                db.saveAccount(account);
                if (trustedIpEnabled && ip != null && !ip.isBlank()) db.addTrustedIp(pending.uuid, ip);
                rememberFirstIp(pending.uuid, ip); // remember the registration IP for auto-login
            });
            audit.record("register", account.name(), ip, account.name(), null);
            audit.staffNotice("📝 New registration: **" + account.name() + "**");
            if (player != null && player.isOnline()) {
                accounts.put(pending.uuid, account);
                authenticated.add(pending.uuid);
                cancelTimeout(pending.uuid);
                clearRestrictions(player);
                messages.send(player, "auth.discord-linked");
                onAuthenticated(pending.uuid);
                SyncManager s = sync;
                if (s != null) s.publishAuth("AUTHED", pending.uuid);
            }
        });
    }

    /** DM-only {@code changepassword <new>}: rotates the linked account's password after a policy check. */
    private void handleChangePasswordDm(String discordId, String content, Consumer<String> reply) {
        UUID uuid = db.lookupUuidByDiscordId(discordId);
        if (uuid == null) {
            reply.accept(dmChangeNoAccount);
            return;
        }
        String[] parts = content.split("\\s+");
        if (parts.length < 2 || parts[1].isBlank()) {
            reply.accept(dmChangeUsage);
            return;
        }
        String newPassword = parts[1];
        if (!passwordMeetsPolicy(newPassword)) {
            reply.accept(dmPasswordPolicy);
            return;
        }
        Account account = db.loadAccount(uuid);
        if (account == null) {
            reply.accept(dmChangeNoAccount);
            return;
        }
        account.passwordHash(PasswordHasher.hash(newPassword)); // hashing on the JDA thread is fine
        db.saveAccount(account);
        // Rotating the password must invalidate existing sessions — otherwise an attacker on the victim's
        // last IP could still be auto-restored WITHOUT the new password (the bug this fixes).
        db.revokeSessions(uuid);
        if (accounts.containsKey(uuid)) accounts.put(uuid, account); // refresh cache if they're online
        audit.record("password-change", account.name(), null, account.name(), "via Discord DM", true);
        reply.accept(dmChangeSuccess);
    }

    /** Policy: at least 7 characters, and at least one digit, one symbol, and one capital letter. */
    private static boolean passwordMeetsPolicy(String pw) {
        if (pw == null || pw.length() < 7) return false;
        boolean digit = false, upper = false, symbol = false;
        for (int i = 0; i < pw.length(); i++) {
            char c = pw.charAt(i);
            if (Character.isDigit(c)) digit = true;
            else if (Character.isUpperCase(c)) upper = true;
            else if (!Character.isLetter(c)) symbol = true; // non-letter, non-digit = symbol
        }
        return digit && upper && symbol;
    }

    // ------------------------------------------------------------------ logout / unregister

    public void logout(Player player) {
        UUID uuid = player.getUniqueId();
        if (!isAuthenticated(uuid)) {
            messages.send(player, "auth.not-logged-in");
            return;
        }
        authenticated.remove(uuid);
        String ip = ipOf(player);
        onLogout(uuid); // opens the post-logout brute-force window
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> db.revokeSessions(uuid)); // must re-login next join
        audit.record("logout", player.getName(), ip, player.getName(), null);
        messages.send(player, "auth.logout-success");
        applyRestrictions(player);
        messages.send(player, "auth.prompt-login");
        startTimeout(player, true);
        SyncManager s = sync;
        if (s != null) s.publishAuth("LOGOUT", uuid); // drop this player's authed state on other backends
    }

    /** {@code /unregister} then {@code /unregister confirm}: unlinks Discord and deletes the account. */
    public void unregister(Player player, boolean confirmed) {
        UUID uuid = player.getUniqueId();
        if (!isAuthenticated(uuid)) {
            messages.send(player, "auth.not-logged-in");
            return;
        }
        if (!confirmed) {
            unregisterConfirm.add(uuid);
            messages.send(player, "auth.unregister-confirm");
            return;
        }
        if (!unregisterConfirm.remove(uuid)) {
            messages.send(player, "auth.unregister-confirm");
            return;
        }
        final String name = player.getName();
        final String ip = ipOf(player);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            db.deleteAccount(uuid);
            audit.record("unregister", name, ip, name, "self", true);
            Bukkit.getScheduler().runTask(plugin, () -> {
                accounts.remove(uuid);
                authenticated.remove(uuid);
                clearPending(uuid);
                onAccountDeleted(uuid); // clean up faction membership (disband if they led one)
                SyncManager s = sync;
                if (s != null) s.publishAuth("UNREGISTER", uuid);
                if (!player.isOnline()) return;
                applyRestrictions(player);
                messages.send(player, "auth.unregister-success");
                messages.send(player, "auth.prompt-register");
                startTimeout(player, false);
            });
        });
    }

    // ------------------------------------------------------------------ admin operations

    public void adminUnregister(CommandSender admin, String targetName) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Player online = Bukkit.getPlayerExact(targetName);
            UUID uuid = online != null ? online.getUniqueId() : db.lookupUuidByName(targetName);
            if (uuid == null) {
                notFound(admin, targetName);
                return;
            }
            String name = online != null ? online.getName() : targetName;
            db.deleteAccount(uuid);
            audit.record("admin-unregister", admin.getName(), null, name, null, true);
            Bukkit.getScheduler().runTask(plugin, () -> {
                accounts.remove(uuid);
                authenticated.remove(uuid);
                clearPending(uuid);
                onAccountDeleted(uuid); // clean up faction membership (disband if they led one)
                SyncManager s = sync;
                if (s != null) s.publishAuth("UNREGISTER", uuid);
                if (online != null && online.isOnline()) {
                    applyRestrictions(online);
                    messages.send(online, "auth.prompt-register");
                    startTimeout(online, false);
                }
                messages.send(admin, "auth.admin-unregistered", ph("player", name));
            });
        });
    }

    public void adminForceLogin(CommandSender admin, String targetName) {
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null || !target.isOnline()) {
            messages.send(admin, "general.player-not-found", ph("player", targetName));
            return;
        }
        UUID uuid = target.getUniqueId();
        authenticated.add(uuid);
        cancelTimeout(uuid);
        clearRestrictions(target);
        audit.record("admin-forcelogin", admin.getName(), ipOf(target), target.getName(), null, true);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> db.clearLoginAttempts(uuid));
        onAuthenticated(uuid);
        messages.send(admin, "auth.admin-forcelogin", ph("player", target.getName()));
    }

    /**
     * Creates (or converts) an account that logs in automatically on join, with an admin-set password.
     * Intended for headless players such as an AI bot that cannot complete the Discord flow. Works on a
     * player who has never joined (resolved to their offline UUID). If {@code password} is blank a
     * random one is generated and reported back to the admin.
     */
    public void adminForceRegister(CommandSender admin, String targetName, String password) {
        boolean generated = password == null || password.isBlank();
        String pass = generated ? generatedPassword() : password;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Player online = Bukkit.getPlayerExact(targetName);
            UUID uuid = online != null ? online.getUniqueId() : offlineUuid(targetName);
            if (uuid == null) {
                notFound(admin, targetName);
                return;
            }
            String name = online != null ? online.getName() : targetName;
            String ip = online != null ? ipOf(online) : "";
            long now = System.currentTimeMillis();
            Account existing = db.loadAccount(uuid);
            String hash = PasswordHasher.hash(pass);
            Account account = existing != null ? existing
                    : new Account(uuid, name, hash, null, true, ip, ip, now);
            account.passwordHash(hash);
            account.autoLogin(true);
            account.name(name);
            db.saveAccount(account);
            audit.record("admin-forceregister", admin.getName(), null, name, "autoLogin=true", true);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (online != null && online.isOnline()) {
                    accounts.put(uuid, account);
                    authenticated.add(uuid);
                    cancelTimeout(uuid);
                    clearRestrictions(online);
                }
                messages.send(admin, "auth.admin-forceregistered", ph("player", name), ph("password", pass));
            });
        });
    }

    /** {@code /authadmin unlock <player|ip>}: clears the brute-force lockout for a player or an IP. */
    public void adminUnlock(CommandSender admin, String target) {
        boolean looksLikeIp = target.contains(".") || target.contains(":"); // MC names have neither
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            if (looksLikeIp) {
                int cleared = db.clearLoginAttemptsByIp(target);
                audit.record("admin-unlock", admin.getName(), target, null, cleared + " row(s)", true);
                Bukkit.getScheduler().runTask(plugin, () -> messages.send(admin, "auth.admin-unlocked", ph("player", target)));
                return;
            }
            Player online = Bukkit.getPlayerExact(target);
            UUID uuid = online != null ? online.getUniqueId() : db.lookupUuidByName(target);
            if (uuid == null) { notFound(admin, target); return; }
            String name = online != null ? online.getName() : target;
            db.clearLoginAttempts(uuid);
            audit.record("admin-unlock", admin.getName(), null, name, null, true);
            Bukkit.getScheduler().runTask(plugin, () -> messages.send(admin, "auth.admin-unlocked", ph("player", name)));
        });
    }

    /** {@code /authadmin logout <player>}: revokes the player's sessions and (if online) re-locks them. */
    public void adminLogout(CommandSender admin, String targetName) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Player online = Bukkit.getPlayerExact(targetName);
            UUID uuid = online != null ? online.getUniqueId() : db.lookupUuidByName(targetName);
            if (uuid == null) { notFound(admin, targetName); return; }
            String name = online != null ? online.getName() : targetName;
            db.revokeSessions(uuid);
            audit.record("admin-logout", admin.getName(), null, name, null, true);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (online != null && online.isOnline() && isAuthenticated(uuid)) {
                    authenticated.remove(uuid);
                    onLogout(uuid); // opens the post-logout brute-force window
                    applyRestrictions(online);
                    messages.send(online, "auth.prompt-login");
                    startTimeout(online, true);
                }
                SyncManager s = sync;
                if (s != null) s.publishAuth("LOGOUT", uuid);
                messages.send(admin, "auth.admin-loggedout", ph("player", name));
            });
        });
    }

    /**
     * {@code /authadmin resetpassword <player> [pw]}: sets a new password WITHOUT touching autoLogin
     * (unlike force-register), revokes sessions, and reports the new password to the admin. Works offline.
     */
    public void adminResetPassword(CommandSender admin, String targetName, String password) {
        boolean generated = password == null || password.isBlank();
        String pass = generated ? generatedPassword() : password;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Player online = Bukkit.getPlayerExact(targetName);
            UUID uuid = online != null ? online.getUniqueId() : db.lookupUuidByName(targetName);
            if (uuid == null) { notFound(admin, targetName); return; }
            Account account = db.loadAccount(uuid);
            if (account == null) { notFound(admin, targetName); return; }
            account.passwordHash(PasswordHasher.hash(pass));
            db.saveAccount(account);
            db.revokeSessions(uuid);
            if (accounts.containsKey(uuid)) accounts.put(uuid, account);
            audit.record("password-reset", admin.getName(), null, account.name(), "admin", true);
            String name = account.name();
            Bukkit.getScheduler().runTask(plugin,
                    () -> messages.send(admin, "auth.admin-resetpassword", ph("player", name), ph("password", pass)));
        });
    }

    /** {@code /authadmin audit [player|recent]}: shows the latest security-audit rows. */
    public void adminAudit(CommandSender admin, String target) {
        String filter = (target == null || target.equalsIgnoreCase("recent")) ? null : target;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            java.util.List<AuditEntry> rows = db.recentAudit(filter, 15);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (rows.isEmpty()) {
                    messages.send(admin, "auth.audit-empty");
                    return;
                }
                messages.send(admin, "auth.audit-header", ph("filter", filter == null ? "recent" : filter));
                for (AuditEntry e : rows) {
                    messages.send(admin, "auth.audit-entry",
                            ph("time", auditTime(e.ts())),
                            ph("action", e.action()),
                            ph("actor", e.actor() == null ? "-" : e.actor()),
                            ph("target", e.target() == null ? "-" : e.target()),
                            ph("ip", e.ip() == null ? "-" : e.ip()),
                            ph("detail", e.detail() == null ? "" : e.detail()));
                }
            });
        });
    }

    private static String auditTime(long ts) {
        return java.time.Instant.ofEpochMilli(ts).atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"));
    }

    /** In-game {@code /forgotpassword}: DMs a fresh password to the player's linked Discord. */
    public void forgotPassword(Player player) {
        UUID uuid = player.getUniqueId();
        final String ip = ipOf(player);
        // Rate-limit: this rotates the password, revokes sessions, and DMs Discord — pre-auth and by
        // username, so an impersonator could otherwise spam-reset a victim (griefing / DM flood).
        if (forgotCooldownSeconds > 0) {
            long now = System.currentTimeMillis();
            long until = forgotCooldownUntil.getOrDefault(uuid, 0L);
            if (now < until) {
                messages.send(player, "auth.forgot-cooldown", ph("time", Long.toString((until - now + 999) / 1000)));
                return;
            }
            forgotCooldownUntil.put(uuid, now + forgotCooldownSeconds * 1000L);
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Account account = db.loadAccount(uuid);
            if (account == null || account.discordId() == null) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) messages.send(player, "auth.forgot-no-discord");
                });
                return;
            }
            DiscordBot d = discord;
            if (d == null || !d.isReady()) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.isOnline()) messages.send(player, "auth.discord-unavailable");
                });
                return;
            }
            String password = generatedPassword();
            account.passwordHash(PasswordHasher.hash(password));
            db.saveAccount(account);
            db.revokeSessions(uuid);
            if (accounts.containsKey(uuid)) accounts.put(uuid, account);
            d.dmUser(account.discordId(), dmReset.replace("{password}", password));
            audit.record("password-reset", account.name(), ip, account.name(), "self-serve (/forgotpassword)", true);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline()) messages.send(player, "auth.forgot-sent");
            });
        });
    }

    /** Starts the periodic sweep of expired registration codes and stale throttle state. */
    public void start() {
        sweepTask = Bukkit.getScheduler().runTaskTimer(plugin, this::sweepExpired, 20L * 60, 20L * 60);
    }

    private void sweepExpired() {
        long now = System.currentTimeMillis();
        pendingByCode.entrySet().removeIf(e -> {
            if (now > e.getValue().expiresAt) {
                pendingByUuid.remove(e.getValue().uuid, e.getKey());
                return true;
            }
            return false;
        });
        codeAttempts.entrySet().removeIf(e -> now - e.getValue()[1] > codeExpiryMillis);
        registerCooldownUntil.entrySet().removeIf(e -> now >= e.getValue());
        forgotCooldownUntil.entrySet().removeIf(e -> now >= e.getValue());
    }

    public void shutdown() {
        timeoutTasks.values().forEach(BukkitTask::cancel);
        timeoutTasks.clear();
        if (sweepTask != null) sweepTask.cancel();
        pending2fa.values().forEach(p -> { if (p.timeout() != null) p.timeout().cancel(); });
        pending2fa.clear();
    }

    /** Offline (name-based) UUID, so an AI bot can be force-registered before it ever connects. */
    @SuppressWarnings("deprecation")
    private UUID offlineUuid(String name) {
        return Bukkit.getOfflinePlayer(name).getUniqueId();
    }

    // ------------------------------------------------------------------ codes

    /** Creates a fresh unique registration/link code for a player, replacing any code they had outstanding. */
    private String newCode(UUID uuid, String playerName, boolean linkOnly) {
        clearPending(uuid);
        String code;
        do {
            StringBuilder sb = new StringBuilder(codeLength);
            for (int i = 0; i < codeLength; i++) sb.append(CODE_ALPHABET[RANDOM.nextInt(CODE_ALPHABET.length)]);
            code = sb.toString();
        } while (pendingByCode.containsKey(code));
        pendingByCode.put(code, new Pending(uuid, playerName, System.currentTimeMillis() + codeExpiryMillis, linkOnly));
        pendingByUuid.put(uuid, code);
        return code;
    }

    private void clearPending(UUID uuid) {
        String old = pendingByUuid.remove(uuid);
        if (old != null) pendingByCode.remove(old);
    }

    private static String normalizeCode(String content) {
        return content == null ? "" : content.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    // ------------------------------------------------------------------ helpers

    private void startTimeout(Player player, boolean registered) {
        int seconds = registered ? loginTimeoutSeconds : registerTimeoutSeconds;
        if (seconds <= 0) return;
        UUID uuid = player.getUniqueId();
        cancelTimeout(uuid);
        String kickPath = registered ? "auth.kick-login-timeout" : "auth.kick-register-timeout";
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            timeoutTasks.remove(uuid);
            Player online = Bukkit.getPlayer(uuid);
            if (online != null && online.isOnline() && !isAuthenticated(uuid)) {
                online.kick(messages.get(kickPath));
            }
        }, seconds * 20L);
        timeoutTasks.put(uuid, task);
    }

    private void cancelTimeout(UUID uuid) {
        BukkitTask task = timeoutTasks.remove(uuid);
        if (task != null) task.cancel();
    }

    private void applyRestrictions(Player player) {
        if (applyBlindness) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS,
                    PotionEffect.INFINITE_DURATION, 0, false, false, false));
        }
    }

    private void clearRestrictions(Player player) {
        player.removePotionEffect(PotionEffectType.BLINDNESS);
    }

    private String ipOf(Player player) {
        var addr = player.getAddress();
        if (addr == null || addr.getAddress() == null) return "";
        return addr.getAddress().getHostAddress();
    }

    /** A random alphanumeric password the bot issues at registration. */
    private String generatedPassword() {
        StringBuilder sb = new StringBuilder(generatedPasswordLength);
        for (int i = 0; i < generatedPasswordLength; i++) {
            sb.append(PASSWORD_ALPHABET[RANDOM.nextInt(PASSWORD_ALPHABET.length)]);
        }
        return sb.toString();
    }

    private void notFound(CommandSender to, String name) {
        Bukkit.getScheduler().runTask(plugin,
                () -> messages.send(to, "general.player-not-found", ph("player", name)));
    }

    /** An outstanding registration/link code awaiting a Discord DM. {@code linkOnly} = /link (no password issued). */
    private record Pending(UUID uuid, String playerName, long expiresAt, boolean linkOnly) {}

    /**
     * An outstanding Discord 2FA login approval awaiting the linked user's DM reply. {@code player} is
     * the exact session that entered the password, so a reconnect can't have its approval consumed.
     */
    private record Pending2fa(UUID uuid, Player player, String ip, Account account, long expiresAt, BukkitTask timeout) {}
}
