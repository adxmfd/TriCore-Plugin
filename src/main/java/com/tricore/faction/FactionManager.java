package com.tricore.faction;

import com.tricore.faction.api.FactionService;
import com.tricore.faction.war.WarManager;
import com.tricore.storage.FactionHistoryRow;
import com.tricore.storage.FactionRoleRow;
import com.tricore.storage.FactionRow;
import com.tricore.storage.RelationRow;
import com.tricore.storage.Storage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Owns the in-memory faction state (identity + relations) and mediates persistence via {@link Storage}.
 * Factions are global and few, so all of them are cached; a member index maps each player to their
 * faction. Reads/writes happen on the main thread (command handlers); the maps are concurrent so the
 * faction-list embed and the async initial load can touch them safely.
 */
public final class FactionManager implements FactionService {

    private static final Pattern VALID_NAME = Pattern.compile("[A-Za-z0-9_]{2,16}");
    private static final Pattern VALID_TAG = Pattern.compile("[A-Za-z0-9]{1,6}"); // 1-6 characters
    private static final Pattern VALID_ROLE = Pattern.compile("[A-Za-z0-9_]{1,16}");

    /** Outcome of a faction operation, mapped to a message by the command layer. */
    public enum Result {
        OK, NAME_TAKEN, INVALID_NAME, INVALID_TAG, INVALID_COLOR, TAG_TAKEN,
        ALREADY_IN_FACTION, NOT_IN_FACTION, NOT_LEADER, LEADER_CANNOT_LEAVE, NOT_FOUND, NOT_INVITED,
        TARGET_IN_FACTION, TARGET_NOT_IN_FACTION, SELF, FULL,
        NO_PERM, ROLE_EXISTS, ROLE_NOT_FOUND, ROLE_PROTECTED, RANK_TOO_HIGH, INVALID_RANK,
        // Season 2 diplomacy + identity outcomes
        ALLY_REQUESTED, NOW_ALLIED, ALREADY_ALLIED, RIVAL_SET, NEUTRAL_SET, AT_WAR, INVALID_BANNER, NO_HQ
    }

    /** Maps a {@link Result} to its {@code messages.yml} key stem under {@code faction.} (shared by commands + GUIs). */
    public static String messageKey(Result r) {
        return switch (r) {
            case OK -> "ok";
            case NAME_TAKEN -> "name-taken";
            case INVALID_NAME -> "invalid-name";
            case INVALID_TAG -> "invalid-tag";
            case INVALID_COLOR -> "invalid-color";
            case TAG_TAKEN -> "tag-taken";
            case ALREADY_IN_FACTION -> "already-in";
            case NOT_IN_FACTION -> "not-in";
            case NOT_LEADER -> "not-leader";
            case LEADER_CANNOT_LEAVE -> "leader-cant-leave";
            case NOT_FOUND -> "not-found";
            case NOT_INVITED -> "not-invited";
            case TARGET_IN_FACTION -> "target-in";
            case TARGET_NOT_IN_FACTION -> "target-not-in";
            case SELF -> "self";
            case FULL -> "full";
            case NO_PERM -> "no-perm";
            case ROLE_EXISTS -> "role-exists";
            case ROLE_NOT_FOUND -> "role-not-found";
            case ROLE_PROTECTED -> "role-protected";
            case RANK_TOO_HIGH -> "rank-too-high";
            case INVALID_RANK -> "invalid-rank";
            case ALLY_REQUESTED -> "ally-requested";
            case NOW_ALLIED -> "now-allied";
            case ALREADY_ALLIED -> "already-allied";
            case RIVAL_SET -> "rival-set";
            case NEUTRAL_SET -> "neutral-set";
            case AT_WAR -> "at-war";
            case INVALID_BANNER -> "invalid-banner";
            case NO_HQ -> "no-hq";
        };
    }

    private final JavaPlugin plugin;
    private final Storage db;
    private volatile com.tricore.discord.DiscordBridge discord; // for the faction-list embed (optional)

    private final Map<String, Faction> byName = new ConcurrentHashMap<>();   // key = lowercased name
    private final Map<UUID, String> memberIndex = new ConcurrentHashMap<>(); // uuid -> lowercased name
    private final Map<UUID, Set<String>> invites = new ConcurrentHashMap<>(); // uuid -> invited faction keys
    // Shared ender chests: one live Inventory per faction (key = faction key). echestBlobs holds the raw
    // base64 loaded at startup, consumed the first time a faction's chest is opened.
    private final Map<String, Inventory> echests = new ConcurrentHashMap<>();
    private final Map<String, String> echestBlobs = new ConcurrentHashMap<>();
    /** Players with faction-chat toggled on (their normal chat routes to their faction). */
    private final Set<UUID> chatToggle = ConcurrentHashMap.newKeySet();
    private final MiniMessage mm = MiniMessage.miniMessage();

    /** Pending alliance offers: offerer key -> set of faction keys it has offered alliance to (transient). */
    private final Map<String, Set<String>> allyOffers = new ConcurrentHashMap<>();

    // Set after construction to avoid a wiring cycle; may be null very early.
    private volatile WarManager warManager;

    private volatile int maxMembers;
    private volatile int echestRows;
    private volatile String chatFormat;
    private volatile List<String> allowedColors = List.of();
    private volatile boolean freeColor;
    private volatile int historySize;

    public FactionManager(JavaPlugin plugin, Storage db) {
        this.plugin = plugin;
        this.db = db;
        reload();
        loadAll();
    }

    public void setDiscordBridge(com.tricore.discord.DiscordBridge discord) {
        this.discord = discord;
    }

