package com.tricore.auth;

import com.tricore.audit.AuditLog;
import com.tricore.config.Messages;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.net.InetAddress;
import java.util.List;

/**
 * IP allow/deny gate (P2-6). Checked at {@link PlayerLoginEvent} — before the account even loads — so a
 * blocked address never reaches the auth flow. CIDR ranges ({@code a.b.c.d/n}, IPv4) and exact addresses
 * are supported; anything else is compared literally.
 *
 * <ul>
 *   <li>If {@code auth.ip.allow} is non-empty it is a <b>whitelist</b>: only listed addresses may join
 *       (and a {@code deny} match still blocks).</li>
 *   <li>Otherwise only {@code auth.ip.deny} matches are blocked.</li>
 * </ul>
 *
 * Positioned as an account-aware control, not a firewall replacement — mind CGNAT when whitelisting.
 */
public final class IpGuard implements Listener {

    private final JavaPlugin plugin;
    private final Messages messages;
    private final AuditLog audit;

    private volatile List<String> allow = List.of();
    private volatile List<String> deny = List.of();

    public IpGuard(JavaPlugin plugin, Messages messages, AuditLog audit) {
        this.plugin = plugin;
        this.messages = messages;
        this.audit = audit;
        reload();
    }

    public void reload() {
        allow = List.copyOf(plugin.getConfig().getStringList("auth.ip.allow"));
        deny = List.copyOf(plugin.getConfig().getStringList("auth.ip.deny"));
    }

    @SuppressWarnings("deprecation") // PlayerLoginEvent kick-message API carries a deprecation on some Paper builds
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLogin(PlayerLoginEvent event) {
        if (allow.isEmpty() && deny.isEmpty()) return; // feature off
        InetAddress addr = event.getAddress();
        if (addr == null) return;
        String ip = addr.getHostAddress();

        boolean blocked = allow.isEmpty()
                ? matchesAny(ip, deny)
                : (!matchesAny(ip, allow) || matchesAny(ip, deny)); // whitelist mode: must be allowed and not denied
        if (blocked) {
            event.disallow(PlayerLoginEvent.Result.KICK_OTHER, messages.get("auth.ip-denied"));
            audit.record("ip-denied", event.getPlayer().getName(), ip, event.getPlayer().getName(), null, true);
        }
    }

    private static boolean matchesAny(String ip, List<String> patterns) {
        for (String p : patterns) {
            if (matches(ip, p)) return true;
        }
        return false;
    }

    /**
     * Matches {@code ip} against a CIDR ({@code base/bits}) or, if there's no slash, an exact address.
     * Both IPv4 and IPv6 are supported: addresses are parsed to bytes and compared semantically, so
     * compressed IPv6 literals in the config match the expanded form Java reports for the connection.
     */
    static boolean matches(String ip, String pattern) {
        if (pattern == null || pattern.isBlank()) return false;
        pattern = pattern.trim();
        int slash = pattern.indexOf('/');
        try {
            if (slash < 0) {
                return InetAddress.getByName(ip).equals(InetAddress.getByName(pattern)); // literals: no DNS
            }
            byte[] addr = InetAddress.getByName(ip).getAddress();
            byte[] base = InetAddress.getByName(pattern.substring(0, slash)).getAddress();
            if (addr.length != base.length) return false; // different family (v4 vs v6)
            int bits = Integer.parseInt(pattern.substring(slash + 1).trim());
            int maxBits = addr.length * 8;
            if (bits < 0) bits = 0;
            if (bits > maxBits) bits = maxBits;
            int fullBytes = bits / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (addr[i] != base[i]) return false;
            }
            int rem = bits & 7;
            if (rem != 0) {
                int mask = (0xFF << (8 - rem)) & 0xFF;
                if ((addr[fullBytes] & mask) != (base[fullBytes] & mask)) return false;
            }
            return true;
        } catch (Exception e) {
            // Unparseable pattern/ip — fall back to a literal compare rather than throwing.
            return ip.equalsIgnoreCase(pattern);
        }
    }
}
