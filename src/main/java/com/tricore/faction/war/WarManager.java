package com.tricore.faction.war;

import com.tricore.faction.Faction;
import com.tricore.faction.FactionManager;
import com.tricore.faction.Perm;
import com.tricore.storage.Storage;
import com.tricore.storage.WarRow;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Event-based faction wars: mutually-declared, prep-then-active, scored competitions that end on a target
 * score or a time limit. A war is ONLY a scoring overlay — it never changes block protection, PvP rules, or
 * grief guards, so the town, Monument, roads, faction HQs and community builds stay protected throughout.
 *
 * <p>PENDING declarations live in memory (they expire on restart); accepted wars persist as PREP/ACTIVE and
 * are removed when they end (the result is written to each faction's history + awarded prestige points).
 */
public final class WarManager {

    /** Outcome of a war command, mapped to a message by the command layer. */
    public enum WarResult {
        OK_DECLARED, OK_STARTED, NOT_IN_FACTION, NO_PERM, NOT_FOUND, SELF,
        ALREADY_AT_WAR, ALREADY_PENDING, NO_PENDING, ALLIED
    }

    private record Pending(String declarerKey, String targetKey, WarObjective objective, long created) {}

    private final JavaPlugin plugin;
    private final Storage db;
    private final FactionManager factions;
    private volatile com.tricore.discord.DiscordBridge discord;

    private final Map<String, War> wars = new ConcurrentHashMap<>();       // pairKey -> PREP/ACTIVE war
    private final Map<String, Pending> pending = new ConcurrentHashMap<>(); // pairKey -> pending declaration
    private BukkitTask ticker;

    private volatile int prepMinutes;
    private volatile int activeMinutes;
    private volatile int targetScore;
    private volatile WarObjective defaultObjective;

    public WarManager(JavaPlugin plugin, Storage db, FactionManager factions) {
        this.plugin = plugin;
        this.db = db;
        this.factions = factions;
        reload();
    }

    public void setDiscordBridge(com.tricore.discord.DiscordBridge discord) {
        this.discord = discord;
    }

    public void reload() {
        var c = plugin.getConfig();
        prepMinutes = Math.max(0, c.getInt("factions.war.prep-minutes", 1440));      // 24h default
        activeMinutes = Math.max(1, c.getInt("factions.war.active-minutes", 1440));  // 24h default
        targetScore = Math.max(0, c.getInt("factions.war.target-score", 50));        // 0 = time-only
        defaultObjective = WarObjective.fromString(c.getString("factions.war.default-objective", "KILLS"), WarObjective.KILLS);
    }

    /** Loads persisted PREP/ACTIVE wars into memory (off-thread read, main-thread swap). */
    public void load() {
        db.execute(() -> {
            List<WarRow> rows = db.loadWars();
            Bukkit.getScheduler().runTask(plugin, () -> {
                wars.clear();
                for (WarRow r : rows) {
                    War w = new War(r.factionA(), r.factionB(), WarState.fromString(r.state()),
                            WarObjective.fromString(r.objective(), WarObjective.KILLS),
                            r.prepUntil(), r.activeUntil(), r.scoreA(), r.scoreB(), r.targetScore());
                    wars.put(w.pairKey(), w);
                }
            });
        });
    }

    public void start() {
        stop();
        // Advance prep→active and end expired wars once a minute.
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L * 30, 20L * 60);
    }

    public void stop() {
        if (ticker != null) { ticker.cancel(); ticker = null; }
    }

    // ------------------------------------------------------------------ queries

    public boolean areAtWar(String factionKeyA, String factionKeyB) {
        War w = wars.get(War.pairKey(factionKeyA, factionKeyB));
        return w != null && w.state() == WarState.ACTIVE;
    }

    public War getWar(String factionKeyA, String factionKeyB) {
        return wars.get(War.pairKey(factionKeyA, factionKeyB));
    }

    /** All PREP/ACTIVE wars a faction is involved in. */
    public List<War> warsOf(String factionKey) {
        List<War> out = new ArrayList<>();
        for (War w : wars.values()) if (w.involves(factionKey)) out.add(w);
        return out;
    }

    // ------------------------------------------------------------------ declaration / acceptance

    public WarResult declareWar(UUID actor, String otherName, String objectiveArg) {
        Faction f = factions.getFactionOf(actor);
        if (f == null) return WarResult.NOT_IN_FACTION;
        if (!factions.has(actor, Perm.SET_RELATION)) return WarResult.NO_PERM;
        Faction other = factions.getFaction(otherName);
        if (other == null) return WarResult.NOT_FOUND;
        if (other.key().equals(f.key())) return WarResult.SELF;
        if (areAtWar(f.key(), other.key()) || wars.containsKey(War.pairKey(f.key(), other.key()))) {
            return WarResult.ALREADY_AT_WAR; // PREP counts as "already in a war"
        }
        if (factions.areAllies(f, other)) return WarResult.ALLIED; // break the alliance first

        String pairKey = War.pairKey(f.key(), other.key());
        Pending p = pending.get(pairKey);
        if (p != null && p.declarerKey().equals(other.key())) {
            // The other side already declared on us — this declaration accepts it.
            pending.remove(pairKey);
            startPrep(f, other, p.objective());
            return WarResult.OK_STARTED;
        }
        if (p != null && p.declarerKey().equals(f.key())) return WarResult.ALREADY_PENDING;

        WarObjective obj = WarObjective.fromString(objectiveArg, defaultObjective);
        pending.put(pairKey, new Pending(f.key(), other.key(), obj, System.currentTimeMillis()));
        // Notify the target faction.
        messageFaction(other.key(), Component.text("⚔ ", NamedTextColor.RED)
                .append(Component.text(f.name() + " has declared war on your faction (" + obj.name().toLowerCase(Locale.ROOT)
                        + "). Use /f war accept " + f.name() + " to accept.", NamedTextColor.YELLOW)));
        messageFaction(f.key(), Component.text("⚔ War declaration sent to " + other.name()
                + " — awaiting their acceptance.", NamedTextColor.GOLD));
        return WarResult.OK_DECLARED;
    }

    public WarResult acceptWar(UUID actor, String otherName) {
        Faction f = factions.getFactionOf(actor);
        if (f == null) return WarResult.NOT_IN_FACTION;
        if (!factions.has(actor, Perm.SET_RELATION)) return WarResult.NO_PERM;
        Faction other = factions.getFaction(otherName);
        if (other == null) return WarResult.NOT_FOUND;
        String pairKey = War.pairKey(f.key(), other.key());
        Pending p = pending.get(pairKey);
        if (p == null || !p.declarerKey().equals(other.key()) || !p.targetKey().equals(f.key())) {
            return WarResult.NO_PENDING;
        }
        pending.remove(pairKey);
        startPrep(f, other, p.objective());
        return WarResult.OK_STARTED;
    }

    private void startPrep(Faction f, Faction other, WarObjective objective) {
        long now = System.currentTimeMillis();
        long prepUntil = now + prepMinutes * 60_000L;
        long activeUntil = prepUntil + activeMinutes * 60_000L;
        War war = new War(f.name(), other.name(), prepMinutes > 0 ? WarState.PREP : WarState.ACTIVE,
                objective, prepUntil, activeUntil, 0, 0, targetScore);
        wars.put(war.pairKey(), war);
        persist(war);
        Component msg = Component.text("⚔ War: " + f.name() + " vs " + other.name()
                + " — objective " + objective.name().toLowerCase(Locale.ROOT)
                + (prepMinutes > 0 ? ". Prep phase: " + prepMinutes + " min." : ". It begins NOW!"), NamedTextColor.RED);
        broadcastWar(msg);
        factions.recordFactionEvent(f, "WAR", null, "War begun vs " + other.name() + " (" + objective.name().toLowerCase(Locale.ROOT) + ")");
        factions.recordFactionEvent(other, "WAR", null, "War begun vs " + f.name() + " (" + objective.name().toLowerCase(Locale.ROOT) + ")");
    }

    // ------------------------------------------------------------------ scoring

    /** Called from {@link WarListener} on a PvP kill. Scores KILLS wars only. */
    public void onKill(UUID killer, UUID victim) {
        if (killer == null || victim == null) return;
        Faction fk = factions.getFactionOf(killer);
        Faction fv = factions.getFactionOf(victim);
        if (fk == null || fv == null || fk.key().equals(fv.key())) return;
        War war = wars.get(War.pairKey(fk.key(), fv.key()));
        if (war == null || war.state() != WarState.ACTIVE || war.objective() != WarObjective.KILLS) return;
        war.addScore(fk.key(), 1);
        persist(war);
        announceScore(war);
        checkWin(war);
    }

    private void checkWin(War war) {
        if (war.targetScore() <= 0) return;
        if (war.scoreA() >= war.targetScore() || war.scoreB() >= war.targetScore()) {
            endWar(war, false);
        }
    }

    // ------------------------------------------------------------------ ending / admin

    /** Admin: force-stop a war between two factions. @return true if a war existed. */
    public boolean stopWar(String factionA, String factionB) {
        War war = wars.get(War.pairKey(factionA, factionB));
        pending.remove(War.pairKey(factionA, factionB));
        if (war == null) return false;
        endWar(war, true);
        return true;
    }

    /** Drops any war/pending declaration involving a faction (on disband / account deletion). */
    public void removeFaction(String factionKey) {
        String k = factionKey.toLowerCase(Locale.ROOT);
        pending.keySet().removeIf(pk -> {
            String[] parts = pk.split(" ");
            return parts.length == 2 && (parts[0].equals(k) || parts[1].equals(k));
        });
        for (War w : new ArrayList<>(wars.values())) {
            if (w.involves(k)) {
                wars.remove(w.pairKey());
                db.execute(() -> db.deleteWar(w.aKey(), w.bKey()));
            }
        }
    }

    private void endWar(War war, boolean adminStopped) {
        war.state(WarState.ENDED);
        wars.remove(war.pairKey());
        db.execute(() -> db.deleteWar(war.aKey(), war.bKey()));

        String winnerKey = war.leaderKey();
        Faction fa = factions.getFaction(war.aName());
        Faction fb = factions.getFaction(war.bName());
        String scoreLine = war.aName() + " " + war.scoreA() + " – " + war.scoreB() + " " + war.bName();

        if (adminStopped) {
            broadcastWar(Component.text("⚔ The war between " + war.aName() + " and " + war.bName()
                    + " was cancelled by an admin. (" + scoreLine + ")", NamedTextColor.GRAY));
            if (fa != null) factions.recordFactionEvent(fa, "WAR", null, "War vs " + war.bName() + " cancelled by admin (" + scoreLine + ")");
            if (fb != null) factions.recordFactionEvent(fb, "WAR", null, "War vs " + war.aName() + " cancelled by admin (" + scoreLine + ")");
            return;
        }

        if (winnerKey == null) {
            broadcastWar(Component.text("⚔ The war between " + war.aName() + " and " + war.bName()
                    + " ended in a DRAW. (" + scoreLine + ")", NamedTextColor.YELLOW));
            if (fa != null) factions.recordFactionEvent(fa, "WAR", null, "War vs " + war.bName() + " ended in a draw (" + scoreLine + ")");
            if (fb != null) factions.recordFactionEvent(fb, "WAR", null, "War vs " + war.aName() + " ended in a draw (" + scoreLine + ")");
            return;
        }

        String winnerName = war.nameOf(winnerKey);
        String loserName = war.nameOf(war.otherKey(winnerKey));
        broadcastWar(Component.text("⚔ " + winnerName + " has won the war against " + loserName
                + "! (" + scoreLine + ")", NamedTextColor.GOLD));
        Faction winner = factions.getFaction(winnerName);
        if (winner != null) {
            factions.recordFactionEvent(winner, "WAR", null, "Won the war vs " + loserName + " (" + scoreLine + ")");
        }
        Faction loser = factions.getFaction(loserName);
        if (loser != null) factions.recordFactionEvent(loser, "WAR", null, "Lost the war vs " + winnerName + " (" + scoreLine + ")");
    }

    // ------------------------------------------------------------------ scheduler tick

    private void tick() {
        long now = System.currentTimeMillis();
        for (War war : new ArrayList<>(wars.values())) {
            if (war.state() == WarState.PREP && now >= war.prepUntil()) {
                war.state(WarState.ACTIVE);
                persist(war);
                broadcastWar(Component.text("⚔ The war between " + war.aName() + " and " + war.bName()
                        + " is now ACTIVE — objective: " + war.objective().name().toLowerCase(Locale.ROOT)
                        + (war.targetScore() > 0 ? " (first to " + war.targetScore() + ")" : "") + "!", NamedTextColor.RED));
            } else if (war.state() == WarState.ACTIVE && war.activeUntil() > 0 && now >= war.activeUntil()) {
                endWar(war, false);
            }
        }
        // Expire stale pending declarations after the prep window's worth of time (safety net).
        long staleAfter = Math.max(30, prepMinutes) * 60_000L;
        pending.values().removeIf(p -> now - p.created() > staleAfter);
    }

    // ------------------------------------------------------------------ helpers

    private void persist(War war) {
        WarRow row = new WarRow(war.aKey(), war.bKey(), war.state().name(), war.objective().name(),
                war.prepUntil(), war.activeUntil(), war.scoreA(), war.scoreB(), war.targetScore());
        db.execute(() -> db.saveWar(row));
    }

    private void announceScore(War war) {
        Component msg = Component.text("⚔ " + war.aName() + " " + war.scoreA() + " – "
                + war.scoreB() + " " + war.bName()
                + (war.targetScore() > 0 ? " (to " + war.targetScore() + ")" : ""), NamedTextColor.RED);
        messageFaction(war.aKey(), msg);
        messageFaction(war.bKey(), msg);
    }

    private void messageFaction(String factionKey, Component msg) {
        Faction f = factions.getFaction(factionKey);
        if (f == null) return;
        for (UUID m : f.members()) {
            Player p = Bukkit.getPlayer(m);
            if (p != null && p.isOnline()) p.sendMessage(msg);
        }
    }

    private void broadcastWar(Component msg) {
        Bukkit.getServer().sendMessage(msg);
        com.tricore.discord.DiscordBridge d = discord;
        if (d != null) {
            d.relayBroadcast(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(msg));
        }
    }
}