    public void reload() {
        var c = plugin.getConfig();
        maxMembers = Math.max(1, c.getInt("factions.max-members", 20));
        echestRows = Math.max(1, Math.min(6, c.getInt("factions.echest-rows", 3))); // shared ender chest size (1-6 rows)
        chatFormat = c.getString("factions.chat-format",
                "<gray>[<green>FC</green>] <faction><name> <dark_gray>»</dark_gray> <message></gray>");
        allowedColors = List.copyOf(c.getStringList("factions.colors"));
        freeColor = c.getBoolean("factions.free-color", true); // faction tag colours: any colour by default
        historySize = Math.max(1, c.getInt("factions.history-size", 10));
    }

    public int historySize() { return historySize; }

    public void setWarManager(WarManager warManager) { this.warManager = warManager; }

    /** Loads all factions/members/relations off-thread and swaps them into the caches on the main thread. */
    public void loadAll() {
        db.execute(() -> {
            List<FactionRow> rows = db.loadFactions();
            Map<UUID, String> members = db.loadFactionMembers();
            List<RelationRow> relations = db.loadFactionRelations();
            Map<String, String> echestData = db.allFactionEchests();
            List<FactionRoleRow> roleRows = db.loadFactionRoles();
            Map<UUID, String> memberRoleRows = db.loadFactionMemberRoles();
            Bukkit.getScheduler().runTask(plugin, () -> {
                byName.clear();
                memberIndex.clear();
                echests.clear();
                echestBlobs.clear();
                echestData.forEach((name, blob) -> echestBlobs.put(name.toLowerCase(Locale.ROOT), blob));
                for (FactionRow r : rows) {
                    UUID leader = parseUuid(r.leader());
                    Faction f = new Faction(r.name(), r.tag(), r.color(), leader, r.created(), r.bold(), r.italic());
                    f.members().clear(); // members come from the members table
                    byName.put(f.key(), f);
                }
                for (Map.Entry<UUID, String> e : members.entrySet()) {
                    Faction f = byName.get(e.getValue().toLowerCase(Locale.ROOT));
                    if (f != null) {
                        f.members().add(e.getKey());
                        memberIndex.put(e.getKey(), f.key());
                    }
                }
                for (RelationRow rr : relations) {
                    Faction f = byName.get(rr.faction().toLowerCase(Locale.ROOT));
                    if (f != null) f.setRelation(rr.other(), Relation.fromString(rr.relation()));
                }
                // Custom roles, then each member's role assignment (the implicit Member role is seeded by the ctor).
                for (FactionRoleRow rr : roleRows) {
                    Faction f = byName.get(rr.faction().toLowerCase(Locale.ROOT));
                    if (f != null && !rr.name().equalsIgnoreCase("member")) {
                        f.putRole(new Role(rr.name(), rr.rank(), Perm.toSet(rr.perms())));
                    }
                }
                memberRoleRows.forEach((u, key) -> {
                    Faction f = getFactionOf(u);
                    if (f != null && f.roles().containsKey(key.toLowerCase(Locale.ROOT))) f.setMemberRole(u, key);
                });
            });
        });
    }

    // ------------------------------------------------------------------ lookups

    public Faction getFaction(String name) {
        return name == null ? null : byName.get(name.toLowerCase(Locale.ROOT));
    }

    public Faction getFactionOf(UUID uuid) {
        String key = memberIndex.get(uuid);
        return key == null ? null : byName.get(key);
    }

    public List<Faction> getFactions() {
        List<Faction> out = new ArrayList<>(byName.values());
        out.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        return Collections.unmodifiableList(out);
    }

    public boolean isValidTag(String tag) {
        return tag != null && VALID_TAG.matcher(tag).matches();
    }

    public int maxMembers() {
        return maxMembers;
    }

    public boolean freeColor() {
        return freeColor;
    }

    /** @return the configured colour palette (shown as swatches in GUIs even when free-colour is on). */
    public List<String> paletteColors() {
        return allowedColors;
    }

    /** @return true if {@code color} may be used (respects the free-colour / allowlist config). */
    public boolean colorAllowed(String color) {
        return isColorAllowed(color);
    }

    // ------------------------------------------------------------------ permissions (RBAC)

    /** True if {@code actor} may do {@code p} in their faction — the leader implicitly has every permission. */
    public boolean has(UUID actor, Perm p) {
        Faction f = getFactionOf(actor);
        if (f == null) return false;
        if (actor.equals(f.leader())) return true;
        Role r = f.roleOf(actor);
        return r != null && r.has(p);
    }

    /** Rank of a member: leader = MAX, custom role = its rank, default Member = 0. */
    private int rankOf(Faction f, UUID u) {
        if (u.equals(f.leader())) return Integer.MAX_VALUE;
        Role r = f.roleOf(u);
        return r != null ? r.rank() : 0;
    }

    // ------------------------------------------------------------------ mutations

    public Result create(UUID leader, String name, String tag) {
        if (getFactionOf(leader) != null) return Result.ALREADY_IN_FACTION;
        if (name == null || !VALID_NAME.matcher(name).matches()) return Result.INVALID_NAME;
        if (!isValidTag(tag)) return Result.INVALID_TAG;
        if (byName.containsKey(name.toLowerCase(Locale.ROOT))) return Result.NAME_TAKEN;
        if (tagInUse(tag, null)) return Result.TAG_TAKEN;

        String color = allowedColors.isEmpty() ? "white" : allowedColors.get(0);
        Faction f = new Faction(name, tag, color, leader, System.currentTimeMillis(), false, false);
        byName.put(f.key(), f);
        memberIndex.put(leader, f.key());
        db.execute(() -> {
            db.saveFaction(new FactionRow(f.name(), f.tag(), f.color(), leader.toString(), f.created(), false, false));
            db.setFactionMember(leader, f.name());
        });
        publishList();
        return Result.OK;
    }

