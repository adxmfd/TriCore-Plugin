package com.tricore.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tricore.faction.Faction;
import com.tricore.faction.FactionManager;
import com.tricore.faction.Relation;
import com.tricore.audit.AuditLog;
import com.tricore.storage.DbAdmin;
import com.tricore.storage.Storage;
import com.tricore.transfer.PlayerTransferService;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A LAN-accessible management dashboard served over plain HTTP by the JDK's built-in {@link HttpServer}
 * (no extra dependency). Login is username + a PBKDF2-hashed password ({@link WebAuth}); a session
 * cookie plus a per-session CSRF token guard the API. Tabs: live server stats (players, TPS, memory),
 * faction management, player moderation, and LuckPerms role management.
 *
 * <p><b>Threading.</b> Requests are served on a small worker pool (off the main thread), so any Bukkit
 * access is hopped to the main thread via {@link #sync(Callable)} and the handler blocks for the result.
 * <b>Security.</b> Bind to a LAN address and keep it off the public internet — it can moderate players
 * and edit permissions. Responses carry {@code nosniff}/{@code no-referrer} and an {@code HttpOnly},
 * {@code SameSite=Strict} session cookie.
 */
public final class WebDashboard {

    private static final String COOKIE = "tricore_session";

    private final JavaPlugin plugin;
    private final Storage db;
    private final FactionManager factions;
    private final PlayerTransferService transfer;
    private final AuditLog auditLog;
    private final WebAuth auth;
    private final WebLuckPerms luckPerms = new WebLuckPerms();

    private volatile HttpServer server;
    private volatile java.util.concurrent.ExecutorService pool;
    private volatile boolean enabled;
    private volatile String bindAddress = "0.0.0.0";
    private volatile int port = 8765;

    private volatile String dashboardHtml;
    private volatile String loginHtml;

    public WebDashboard(JavaPlugin plugin, Storage db, FactionManager factions, PlayerTransferService transfer,
                        AuditLog auditLog) {
        this.plugin = plugin;
        this.db = db;
        this.factions = factions;
        this.transfer = transfer;
        this.auditLog = auditLog;
        this.auth = new WebAuth(5, 10 * 60_000L); // 5 tries, then a 10-minute IP lockout
    }

    // ------------------------------------------------------------------ lifecycle

    /** Reads {@code web.*} config and (re)starts or stops the server to match. Safe to call anytime. */
    public void reload() {
        var c = plugin.getConfig();
        boolean wantEnabled = c.getBoolean("web.enabled", false);
        String wantBind = c.getString("web.bind-address", "0.0.0.0");
        int wantPort = c.getInt("web.port", 8765);
        auth.configure(c.getString("web.username", ""), c.getString("web.password-hash", ""),
                c.getLong("web.session-minutes", 120) * 60_000L);

        boolean rebind = wantEnabled != enabled
                || !java.util.Objects.equals(wantBind, bindAddress)
                || wantPort != port;
        this.enabled = wantEnabled;
        this.bindAddress = wantBind == null ? "0.0.0.0" : wantBind;
        this.port = wantPort;

        if (!rebind) return;
        stop();
        if (enabled) start();
    }

    private void start() {
        if (!auth.configured()) {
            plugin.getLogger().warning("Web dashboard is enabled but web.username/web.password-hash are not set — not starting.");
            return;
        }
        try {
            dashboardHtml = loadResource("/web/dashboard.html");
            loginHtml = loadResource("/web/login.html");
            if (dashboardHtml == null || loginHtml == null) {
                plugin.getLogger().warning("Web dashboard resources missing from the jar — not starting.");
                return;
            }
            InetSocketAddress addr = (bindAddress == null || bindAddress.isBlank())
                    ? new InetSocketAddress(port)
                    : new InetSocketAddress(bindAddress, port);
            HttpServer s = HttpServer.create(addr, 0);
            AtomicInteger n = new AtomicInteger();
            ThreadFactory tf = r -> {
                Thread t = new Thread(r, "TriCore-Web-" + n.incrementAndGet());
                t.setDaemon(true);
                return t;
            };
            pool = Executors.newFixedThreadPool(4, tf);
            s.setExecutor(pool);

            s.createContext("/", this::handleRoot);
            s.createContext("/login", this::handleLogin);
            s.createContext("/logout", this::handleLogout);
            s.createContext("/api/stats", ex -> apiGet(ex, () -> Json.write(stats())));
            s.createContext("/api/factions", ex -> api(ex, this::factionsGet, this::factionsPost));
            s.createContext("/api/players", ex -> api(ex, this::playersGet, this::playersPost));
            s.createContext("/api/roles", ex -> api(ex, this::rolesGet, this::rolesPost));
            s.createContext("/api/db", ex -> api(ex, this::dbGet, this::dbPost));
            s.createContext("/api/transfer", ex -> api(ex, this::transferGet, this::transferPost));

            s.start();
            this.server = s;
            plugin.getLogger().info("Web dashboard listening on http://" + bindAddress + ":" + port
                    + " (user: " + plugin.getConfig().getString("web.username", "") + ")");
            if (!isLoopback(bindAddress)) {
                plugin.getLogger().warning("Web dashboard is reachable over the network (" + bindAddress + ":" + port
                        + "). It can moderate players and edit permissions — keep it on a trusted LAN, behind a"
                        + " firewall, and set a strong password with /tricore web password <new>.");
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Web dashboard failed to start: " + t);
            stop();
        }
    }

    public void stop() {
        HttpServer s = server;
        if (s != null) {
            try {
                s.stop(0);
            } catch (Throwable ignored) {
            }
            server = null;
        }
        java.util.concurrent.ExecutorService p = pool;
        if (p != null) {
            p.shutdownNow();
            pool = null;
        }
    }

    // ------------------------------------------------------------------ pages

    private void handleRoot(HttpExchange ex) throws IOException {
        try {
            if (!ex.getRequestURI().getPath().equals("/")) {
                send(ex, 404, "text/plain", "Not found");
                return;
            }
            WebAuth.Session session = session(ex);
            if (session == null) {
                redirect(ex, "/login");
                return;
            }
            String user = plugin.getConfig().getString("web.username", "admin");
            String page = dashboardHtml
                    .replace("{{CSRF}}", session.csrf)
                    .replace("{{USER}}", escapeHtml(user));
            send(ex, 200, "text/html; charset=utf-8", page);
        } catch (Throwable t) {
            safe500(ex);
        }
    }

    private void handleLogin(HttpExchange ex) throws IOException {
        try {
            if ("POST".equalsIgnoreCase(ex.getRequestMethod())) {
                Map<String, String> form = parseForm(readBody(ex));
                String token = auth.login(form.get("username"), form.get("password"), clientIp(ex));
                if (token == null) {
                    redirect(ex, "/login?error=1");
                    return;
                }
                ex.getResponseHeaders().add("Set-Cookie",
                        COOKIE + "=" + token + "; HttpOnly; SameSite=Strict; Path=/");
                redirect(ex, "/");
                return;
            }
            boolean error = ex.getRequestURI().getQuery() != null && ex.getRequestURI().getQuery().contains("error");
            String page = loginHtml.replace("{{ERROR}}", error
                    ? "<p class=\"err\">Invalid credentials, or too many attempts — try again later.</p>" : "");
            send(ex, 200, "text/html; charset=utf-8", page);
        } catch (Throwable t) {
            safe500(ex);
        }
    }

    private void handleLogout(HttpExchange ex) throws IOException {
        auth.logout(cookie(ex, COOKIE));
        ex.getResponseHeaders().add("Set-Cookie", COOKIE + "=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0");
        redirect(ex, "/login");
    }

    // ------------------------------------------------------------------ API plumbing

    private interface Handler {
        String run(HttpExchange ex, Map<String, String> form) throws Exception;
    }

    /** GET-only JSON endpoint requiring a session. */
    private void apiGet(HttpExchange ex, ThrowingSupplier body) throws IOException {
        try {
            if (session(ex) == null) {
                sendJson(ex, 401, "{\"error\":\"unauthorized\"}");
                return;
            }
            sendJson(ex, 200, body.get());
        } catch (Throwable t) {
            sendJson(ex, 500, "{\"error\":\"server\"}");
        }
    }

    /** Routes an endpoint to its GET (read) or POST (action, CSRF-checked) handler. */
    private void api(HttpExchange ex, Handler get, Handler post) throws IOException {
        try {
            WebAuth.Session session = session(ex);
            if (session == null) {
                sendJson(ex, 401, "{\"error\":\"unauthorized\"}");
                return;
            }
            if ("POST".equalsIgnoreCase(ex.getRequestMethod())) {
                String csrf = header(ex, "X-CSRF-Token");
                if (csrf == null || !csrf.equals(session.csrf)) {
                    sendJson(ex, 403, "{\"error\":\"csrf\"}");
                    return;
                }
                Map<String, String> form = parseForm(readBody(ex));
                sendJson(ex, 200, post.run(ex, form));
            } else {
                sendJson(ex, 200, get.run(ex, null));
            }
        } catch (Throwable t) {
            sendJson(ex, 500, "{\"error\":\"server\"}");
        }
    }

    // ------------------------------------------------------------------ stats

    private Map<String, Object> stats() throws Exception {
        return sync(() -> {
            Map<String, Object> out = new LinkedHashMap<>();
            List<Map<String, Object>> players = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                Faction f = factions.getFactionOf(p.getUniqueId());
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", p.getName());
                row.put("uuid", p.getUniqueId().toString());
                row.put("faction", f == null ? null : f.name());
                row.put("tag", f == null ? null : f.tag());
                row.put("ping", p.getPing());
                row.put("world", p.getWorld() == null ? "" : p.getWorld().getName());
                players.add(row);
            }
            out.put("online", players.size());
            out.put("max", Bukkit.getMaxPlayers());
            out.put("players", players);

            double[] tps = Bukkit.getTPS();
            List<Object> tpsList = new ArrayList<>();
            for (double v : tps) tpsList.add(round2(Math.min(20.0, v)));
            out.put("tps", tpsList);
            out.put("uptimeMs", ManagementFactory.getRuntimeMXBean().getUptime());

            Runtime rt = Runtime.getRuntime();
            long heapUsed = rt.totalMemory() - rt.freeMemory();
            Map<String, Object> mem = new LinkedHashMap<>();
            mem.put("jvmUsedMb", mb(heapUsed));
            mem.put("jvmMaxMb", mb(rt.maxMemory()));
            long total = -1, free = -1;
            try {
                var os = ManagementFactory.getOperatingSystemMXBean();
                if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
                    total = sun.getTotalMemorySize();
                    free = sun.getFreeMemorySize();
                }
            } catch (Throwable ignored) {
            }
            mem.put("systemTotalMb", total < 0 ? null : mb(total));
            mem.put("systemUsedMb", (total < 0 || free < 0) ? null : mb(total - free));
            out.put("memory", mem);
            return out;
        });
    }

    // ------------------------------------------------------------------ factions

    private String factionsGet(HttpExchange ex, Map<String, String> ignored) throws Exception {
        List<Map<String, Object>> list = sync(() -> {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Faction f : factions.getFactions()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", f.name());
                row.put("tag", f.tag());
                row.put("color", f.color());
                row.put("leader", f.leader() == null ? null : nameOf(f.leader()));
                List<Map<String, Object>> members = new ArrayList<>();
                for (UUID m : f.members()) {
                    Map<String, Object> mm = new LinkedHashMap<>();
                    mm.put("uuid", m.toString());
                    mm.put("name", nameOf(m));
                    mm.put("leader", m.equals(f.leader()));
                    members.add(mm);
                }
                row.put("members", members);
                List<String> allies = new ArrayList<>();
                List<String> enemies = new ArrayList<>();
                f.relations().forEach((other, rel) ->
                        (rel == Relation.ALLY ? allies : enemies).add(factions.displayName(other)));
                row.put("allies", allies);
                row.put("enemies", enemies);
                out.add(row);
            }
            return out;
        });
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("factions", list);
        resp.put("palette", factions.paletteColors());
        return Json.write(resp);
    }

    private String factionsPost(HttpExchange ex, Map<String, String> form) throws Exception {
        String action = form.getOrDefault("action", "");
        String faction = form.getOrDefault("faction", "");
        FactionManager.Result r = sync(() -> switch (action) {
            case "disband" -> factions.adminDisband(faction);
            case "setTag" -> factions.adminSetTag(faction, form.getOrDefault("tag", ""));
            case "setColor" -> factions.adminSetColor(faction, form.getOrDefault("color", "").toLowerCase(Locale.ROOT));
            case "setRelation" -> factions.adminSetRelation(faction, form.getOrDefault("other", ""),
                    Relation.fromString(form.getOrDefault("relation", "neutral")));
            case "kick" -> factions.adminKick(faction, parseUuid(form.get("uuid")));
            case "transfer" -> factions.adminTransfer(faction, parseUuid(form.get("uuid")));
            case "create" -> {
                UUID leader = resolvePlayer(form.getOrDefault("leader", ""));
                yield leader == null ? FactionManager.Result.NOT_FOUND
                        : factions.adminCreate(leader, form.getOrDefault("name", ""), form.getOrDefault("tag", ""));
            }
            default -> null;
        });
        return result(r);
    }

    // ------------------------------------------------------------------ players

    private String playersGet(HttpExchange ex, Map<String, String> ignored) throws Exception {
        List<Map<String, Object>> list = sync(() -> {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                Faction f = factions.getFactionOf(p.getUniqueId());
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", p.getName());
                row.put("uuid", p.getUniqueId().toString());
                row.put("op", p.isOp());
                row.put("faction", f == null ? null : f.name());
                row.put("ping", p.getPing());
                out.add(row);
            }
            return out;
        });
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("players", list);
        return Json.write(resp);
    }

    private String playersPost(HttpExchange ex, Map<String, String> form) throws Exception {
        String action = form.getOrDefault("action", "");
        String name = form.getOrDefault("name", "");
        String reason = form.getOrDefault("reason", "Kicked from the dashboard");
        boolean ok = sync(() -> switch (action) {
            case "kick" -> {
                Player p = Bukkit.getPlayerExact(name);
                if (p == null) yield false;
                p.kick(net.kyori.adventure.text.Component.text(reason));
                yield true;
            }
            case "ban" -> {
                banByName(name, reason);
                yield true;
            }
            case "unban" -> {
                pardonByName(name);
                yield true;
            }
            default -> false;
        });
        return "{\"ok\":" + ok + "}";
    }

    // ------------------------------------------------------------------ roles (LuckPerms)

    private String rolesGet(HttpExchange ex, Map<String, String> ignored) throws Exception {
        Map<String, Object> resp = new LinkedHashMap<>();
        boolean present = luckPerms.present();
        resp.put("luckperms", present);
        if (!present) {
            resp.put("groups", List.of());
            resp.put("players", List.of());
            return Json.write(resp);
        }
        // Gather online players (main thread), then read their groups off-thread.
        List<Map<String, Object>> base = sync(() -> {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", p.getName());
                row.put("uuid", p.getUniqueId().toString());
                out.add(row);
            }
            return out;
        });
        for (Map<String, Object> row : base) {
            row.put("groups", luckPerms.userGroups(UUID.fromString((String) row.get("uuid"))));
        }
        resp.put("groups", luckPerms.groups());
        resp.put("players", base);
        return Json.write(resp);
    }

    private String rolesPost(HttpExchange ex, Map<String, String> form) {
        if (!luckPerms.present()) return "{\"ok\":false,\"error\":\"luckperms-missing\"}";
        UUID uuid = parseUuid(form.get("uuid"));
        String group = form.getOrDefault("group", "");
        if (uuid == null) return "{\"ok\":false,\"error\":\"bad-uuid\"}";
        boolean ok = switch (form.getOrDefault("action", "")) {
            case "addGroup" -> luckPerms.addGroup(uuid, group);
            case "removeGroup" -> luckPerms.removeGroup(uuid, group);
            default -> false;
        };
        return "{\"ok\":" + ok + "}";
    }

    // ------------------------------------------------------------------ database browser

    private static final int DB_PAGE_SIZE = 50;

    /** GET /api/db?op=tables | op=rows&table=&search=&page= | op=player&name= (read-only introspection). */
    private String dbGet(HttpExchange ex, Map<String, String> ignored) {
        Map<String, String> q = parseForm(ex.getRequestURI().getRawQuery());
        String op = q.getOrDefault("op", "tables");
        try {
            switch (op) {
                case "tables": {
                    List<Map<String, Object>> out = new ArrayList<>();
                    for (String t : db.adminTables()) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("name", t);
                        Long total = null;
                        try {
                            total = db.adminSelect(t, null, null, 1, 0).total();
                        } catch (RuntimeException ignore) {
                        }
                        row.put("rows", total);
                        out.add(row);
                    }
                    Map<String, Object> resp = new LinkedHashMap<>();
                    resp.put("ok", true);
                    resp.put("tables", out);
                    return Json.write(resp);
                }
                case "rows": {
                    String table = q.getOrDefault("table", "");
                    String search = emptyToNull(q.get("search"));
                    int page = Math.max(0, parseIntOr(q.get("page"), 0));
                    DbAdmin.Page p = db.adminSelect(table, search, null, DB_PAGE_SIZE, page * DB_PAGE_SIZE);
                    return Json.write(pageJson(table, p, page));
                }
                case "player": {
                    return Json.write(playerJson(q.getOrDefault("name", "").trim()));
                }
                default:
                    return Json.write(Map.of("ok", false, "error", "bad-op"));
            }
        } catch (DbAdmin.DbAdminException e) {
            return Json.write(Map.of("ok", false, "error", String.valueOf(e.getMessage())));
        }
    }

    /** POST /api/db op=update|delete, table=, pk.<col>=… (WHERE), set.<col>=… (UPDATE). CSRF-guarded. */
    private String dbPost(HttpExchange ex, Map<String, String> form) {
        String op = form.getOrDefault("op", "");
        String table = form.getOrDefault("table", "");
        Map<String, String> where = collectPrefixed(form, "pk.");
        try {
            switch (op) {
                case "update": {
                    Map<String, String> set = collectPrefixed(form, "set.");
                    int n = db.adminUpdate(table, where, set);
                    audit(ex, "web-db-update", table, "where=" + where.keySet() + " set=" + set.keySet() + " rows=" + n);
                    return Json.write(Map.of("ok", true, "updated", n));
                }
                case "delete": {
                    int n = db.adminDelete(table, where);
                    audit(ex, "web-db-delete", table, "where=" + where + " rows=" + n);
                    return Json.write(Map.of("ok", true, "deleted", n));
                }
                default:
                    return Json.write(Map.of("ok", false, "error", "bad-op"));
            }
        } catch (DbAdmin.DbAdminException e) {
            return Json.write(Map.of("ok", false, "error", String.valueOf(e.getMessage())));
        }
    }

    /** All rows across every table that has a {@code uuid} column, for one player (resolved by name). */
    private Map<String, Object> playerJson(String name) {
        Map<String, Object> resp = new LinkedHashMap<>();
        if (name.isBlank()) {
            resp.put("ok", false);
            resp.put("error", "Enter a player name.");
            return resp;
        }
        UUID uuid = db.lookupUuidByName(name);
        if (uuid == null) {
            resp.put("ok", false);
            resp.put("error", "No account found for '" + name + "'.");
            return resp;
        }
        List<Map<String, Object>> groups = new ArrayList<>();
        for (String t : db.adminTables()) {
            List<DbAdmin.Column> cols = db.adminColumns(t);
            boolean hasUuid = cols.stream().anyMatch(c -> c.name().equalsIgnoreCase("uuid"));
            if (!hasUuid) continue;
            DbAdmin.Page p = db.adminSelect(t, null, Map.of("uuid", uuid.toString()), 200, 0);
            if (p.rows().isEmpty()) continue;
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("table", t);
            g.put("columns", columnsJson(p.columns()));
            g.put("rows", p.rows());
            g.put("total", p.total());
            groups.add(g);
        }
        resp.put("ok", true);
        resp.put("name", name);
        resp.put("uuid", uuid.toString());
        resp.put("groups", groups);
        return resp;
    }

    private Map<String, Object> pageJson(String table, DbAdmin.Page p, int page) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", true);
        resp.put("table", table);
        resp.put("columns", columnsJson(p.columns()));
        resp.put("rows", p.rows());
        resp.put("total", p.total());
        resp.put("page", page);
        resp.put("pageSize", DB_PAGE_SIZE);
        return resp;
    }

    private static List<Map<String, Object>> columnsJson(List<DbAdmin.Column> cols) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (DbAdmin.Column c : cols) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", c.name());
            m.put("type", c.type());
            m.put("pk", c.pk());
            out.add(m);
        }
        return out;
    }

    /** Collect form fields whose key starts with {@code prefix} into a map keyed by the suffix. */
    private static Map<String, String> collectPrefixed(Map<String, String> form, String prefix) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (e.getKey().startsWith(prefix)) out.put(e.getKey().substring(prefix.length()), e.getValue());
        }
        return out;
    }

    // ------------------------------------------------------------------ player data transfer

    /** GET /api/transfer?from=&to= — a read-only preview of what a transfer would move (no writes). */
    private String transferGet(HttpExchange ex, Map<String, String> ignored) {
        Map<String, String> q = parseForm(ex.getRequestURI().getRawQuery());
        try {
            return Json.write(transfer.preview(q.getOrDefault("from", ""), q.getOrDefault("to", "")));
        } catch (Throwable t) {
            return Json.write(Map.of("ok", false, "error", "Preview failed: " + t.getMessage()));
        }
    }

    /**
     * POST /api/transfer action=transfer, from=, to= — move all of {@code from}'s data onto {@code to}. Identity is
     * resolved on this (worker) thread — the destination lookup may block — then the write runs on the main thread
     * (it mutates plugin managers + world files). CSRF-guarded via {@link #api}; audited on success.
     */
    private String transferPost(HttpExchange ex, Map<String, String> form) throws Exception {
        if (!"transfer".equals(form.getOrDefault("action", ""))) {
            return Json.write(Map.of("ok", false, "error", "bad-action"));
        }
        String fromName = form.getOrDefault("from", "").trim();
        String toName = form.getOrDefault("to", "").trim();
        if (fromName.isEmpty() || toName.isEmpty()) {
            return Json.write(Map.of("ok", false, "error", "Enter both a source and a destination player name."));
        }
        UUID from = transfer.resolveExisting(fromName);
        if (from == null) {
            return Json.write(Map.of("ok", false,
                    "error", "No player found for source '" + fromName + "' (no account and never played here)."));
        }
        UUID to = transfer.resolveTarget(toName);
        if (to == null) {
            return Json.write(Map.of("ok", false,
                    "error", "Destination '" + toName + "' has never joined this server — have them log in once, then retry."));
        }
        // execute() self-manages threading: heavy IO (backup, SQL, world files) runs here on the worker thread; it hops
        // to the main thread only for the online guard + the quick in-memory manager reassigns.
        Map<String, Object> result = transfer.execute(from, fromName, to, toName);
        boolean ok = Boolean.TRUE.equals(result.get("ok"));
        String detail = "from=" + fromName + " (" + from + ") -> to=" + toName + " (" + to + ")"
                + (ok ? " sql=" + result.get("sql") + " warnings=" + result.get("warnings")
                      : " error=" + result.get("error"));
        // The most powerful dashboard action — record every attempt (success AND failure) and mirror the completed
        // move to the Discord security channel (high=true), like other high-severity security events.
        auditLog.record(ok ? "web-player-transfer" : "web-player-transfer-failed",
                plugin.getConfig().getString("web.username", "admin"), clientIp(ex), toName, detail, ok);
        return Json.write(result);
    }

    private void audit(HttpExchange ex, String action, String target, String detail) {
        try {
            String user = plugin.getConfig().getString("web.username", "admin");
            db.insertAudit(System.currentTimeMillis(), user, clientIp(ex), action, target, detail);
        } catch (Throwable ignored) {
        }
    }

    private static String emptyToNull(String s) {
        return (s == null || s.isBlank()) ? null : s;
    }

    private static int parseIntOr(String s, int def) {
        try {
            return s == null ? def : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    // ------------------------------------------------------------------ Bukkit helpers (main thread)

    @SuppressWarnings("deprecation")
    private void banByName(String name, String reason) {
        Bukkit.getBanList(BanList.Type.NAME).addBan(name, reason, null, "Dashboard");
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) online.kick(net.kyori.adventure.text.Component.text("Banned: " + reason));
    }

    @SuppressWarnings("deprecation")
    private void pardonByName(String name) {
        Bukkit.getBanList(BanList.Type.NAME).pardon(name);
    }

    @SuppressWarnings("deprecation")
    private UUID resolvePlayer(String name) {
        if (name == null || name.isBlank()) return null;
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online.getUniqueId();
        OfflinePlayer off = Bukkit.getOfflinePlayer(name);
        return off.hasPlayedBefore() ? off.getUniqueId() : null;
    }

    private String nameOf(UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getName();
        String n = Bukkit.getOfflinePlayer(uuid).getName();
        return n != null ? n : uuid.toString().substring(0, 8);
    }

    // ------------------------------------------------------------------ HTTP helpers

    private WebAuth.Session session(HttpExchange ex) {
        return auth.validate(cookie(ex, COOKIE));
    }

    private <T> T sync(Callable<T> c) throws Exception {
        if (Bukkit.isPrimaryThread()) return c.call();
        return Bukkit.getScheduler().callSyncMethod(plugin, c).get(5, TimeUnit.SECONDS);
    }

    private static String result(FactionManager.Result r) {
        if (r == null) return "{\"ok\":false,\"error\":\"bad-action\"}";
        if (r == FactionManager.Result.OK) return "{\"ok\":true}";
        return "{\"ok\":false,\"error\":\"" + FactionManager.messageKey(r) + "\"}";
    }

    private static UUID parseUuid(String s) {
        try {
            return s == null ? null : UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static long mb(long bytes) {
        return bytes / (1024 * 1024);
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static boolean isLoopback(String host) {
        if (host == null || host.isBlank()) return false; // blank binds all interfaces
        String h = host.trim();
        return h.equals("127.0.0.1") || h.equalsIgnoreCase("localhost") || h.equals("::1");
    }

    private static String clientIp(HttpExchange ex) {
        InetSocketAddress a = ex.getRemoteAddress();
        return a == null || a.getAddress() == null ? "?" : a.getAddress().getHostAddress();
    }

    private static String header(HttpExchange ex, String name) {
        List<String> v = ex.getRequestHeaders().get(name);
        return (v == null || v.isEmpty()) ? null : v.get(0);
    }

    private static String cookie(HttpExchange ex, String name) {
        List<String> cookies = ex.getRequestHeaders().get("Cookie");
        if (cookies == null) return null;
        for (String header : cookies) {
            for (String part : header.split(";")) {
                String p = part.trim();
                int eq = p.indexOf('=');
                if (eq > 0 && p.substring(0, eq).equals(name)) return p.substring(eq + 1);
            }
        }
        return null;
    }

    private static Map<String, String> parseForm(String body) {
        Map<String, String> out = new LinkedHashMap<>();
        if (body == null || body.isBlank()) return out;
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq < 0) {
                out.put(decode(pair), "");
            } else {
                out.put(decode(pair.substring(0, eq)), decode(pair.substring(eq + 1)));
            }
        }
        return out;
    }

    private static String decode(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void safe500(HttpExchange ex) throws IOException {
        send(ex, 500, "text/plain", "Internal error");
    }

    private void redirect(HttpExchange ex, String location) throws IOException {
        ex.getResponseHeaders().add("Location", location);
        commonHeaders(ex);
        ex.sendResponseHeaders(302, -1);
        ex.close();
    }

    private void sendJson(HttpExchange ex, int status, String json) throws IOException {
        send(ex, status, "application/json; charset=utf-8", json);
    }

    private void send(HttpExchange ex, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", contentType);
        commonHeaders(ex);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void commonHeaders(HttpExchange ex) {
        ex.getResponseHeaders().add("X-Content-Type-Options", "nosniff");
        ex.getResponseHeaders().add("Referrer-Policy", "no-referrer");
        ex.getResponseHeaders().add("Cache-Control", "no-store");
    }

    private String loadResource(String path) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(path)) {
            if (in == null) return null;
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** Supplier that may throw (used by {@link #apiGet}). */
    private interface ThrowingSupplier {
        String get() throws Exception;
    }
}
