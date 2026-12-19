package com.tricore.audit;

import com.tricore.discord.DiscordBridge;
import com.tricore.storage.Storage;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The single funnel for security-relevant events. Every call persists a row to the {@code audit_log}
 * table off the main thread, and high-severity events are additionally mirrored to the Discord
 * security channel (if configured). Safe to call from any thread — writes are scheduled async and the
 * Discord relay is itself thread-safe.
 *
 * <p>Action keys are short and stable so they can be grepped/filtered, e.g. {@code login-success},
 * {@code login-fail}, {@code lockout}, {@code session-restore}, {@code register}, {@code unregister},
 * {@code password-change}, {@code password-reset}, {@code admin-forcelogin}, {@code 2fa-approved},
 * {@code 2fa-denied}, {@code ip-denied}, {@code alt-alert}.
 */
public final class AuditLog {

    private final JavaPlugin plugin;
    private final Storage db;
    private volatile DiscordBridge bridge; // set after construction (Discord may not exist)
    private volatile boolean enabled;

    public AuditLog(JavaPlugin plugin, Storage db) {
        this.plugin = plugin;
        this.db = db;
        reload();
    }

    /** Injects the Discord bridge for high-severity mirroring; safe to pass null (Discord disabled). */
    public void setBridge(DiscordBridge bridge) {
        this.bridge = bridge;
    }

    public void reload() {
        enabled = plugin.getConfig().getBoolean("auth.audit.enabled", true);
    }

    /** Records a routine (low-severity) audit event. */
    public void record(String action, String actor, String ip, String target, String detail) {
        record(action, actor, ip, target, detail, false);
    }

    /** Posts a staff notice (e.g. a new registration/link) to the Discord staff channel, if configured. */
    public void staffNotice(String message) {
        DiscordBridge b = bridge;
        if (b != null) b.relayStaff(message);
    }

    /**
     * Records an audit event. When {@code high} is true it is also mirrored to the Discord security
     * channel. No-op when auditing is disabled.
     */
    public void record(String action, String actor, String ip, String target, String detail, boolean high) {
        if (!enabled) return;
        long ts = System.currentTimeMillis();
        db.execute(() -> db.insertAudit(ts, actor, ip, action, target, detail));
        if (high) {
            DiscordBridge b = bridge;
            if (b != null) {
                StringBuilder sb = new StringBuilder("**").append(action).append("**");
                if (target != null && !target.isBlank()) sb.append(" — `").append(target).append('`');
                if (ip != null && !ip.isBlank()) sb.append(" (").append(ip).append(')');
                if (detail != null && !detail.isBlank()) sb.append(" — ").append(detail);
                b.relaySecurity(sb.toString());
            }
        }
    }
}