    public Result disband(UUID actor) {
        Faction f = getFactionOf(actor);
        if (f == null) return Result.NOT_IN_FACTION;
        if (!actor.equals(f.leader())) return Result.NOT_LEADER;
        for (UUID m : f.members()) { memberIndex.remove(m); chatToggle.remove(m); }
        byName.remove(f.key());
        dropEchest(f.key());
        cleanupFactionState(f.key());
        db.execute(() -> db.deleteFaction(f.name()));
        publishList();
        return Result.OK;
    }

    public Result setTag(UUID actor, String tag) {
        Faction f = getFactionOf(actor);
        if (f == null) return Result.NOT_IN_FACTION;
        if (!has(actor, Perm.SET_TAG)) return Result.NO_PERM;
        if (!isValidTag(tag)) return Result.INVALID_TAG;
        if (tagInUse(tag, f.key())) return Result.TAG_TAKEN;
        f.tag(tag);
        persist(f);
        publishList();
        return Result.OK;
    }

    public Result setColor(UUID actor, String color) {
        Faction f = getFactionOf(actor);
        if (f == null) return Result.NOT_IN_FACTION;
        if (!has(actor, Perm.SET_COLOR)) return Result.NO_PERM;
        if (!isColorAllowed(color)) return Result.INVALID_COLOR;
        f.color(color);
        persist(f);
        publishList();
        return Result.OK;
    }

    /** Leader invites a player; the invite is transient (cleared on join/quit/restart). */
    public Result invite(UUID actor, UUID target) {
        Faction f = getFactionOf(actor);
        if (f == null) return Result.NOT_IN_FACTION;
        if (!has(actor, Perm.INVITE)) return Result.NO_PERM;
        if (getFactionOf(target) != null) return Result.TARGET_IN_FACTION;
        if (f.size() >= maxMembers) return Result.FULL;
        invites.computeIfAbsent(target, k -> ConcurrentHashMap.newKeySet()).add(f.key());
        return Result.OK;
    }

    public Result join(UUID uuid, String factionName) {
        if (getFactionOf(uuid) != null) return Result.ALREADY_IN_FACTION;
        Faction f = getFaction(factionName);
        if (f == null) return Result.NOT_FOUND;
        Set<String> inv = invites.get(uuid);
        if (inv == null || !inv.contains(f.key())) return Result.NOT_INVITED;
        if (f.size() >= maxMembers) return Result.FULL;
        f.members().add(uuid);
        memberIndex.put(uuid, f.key());
        inv.remove(f.key());
        db.execute(() -> db.setFactionMember(uuid, f.name()));
        return Result.OK;
    }

    public Result leave(UUID uuid) {
        Faction f = getFactionOf(uuid);
        if (f == null) return Result.NOT_IN_FACTION;
        if (uuid.equals(f.leader())) return Result.LEADER_CANNOT_LEAVE; // must transfer leadership or disband first
        f.members().remove(uuid);
        memberIndex.remove(uuid);
        f.setMemberRole(uuid, null);
        chatToggle.remove(uuid);
        db.execute(() -> db.removeFactionMember(uuid));
        return Result.OK;
    }

    public Result kick(UUID actor, UUID target) {
        Faction f = getFactionOf(actor);
        if (f == null) return Result.NOT_IN_FACTION;
        if (!has(actor, Perm.KICK)) return Result.NO_PERM;
        if (target.equals(actor)) return Result.SELF;
        if (!f.isMember(target)) return Result.TARGET_NOT_IN_FACTION;
        if (rankOf(f, actor) <= rankOf(f, target)) return Result.RANK_TOO_HIGH; // can't kick peers/superiors
        f.members().remove(target);
        memberIndex.remove(target);
        f.setMemberRole(target, null);
        chatToggle.remove(target);
        db.execute(() -> db.removeFactionMember(target));
        return Result.OK;
    }

    public Result transfer(UUID actor, UUID target) {
        Faction f = getFactionOf(actor);
        if (f == null) return Result.NOT_IN_FACTION;
        if (!actor.equals(f.leader())) return Result.NOT_LEADER;
        if (!f.isMember(target)) return Result.TARGET_NOT_IN_FACTION;
        f.leader(target);
        persist(f);
        return Result.OK;
    }

    /**
     * Player-driven diplomacy. ALLY needs mutual acceptance (the first call requests, the reciprocal call
     * seals it on both sides); RIVAL is a unilateral social stance (no PvP/grief effect); NEUTRAL clears the
     * stance (and dissolves an alliance on both sides). Wars are handled separately by the war system.
     */
    public Result setRelation(UUID actor, String otherName, Relation relation) {
        Faction f = getFactionOf(actor);
        if (f == null) return Result.NOT_IN_FACTION;
        if (!has(actor, Perm.SET_RELATION)) return Result.NO_PERM;
        Faction other = getFaction(otherName);
        if (other == null) return Result.NOT_FOUND;
        if (other.key().equals(f.key())) return Result.SELF;

        if (relation == Relation.ALLY) {
            if (f.relationTo(other.name()) == Relation.ALLY) return Result.ALREADY_ALLIED;
            WarManager wm = warManager;
            if (wm != null && wm.areAtWar(f.key(), other.key())) return Result.AT_WAR;
            Set<String> theirOffers = allyOffers.get(other.key());
            if (theirOffers != null && theirOffers.remove(f.key())) {
                // They had already offered — this seals a mutual alliance.
                Set<String> mine = allyOffers.get(f.key());
                if (mine != null) mine.remove(other.key());
                applyRelationBoth(f, other, Relation.ALLY);
                recordFactionEvent(f, "RELATION", null, "Allied with " + other.name());
                recordFactionEvent(other, "RELATION", null, "Allied with " + f.name());
                announce(other.key(), Component.text("🤝 You are now allied with " + f.name() + ".", NamedTextColor.GREEN));
                publishList();
                return Result.NOW_ALLIED;
            }
            allyOffers.computeIfAbsent(f.key(), k -> ConcurrentHashMap.newKeySet()).add(other.key());
            announce(other.key(), Component.text("🤝 " + f.name() + " offers an alliance. Use /f ally "
                    + f.name() + " to accept.", NamedTextColor.AQUA));
            return Result.ALLY_REQUESTED;
        }

        if (relation == Relation.RIVAL) {
            if (f.relationTo(other.name()) == Relation.ALLY) applyRelationBoth(f, other, Relation.NEUTRAL);
            clearAllyOffer(f.key(), other.key());
            applyRelationOne(f, other, Relation.RIVAL);
            recordFactionEvent(f, "RELATION", null, "Declared " + other.name() + " a rival");
            publishList();
            return Result.RIVAL_SET;
        }

        // NEUTRAL — clear the stance both ways if it was an alliance, else just our side.
        clearAllyOffer(f.key(), other.key());
        if (f.relationTo(other.name()) == Relation.ALLY || other.relationTo(f.name()) == Relation.ALLY) {
            applyRelationBoth(f, other, Relation.NEUTRAL);
        } else {
            applyRelationOne(f, other, Relation.NEUTRAL);
        }
        publishList();
        return Result.NEUTRAL_SET;
    }

    private void clearAllyOffer(String aKey, String bKey) {
        Set<String> a = allyOffers.get(aKey);
        if (a != null) a.remove(bKey);
        Set<String> b = allyOffers.get(bKey);
        if (b != null) b.remove(aKey);
    }

    /** Applies a relation on BOTH factions (used for alliances and for clearing them). */
    private void applyRelationBoth(Faction a, Faction b, Relation rel) {
        a.setRelation(b.name(), rel);
        b.setRelation(a.name(), rel);
        String an = a.name(), bn = b.name();
        db.execute(() -> {
            if (rel == Relation.NEUTRAL) {
                db.clearFactionRelation(an, bn);
                db.clearFactionRelation(bn, an);
            } else {
                db.setFactionRelation(an, bn, rel.name());
                db.setFactionRelation(bn, an, rel.name());
            }
        });
    }

    /** Applies a relation on ONE faction's side only (used for unilateral rivalries). */
    private void applyRelationOne(Faction a, Faction b, Relation rel) {
        a.setRelation(b.name(), rel);
        String an = a.name(), bn = b.name();
        db.execute(() -> {
            if (rel == Relation.NEUTRAL) db.clearFactionRelation(an, bn);
            else db.setFactionRelation(an, bn, rel.name());
        });
    }

    private void announce(String factionKey, Component msg) {
        Faction f = byName.get(factionKey);
        if (f == null) return;
        for (UUID m : f.members()) {
            Player p = Bukkit.getPlayer(m);
            if (p != null && p.isOnline()) p.sendMessage(msg);
        }
    }

    // ---- admin helpers (bypass leadership; used by GUIs / Discord / web later) ----

    public Result adminDisband(String factionName) {
        Faction f = getFaction(factionName);
        if (f == null) return Result.NOT_FOUND;
        for (UUID m : f.members()) { memberIndex.remove(m); chatToggle.remove(m); }
        byName.remove(f.key());
        dropEchest(f.key());
        cleanupFactionState(f.key());
        db.execute(() -> db.deleteFaction(f.name()));
        publishList();
        return Result.OK;
    }

    /** Admin: rename a faction's tag (bypasses leadership). */
    public Result adminSetTag(String factionName, String tag) {
        Faction f = getFaction(factionName);
        if (f == null) return Result.NOT_FOUND;
        if (!isValidTag(tag)) return Result.INVALID_TAG;
        if (tagInUse(tag, f.key())) return Result.TAG_TAKEN;
        f.tag(tag);
        persist(f);
        publishList();
        return Result.OK;
    }

    /** Admin: recolour a faction's tag (bypasses leadership). */
    public Result adminSetColor(String factionName, String color) {
        Faction f = getFaction(factionName);
        if (f == null) return Result.NOT_FOUND;
        if (!isColorAllowed(color)) return Result.INVALID_COLOR;
        f.color(color);
        persist(f);
        publishList();
        return Result.OK;
    }

    /**
     * Admin: force a relation from {@code factionName} toward {@code otherName} (bypasses leadership and the
     * mutual-accept flow). ALLY is applied to both sides; RIVAL to the one side; NEUTRAL clears both sides.
     */
    public Result adminSetRelation(String factionName, String otherName, Relation relation) {
        Faction f = getFaction(factionName);
        if (f == null) return Result.NOT_FOUND;
        Faction other = getFaction(otherName);
        if (other == null) return Result.NOT_FOUND;
        if (other.key().equals(f.key())) return Result.SELF;
        clearAllyOffer(f.key(), other.key());
        if (relation == Relation.RIVAL) {
            if (f.relationTo(other.name()) == Relation.ALLY) applyRelationBoth(f, other, Relation.NEUTRAL);
            applyRelationOne(f, other, Relation.RIVAL);
        } else {
            applyRelationBoth(f, other, relation); // ALLY or NEUTRAL both-sided
        }
        publishList();
        return Result.OK;
    }

    /** Admin: remove a member from a faction (bypasses leadership; can't remove the leader — transfer first). */
    public Result adminKick(String factionName, UUID target) {
        Faction f = getFaction(factionName);
        if (f == null) return Result.NOT_FOUND;
        if (target.equals(f.leader())) return Result.NOT_LEADER; // transfer leadership before removing the leader
        if (!f.isMember(target)) return Result.TARGET_NOT_IN_FACTION;
        f.members().remove(target);
        memberIndex.remove(target);
        f.setMemberRole(target, null);
        chatToggle.remove(target);
        db.execute(() -> db.removeFactionMember(target));
        publishList();
        return Result.OK;
    }

    /**
     * Admin: force-add {@code target} to {@code factionName} (bypasses the invite/join flow; still respects the member
     * cap and refuses a player already in a faction). Mirrors {@link #join}'s persistence — updates the reverse index +
     * DB, so it survives a restart. Use {@link #resolvePlayerUuid(String)} to turn a typed name into the UUID.
     */
    public Result adminAdd(String factionName, UUID target) {
        Faction f = getFaction(factionName);
        if (f == null) return Result.NOT_FOUND;
        if (getFactionOf(target) != null) return Result.TARGET_IN_FACTION;
        if (f.size() >= maxMembers) return Result.FULL;
        f.members().add(target);
        memberIndex.put(target, f.key());
        Set<String> inv = invites.get(target);
        if (inv != null) inv.remove(f.key());
        db.execute(() -> db.setFactionMember(target, f.name()));
        publishList();
        return Result.OK;
    }

    /**
     * Resolve a player name to a UUID and deliver it to {@code onResolved} <b>on the main thread</b> (UUID, or null if
     * unknown). An exact ONLINE match resolves synchronously (no DB); otherwise the stored-account lookup runs on the
     * storage executor so the synchronized SQLite read never stalls a server tick, then hops back to the main thread —
     * so {@code onResolved} may safely mutate faction state / open menus. Call from the main thread.
     */
    public void resolvePlayerUuidAsync(String name, java.util.function.Consumer<UUID> onResolved) {
        if (onResolved == null) return;
        String trimmed = name == null ? "" : name.trim();
        Player online = trimmed.isEmpty() ? null : Bukkit.getPlayerExact(trimmed);
        if (online != null) {
            onResolved.accept(online.getUniqueId()); // already main-thread + no DB needed
            return;
        }
        if (trimmed.isEmpty()) {
            onResolved.accept(null);
            return;
        }
        db.execute(() -> {
            UUID u = db.lookupUuidByName(trimmed);
            Bukkit.getScheduler().runTask(plugin, () -> onResolved.accept(u));
        });
    }

    /** Admin: hand leadership of a faction to one of its existing members (bypasses leadership). */
    public Result adminTransfer(String factionName, UUID target) {
        Faction f = getFaction(factionName);
        if (f == null) return Result.NOT_FOUND;
        if (!f.isMember(target)) return Result.TARGET_NOT_IN_FACTION;
        f.leader(target);
        persist(f);
        publishList();
        return Result.OK;
    }

    /** Admin/web helper: create a faction on behalf of {@code leader} (bypasses the "one faction" self-check path). */
    public Result adminCreate(UUID leader, String name, String tag) {
        return create(leader, name, tag);
    }

    // ------------------------------------------------------------------ history

    /** Reads a faction's history log off-thread and delivers it on the main thread. */
    public void loadHistory(String factionName, int limit, Consumer<List<FactionHistoryRow>> callback) {
        Faction f = getFaction(factionName);
        String name = f != null ? f.name() : factionName;
        int lim = Math.max(1, limit);
        db.execute(() -> {
            List<FactionHistoryRow> rows = db.loadFactionHistory(name, lim);
            Bukkit.getScheduler().runTask(plugin, () -> callback.accept(rows));
        });
    }

    // ------------------------------------------------------------------ FactionService API (Season 2)

    @Override
    public boolean areAllies(Faction a, Faction b) {
        if (a == null || b == null || a.key().equals(b.key())) return false;
        // Alliances are mutual — both sides carry ALLY (admin/mutual-accept both write both rows).
        return a.relationTo(b.name()) == Relation.ALLY && b.relationTo(a.name()) == Relation.ALLY;
    }

    @Override
    public boolean areRivals(Faction a, Faction b) {
        if (a == null || b == null || a.key().equals(b.key())) return false;
        return a.relationTo(b.name()) == Relation.RIVAL || b.relationTo(a.name()) == Relation.RIVAL;
    }

    @Override
    public boolean areAtWar(Faction a, Faction b) {
        if (a == null || b == null) return false;
        WarManager wm = warManager;
        return wm != null && wm.areAtWar(a.key(), b.key());
    }

    @Override
    public void recordFactionEvent(Faction f, String type, String actor, String detail) {
        if (f == null) return;
        String name = f.name();
        long ts = System.currentTimeMillis();
        db.execute(() -> db.addFactionHistory(name, ts, type, actor, detail));
    }

    @Override
    public Set<Faction> getParticipatingFactions(Collection<UUID> players) {
        Set<Faction> out = new LinkedHashSet<>();
        if (players == null) return out;
        for (UUID u : players) {
            Faction f = getFactionOf(u);
            if (f != null) out.add(f);
        }
        return out;
    }

    // ------------------------------------------------------------------ tag styling (bold / italic)

    public Result toggleBold(UUID actor) {
        Faction f = getFactionOf(actor);
        if (f == null) return Result.NOT_IN_FACTION;
        if (!has(actor, Perm.SET_STYLE)) return Result.NO_PERM;
        f.bold(!f.bold());
        persist(f);
        publishList();
        return Result.OK;
    }

    public Result toggleItalic(UUID actor) {
        Faction f = getFactionOf(actor);
        if (f == null) return Result.NOT_IN_FACTION;
        if (!has(actor, Perm.SET_STYLE)) return Result.NO_PERM;
        f.italic(!f.italic());
        persist(f);
        publishList();
        return Result.OK;
    }

    // ------------------------------------------------------------------ roles (RBAC)

    public Result roleCreate(UUID actor, String name, int rank) {
        Faction f = getFactionOf(actor);
        if (f == null) return Result.NOT_IN_FACTION;
        if (!has(actor, Perm.MANAGE_ROLES)) return Result.NO_PERM;
        if (name == null || !VALID_ROLE.matcher(name).matches()) return Result.INVALID_NAME;
        if (name.equalsIgnoreCase("member") || name.equalsIgnoreCase("leader")) return Result.ROLE_PROTECTED;
        if (rank < 1) return Result.INVALID_RANK;
        if (rank >= rankOf(f, actor)) return Result.RANK_TOO_HIGH;
        if (f.roles().containsKey(name.toLowerCase(Locale.ROOT))) return Result.ROLE_EXISTS;
        Role r = new Role(name, rank, EnumSet.noneOf(Perm.class));
        f.putRole(r);
        String fn = f.name();
        db.execute(() -> db.saveFactionRole(new FactionRoleRow(fn, r.name(), r.rank(), Perm.bits(r.perms()))));
        return Result.OK;
    }

    public Result roleDelete(UUID actor, String name) {
        Faction f = getFactionOf(actor);
        if (f == null) return Result.NOT_IN_FACTION;
        if (!has(actor, Perm.MANAGE_ROLES)) return Result.NO_PERM;
        if (name.equalsIgnoreCase("member") || name.equalsIgnoreCase("leader")) return Result.ROLE_PROTECTED;
        Role r = f.roles().get(name.toLowerCase(Locale.ROOT));
        if (r == null) return Result.ROLE_NOT_FOUND;
        if (r.rank() >= rankOf(f, actor)) return Result.RANK_TOO_HIGH;
        // Demote everyone holding this role back to the default Member (in memory + DB).
        List<UUID> holders = new ArrayList<>();
        f.memberRoles().forEach((u, k) -> { if (k.equalsIgnoreCase(name)) holders.add(u); });
        for (UUID u : holders) {
            f.setMemberRole(u, null);
            db.execute(() -> db.setFactionMemberRole(u, null));
        }
        f.removeRole(name);
        String fn = f.name();
        db.execute(() -> db.deleteFactionRole(fn, name));
        return Result.OK;
    }

    public Result rolePerm(UUID actor, String name, Perm perm, boolean on) {
        Faction f = getFactionOf(actor);
        if (f == null) return Result.NOT_IN_FACTION;
        if (!has(actor, Perm.MANAGE_ROLES)) return Result.NO_PERM;
        if (name.equalsIgnoreCase("member") || name.equalsIgnoreCase("leader")) return Result.ROLE_PROTECTED;
        Role r = f.roles().get(name.toLowerCase(Locale.ROOT));
        if (r == null) return Result.ROLE_NOT_FOUND;
        if (r.rank() >= rankOf(f, actor)) return Result.RANK_TOO_HIGH;
        r.set(perm, on);
        String fn = f.name();
        db.execute(() -> db.saveFactionRole(new FactionRoleRow(fn, r.name(), r.rank(), Perm.bits(r.perms()))));
        return Result.OK;
    }

    public Result setRole(UUID actor, UUID target, String name) {
        Faction f = getFactionOf(actor);
        if (f == null) return Result.NOT_IN_FACTION;
        if (!has(actor, Perm.ASSIGN_ROLES)) return Result.NO_PERM;
        if (!f.isMember(target)) return Result.TARGET_NOT_IN_FACTION;
        if (target.equals(f.leader())) return Result.ROLE_PROTECTED;          // never reassign the leader
        if (rankOf(f, target) >= rankOf(f, actor)) return Result.RANK_TOO_HIGH;
        if (name.equalsIgnoreCase("member")) {                                // back to the default role
            f.setMemberRole(target, null);
            db.execute(() -> db.setFactionMemberRole(target, null));
            return Result.OK;
        }
        Role r = f.roles().get(name.toLowerCase(Locale.ROOT));
        if (r == null) return Result.ROLE_NOT_FOUND;
        if (r.rank() >= rankOf(f, actor)) return Result.RANK_TOO_HIGH;        // can't grant a role at/above your own
        f.setMemberRole(target, r.name());
        String assigned = r.name();
        db.execute(() -> db.setFactionMemberRole(target, assigned));
        return Result.OK;
    }

    // ------------------------------------------------------------------ faction chat

    public boolean isFactionChat(UUID u) {
        return chatToggle.contains(u);
    }

    /** Toggles faction chat and returns the NEW state. */
    public boolean toggleFactionChat(UUID u) {
        if (chatToggle.contains(u)) { chatToggle.remove(u); return false; }
        chatToggle.add(u);
        return true;
    }

    public void clearFactionChat(UUID u) {
        chatToggle.remove(u);
    }

    /**
     * Delivers one message to the sender's online faction members only (never global/Discord). {@code msg}
     * is inserted as a literal component (injection-safe, like the chat renderer); only {@code chat-format}
     * is parsed as MiniMessage. Safe to call from the async chat thread. Auto-untoggles a factionless sender.
     */
    public Result sendFactionChat(Player src, Component msg) {
        Faction f = getFactionOf(src.getUniqueId());
        if (f == null) {
            chatToggle.remove(src.getUniqueId());
            return Result.NOT_IN_FACTION;
        }
        Component line = mm.deserialize(chatFormat,
                Placeholder.component("faction", tagComponent(src.getUniqueId())),
                Placeholder.component("name", Component.text(src.getName())),
                Placeholder.component("message", msg));
        for (UUID m : f.members()) {
            Player p = Bukkit.getPlayer(m);
            if (p != null && p.isOnline()) p.sendMessage(line);
        }
        plugin.getLogger().info("[FC][" + f.name() + "] " + src.getName() + ": "
                + PlainTextComponentSerializer.plainText().serialize(msg));
        return Result.OK;
    }

    // ------------------------------------------------------------------ presentation

    /** @return the coloured {@code [TAG]} component for a player's faction (with trailing space), or empty. */
    public Component tagComponent(UUID uuid) {
        Faction f = getFactionOf(uuid);
        if (f == null) return Component.empty();
        return Component.text("[" + f.tag() + "] ").color(color(f.color()))
                .decoration(TextDecoration.BOLD, f.bold())
                .decoration(TextDecoration.ITALIC, f.italic());
    }

    public TextColor color(String name) {
        if (name == null || name.isBlank()) return NamedTextColor.WHITE;
        if (name.startsWith("#")) {
            TextColor c = TextColor.fromHexString(name);
            return c != null ? c : NamedTextColor.WHITE;
        }
        TextColor c = NamedTextColor.NAMES.value(name.toLowerCase(Locale.ROOT));
        return c != null ? c : NamedTextColor.WHITE;
    }

    // ------------------------------------------------------------------ lifecycle

    /** Clears a player's pending invites + faction-chat toggle on quit. */
    public void handleQuit(UUID uuid) {
        invites.remove(uuid);
        chatToggle.remove(uuid);
    }

    /**
     * Called when a player's account is deleted (unregister / admin unregister). If they lead a faction it
     * is disbanded (a leaderless faction would be unmanageable); otherwise they are simply removed. Keeps
     * the in-memory caches in step with the account deletion so a reused offline UUID can't inherit a
     * membership. Runs on the main thread.
     */
    public void handleAccountDeleted(UUID uuid) {
        Faction f = getFactionOf(uuid);
        if (f == null) return;
        if (uuid.equals(f.leader())) {
            for (UUID m : f.members()) { memberIndex.remove(m); chatToggle.remove(m); }
            byName.remove(f.key());
            dropEchest(f.key());
            cleanupFactionState(f.key());
            db.execute(() -> db.deleteFaction(f.name()));
            publishList();
        } else {
            f.members().remove(uuid);
            memberIndex.remove(uuid);
            f.setMemberRole(uuid, null);
            chatToggle.remove(uuid);
            db.execute(() -> db.removeFactionMember(uuid));
        }
    }

    // ------------------------------------------------------------------ ender chest (shared per faction)

    /** Opens the caller's faction ender chest (a single shared inventory all members edit live). */
    public Result openEchest(Player player) {
        Faction f = getFactionOf(player.getUniqueId());
        if (f == null) return Result.NOT_IN_FACTION;
        if (!has(player.getUniqueId(), Perm.USE_ECHEST)) return Result.NO_PERM;
        player.openInventory(getOrCreateEchest(f));
        return Result.OK;
    }

    /**
     * Admin: open ANY faction's shared ender chest for {@code viewer} (bypasses membership/perm). It is the same live
     * inventory members use, so edits are real and are persisted by {@link FactionEchestListener} when {@code viewer}
     * closes it. Main thread only.
     */
    public Result adminOpenEchest(Player viewer, String factionName) {
        Faction f = getFaction(factionName);
        if (f == null) return Result.NOT_FOUND;
        viewer.openInventory(getOrCreateEchest(f));
        return Result.OK;
    }

    /** Lazily builds (deserialising the stored blob) or returns the shared inventory for a faction. Main thread. */
    private Inventory getOrCreateEchest(Faction f) {
        String key = f.key();
        Inventory existing = echests.get(key);
        if (existing != null) return existing;
        ItemStack[] stored = deserializeItems(echestBlobs.remove(key));
        int size = echestRows * 9;
        if (stored.length > size) size = Math.min(54, ((stored.length + 8) / 9) * 9); // never drop items if rows shrank
        Component title = Component.text("[" + f.tag() + "] ", color(f.color()))
                .decoration(TextDecoration.BOLD, f.bold())
                .decoration(TextDecoration.ITALIC, f.italic())
                .append(Component.text("Ender Chest", NamedTextColor.DARK_GRAY));
        FactionEchestHolder holder = new FactionEchestHolder(key);
        Inventory inv = Bukkit.createInventory(holder, size, title);
        holder.inventory(inv);
        for (int i = 0; i < stored.length && i < size; i++) {
            if (stored[i] != null) inv.setItem(i, stored[i]);
        }
        echests.put(key, inv);
        return inv;
    }

    /** Persists one faction's live ender chest (called when a viewer closes it). Skips disbanded factions. */
    public void saveEchest(String factionKey) {
        Inventory inv = echests.get(factionKey);
        if (inv == null) return;
        Faction f = byName.get(factionKey);
        if (f == null) { // disbanded while open — drop it, never resurrect a deleted faction's chest
            echests.remove(factionKey);
            return;
        }
        String name = f.name();
        String data = serializeItems(inv.getContents());
        db.execute(() -> db.saveFactionEchest(name, data));
    }

    /** Persists every open ender chest (called on plugin disable, before the DB executor is drained). */
    public void saveAllEchests() {
        for (Map.Entry<String, Inventory> e : echests.entrySet()) {
            Faction f = byName.get(e.getKey());
            if (f == null) continue;
            String name = f.name();
            String data = serializeItems(e.getValue().getContents());
            db.execute(() -> db.saveFactionEchest(name, data));
        }
    }

    /** Drops a faction's cached ender chest (on disband). DB rows are removed by {@code deleteFaction}. */
    private void dropEchest(String key) {
        echests.remove(key);
        echestBlobs.remove(key);
    }

    /**
     * Clears in-memory state tied to a faction that is being removed (ally offers + active/pending wars). The
     * DB rows are removed by {@code deleteFaction}'s cascade; this keeps the caches in step so a reused name
     * can't inherit stale wars/offers.
     */
    private void cleanupFactionState(String key) {
        allyOffers.remove(key);
        allyOffers.values().forEach(s -> s.remove(key));
        WarManager wm = warManager;
        if (wm != null) wm.removeFaction(key);
    }

    /** Serialises inventory contents to a base64 blob (per-slot, so nulls/gaps are preserved). */
    private static String serializeItems(ItemStack[] contents) {
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream();
             DataOutputStream out = new DataOutputStream(bos)) {
            out.writeInt(contents.length);
            for (ItemStack it : contents) {
                if (it == null || it.getType().isAir()) {
                    out.writeInt(0);
                } else {
                    byte[] b = it.serializeAsBytes();
                    out.writeInt(b.length);
                    out.write(b);
                }
            }
            return Base64.getEncoder().encodeToString(bos.toByteArray());
        } catch (Exception e) {
            return "";
        }
    }

    /** Reverse of {@link #serializeItems}; returns an empty array on any error (never throws). */
    private static ItemStack[] deserializeItems(String data) {
        if (data == null || data.isBlank()) return new ItemStack[0];
        try {
            byte[] raw = Base64.getDecoder().decode(data);
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw))) {
                int n = in.readInt();
                ItemStack[] arr = new ItemStack[Math.max(0, n)];
                for (int i = 0; i < n; i++) {
                    int len = in.readInt();
                    if (len <= 0) continue;
                    byte[] b = new byte[len];
                    in.readFully(b);
                    arr[i] = ItemStack.deserializeBytes(b);
                }
                return arr;
            }
        } catch (Exception e) {
            return new ItemStack[0];
        }
    }

    // ------------------------------------------------------------------ helpers

    private boolean isColorAllowed(String color) {
        if (color == null || color.isBlank()) return false;
        if (freeColor) return color.startsWith("#")
                ? TextColor.fromHexString(color) != null
                : NamedTextColor.NAMES.value(color.toLowerCase(Locale.ROOT)) != null;
        return allowedColors.contains(color.toLowerCase(Locale.ROOT));
    }

    private boolean tagInUse(String tag, String exceptKey) {
        for (Faction f : byName.values()) {
            if (exceptKey != null && f.key().equals(exceptKey)) continue;
            if (f.tag().equalsIgnoreCase(tag)) return true;
        }
        return false;
    }

    private void persist(Faction f) {
        db.execute(() -> db.saveFaction(rowOf(f)));
    }

    /** Builds a {@link FactionRow} snapshot of {@code f} (called on the DB thread; f fields only mutate on main). */
    private FactionRow rowOf(Faction f) {
        return new FactionRow(f.name(), f.tag(), f.color(),
                f.leader() == null ? null : f.leader().toString(), f.created(), f.bold(), f.italic());
    }

    private static UUID parseUuid(String s) {
        if (s == null) return null;
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Pushes the current faction list to the Discord faction-list channel (if configured). Resolves each
     * leader to their Discord mention when linked, otherwise their in-game name — off the main thread,
     * since it reads the account store.
     */
    public void publishList() {
        com.tricore.discord.DiscordBridge d = discord;
        if (d == null) return;
        // Snapshot on the (main) thread — including the leader's IN-GAME NAME, since Bukkit.getOfflinePlayer
        // must not be touched off-thread. Only the Discord-link lookup (a DB read) happens off-thread.
        record Raw(String name, String tag, UUID leader, String leaderName, int members) {}
        List<Raw> raw = new ArrayList<>();
        for (Faction f : getFactions()) {
            raw.add(new Raw(f.name(), f.tag(), f.leader(), nameOf(f.leader()), f.size()));
        }
        db.execute(() -> {
            List<com.tricore.discord.DiscordBridge.FactionSummary> out = new ArrayList<>();
            for (Raw r : raw) {
                out.add(new com.tricore.discord.DiscordBridge.FactionSummary(
                        r.name(), r.tag(), leaderDisplay(r.leader(), r.leaderName()), r.members()));
            }
            d.updateFactionList(out);
        });
    }

    /** Leader as a Discord mention if their account is linked, else the pre-resolved in-game name. */
    private String leaderDisplay(UUID leader, String fallbackName) {
        if (leader == null) return "—";
        var account = db.loadAccount(leader); // DB read — safe on the storage thread
        if (account != null && account.discordId() != null && !account.discordId().isBlank()) {
            return "<@" + account.discordId() + ">";
        }
        return fallbackName;
    }

    /** Resolves an in-game name for a UUID. Must be called on the main thread (touches Bukkit). */
    private static String nameOf(UUID uuid) {
        if (uuid == null) return "—";
        var online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getName();
        String n = Bukkit.getOfflinePlayer(uuid).getName();
        return n != null ? n : uuid.toString().substring(0, 8);
    }

    /** Maps a stored relation key (lowercased) back to the faction's proper-cased display name. */
    public String displayName(String factionName) {
        Faction f = getFaction(factionName);
        return f != null ? f.name() : factionName;
    }
}
