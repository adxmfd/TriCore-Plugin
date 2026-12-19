package com.tricore.dungeon.party;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Ephemeral in-RAM dungeon parties + invites ({@code dungeons-design.md} P4), TpaManager-shape: invite → accept →
 * expiry → cooldown, with quit handling and leader auto-transfer. All state lives on and is mutated from the main
 * thread. Parties are the unit the Gate enters a run with; the ready-check gates entry when {@code require-ready}.
 */
public final class DungeonPartyManager {

    private static final Component PREFIX = Component.text("[Party] ", NamedTextColor.AQUA);

    private final JavaPlugin plugin;

    private int maxSize;
    private int inviteExpirySeconds;
    private int inviteCooldownSeconds;
    private boolean requireReady;
    private boolean leaderTransferOnQuit;

    private final Map<UUID, DungeonParty> partyById = new HashMap<>();
    private final Map<UUID, UUID> playerToParty = new HashMap<>();
    /** target -> (partyId -> pending invite). */
    private final Map<UUID, Map<UUID, Pending>> invites = new HashMap<>();
    /** inviter -> epoch millis until which they may not invite again. */
    private final Map<UUID, Long> cooldownUntil = new HashMap<>();

    public DungeonPartyManager(JavaPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        var c = plugin.getConfig();
        maxSize = Math.max(1, c.getInt("dungeon.party.max-size", 5));
        inviteExpirySeconds = Math.max(1, c.getInt("dungeon.party.invite-expiry-seconds", 60));
        inviteCooldownSeconds = Math.max(0, c.getInt("dungeon.party.invite-cooldown-seconds", 15));
        requireReady = c.getBoolean("dungeon.party.require-ready", true);
        leaderTransferOnQuit = c.getBoolean("dungeon.party.leader-transfer-on-quit", true);
    }

    public boolean requireReady() {
        return requireReady;
    }

    public int maxSize() {
        return maxSize;
    }

    private record Pending(UUID partyId, UUID inviter, UUID target, BukkitTask expiry) {}

    // ------------------------------------------------------------------ lookups

    @Nullable
    public DungeonParty partyOf(Player player) {
        return player == null ? null : partyById.get(playerToParty.get(player.getUniqueId()));
    }

    @Nullable
    public DungeonParty partyOf(UUID player) {
        return player == null ? null : partyById.get(playerToParty.get(player));
    }

    // ------------------------------------------------------------------ invite / accept / deny

    public void invite(Player inviter, Player target) {
        UUID iid = inviter.getUniqueId(), tid = target.getUniqueId();
        if (iid.equals(tid)) {
            msg(inviter, "You cannot invite yourself.", NamedTextColor.RED);
            return;
        }
        long now = System.currentTimeMillis();
        long until = cooldownUntil.getOrDefault(iid, 0L);
        if (now < until) {
            msg(inviter, "Wait " + ((until - now + 999) / 1000) + "s before inviting again.", NamedTextColor.RED);
            return;
        }
        if (partyOf(target) != null) {
            msg(inviter, target.getName() + " is already in a party.", NamedTextColor.RED);
            return;
        }
        DungeonParty party = partyOf(inviter);
        if (party == null) party = createParty(inviter); // first invite auto-creates a party, you become leader
        if (party.size() >= maxSize) {
            msg(inviter, "Your party is full (" + maxSize + ").", NamedTextColor.RED);
            return;
        }
        Map<UUID, Pending> forTarget = invites.computeIfAbsent(tid, k -> new HashMap<>());
        Pending existing = forTarget.remove(party.id());
        if (existing != null) existing.expiry().cancel();
        final UUID partyId = party.id();
        BukkitTask expiry = Bukkit.getScheduler().runTaskLater(plugin,
                () -> expireInvite(tid, partyId), inviteExpirySeconds * 20L);
        forTarget.put(partyId, new Pending(partyId, iid, tid, expiry));
        if (inviteCooldownSeconds > 0) cooldownUntil.put(iid, now + inviteCooldownSeconds * 1000L);

        msg(inviter, "Invited " + target.getName() + " to your party.", NamedTextColor.GREEN);
        target.sendMessage(PREFIX.append(Component.text(inviter.getName()
                + " invited you to a dungeon party. /dparty accept " + inviter.getName(), NamedTextColor.AQUA)));
    }

    public void accept(Player target, @Nullable String inviterName) {
        Pending p = findInvite(target.getUniqueId(), inviterName);
        if (p == null) {
            msg(target, inviterName == null ? "No pending invite (or more than one — name the inviter)."
                    : "No pending invite from " + inviterName + ".", NamedTextColor.RED);
            return;
        }
        DungeonParty party = partyById.get(p.partyId());
        if (party == null) {
            msg(target, "That party no longer exists.", NamedTextColor.RED);
            clearInvite(target.getUniqueId(), p.partyId());
            return;
        }
        if (partyOf(target) != null) {
            msg(target, "You are already in a party — leave it first.", NamedTextColor.RED);
            return;
        }
        if (party.size() >= maxSize) {
            msg(target, "That party is now full.", NamedTextColor.RED);
            clearInvite(target.getUniqueId(), p.partyId());
            return;
        }
        clearInvite(target.getUniqueId(), p.partyId());
        party.add(target.getUniqueId());
        playerToParty.put(target.getUniqueId(), party.id());
        party.clearReady(); // roster changed — everyone re-readies
        broadcast(party, target.getName() + " joined the party (" + party.size() + "/" + maxSize + ").");
    }

    public void deny(Player target, @Nullable String inviterName) {
        Pending p = findInvite(target.getUniqueId(), inviterName);
        if (p == null) {
            msg(target, "No pending invite.", NamedTextColor.RED);
            return;
        }
        clearInvite(target.getUniqueId(), p.partyId());
        msg(target, "Invite denied.", NamedTextColor.YELLOW);
        Player inviter = Bukkit.getPlayer(p.inviter());
        if (inviter != null) msg(inviter, target.getName() + " denied your party invite.", NamedTextColor.YELLOW);
    }

    // ------------------------------------------------------------------ membership

    public void kick(Player leader, String targetName) {
        DungeonParty party = partyOf(leader);
        if (party == null || !party.isLeader(leader.getUniqueId())) {
            msg(leader, "Only the party leader can kick.", NamedTextColor.RED);
            return;
        }
        Player target = Bukkit.getPlayerExact(targetName);
        UUID tid = target != null ? target.getUniqueId() : null;
        if (tid == null || !party.isMember(tid) || tid.equals(leader.getUniqueId())) {
            msg(leader, "No such party member.", NamedTextColor.RED);
            return;
        }
        removeFromParty(tid, party);
        msg(target, "You were removed from the party.", NamedTextColor.YELLOW);
        broadcast(party, target.getName() + " was removed from the party.");
    }

    public void leave(Player player) {
        DungeonParty party = partyOf(player);
        if (party == null) {
            msg(player, "You are not in a party.", NamedTextColor.RED);
            return;
        }
        boolean wasLeader = party.isLeader(player.getUniqueId());
        removeFromParty(player.getUniqueId(), party);
        msg(player, "You left the party.", NamedTextColor.YELLOW);
        if (partyById.containsKey(party.id())) {
            String note = wasLeader && party.leader() != null
                    ? " " + nameOf(party.leader()) + " is now leader." : "";
            broadcast(party, player.getName() + " left the party." + note);
        }
    }

    public void disband(Player leader) {
        DungeonParty party = partyOf(leader);
        if (party == null || !party.isLeader(leader.getUniqueId())) {
            msg(leader, "Only the party leader can disband.", NamedTextColor.RED);
            return;
        }
        broadcast(party, "The party was disbanded.");
        for (UUID m : party.members()) playerToParty.remove(m);
        partyById.remove(party.id());
    }

    public void toggleReady(Player player) {
        DungeonParty party = partyOf(player);
        if (party == null) {
            msg(player, "You are not in a party.", NamedTextColor.RED);
            return;
        }
        boolean nowReady = !party.isReady(player.getUniqueId());
        party.setReady(player.getUniqueId(), nowReady);
        broadcast(party, player.getName() + (nowReady ? " is ready." : " is no longer ready.")
                + (party.allReady() ? " Party is READY." : ""));
    }

    public void list(Player player) {
        DungeonParty party = partyOf(player);
        if (party == null) {
            msg(player, "You are not in a party. /dparty invite <player> to start one.", NamedTextColor.YELLOW);
            return;
        }
        player.sendMessage(PREFIX.append(Component.text("Party (" + party.size() + "/" + maxSize + "):", NamedTextColor.AQUA)));
        for (UUID m : party.members()) {
            String tag = (party.isLeader(m) ? "§6★ leader " : "§7  ") + nameOf(m)
                    + (party.isReady(m) ? " §a[ready]" : (requireReady ? " §7[not ready]" : ""));
            player.sendMessage(Component.text(tag));
        }
    }

    // ------------------------------------------------------------------ lifecycle

    public void handleQuit(Player player) {
        UUID id = player.getUniqueId();
        // drop invites addressed to them
        Map<UUID, Pending> forTarget = invites.remove(id);
        if (forTarget != null) forTarget.values().forEach(p -> p.expiry().cancel());
        // drop invites they sent (any target, matching this inviter)
        for (Map<UUID, Pending> m : invites.values()) {
            m.values().removeIf(p -> {
                if (p.inviter().equals(id)) {
                    p.expiry().cancel();
                    return true;
                }
                return false;
            });
        }
        cooldownUntil.remove(id);
        // remove from their party (auto-transfer / disband handled below)
        DungeonParty party = partyOf(player);
        if (party != null) {
            boolean wasLeader = party.isLeader(id);
            removeFromParty(id, party);
            if (partyById.containsKey(party.id()) && wasLeader && leaderTransferOnQuit && party.leader() != null) {
                broadcast(party, player.getName() + " disconnected. " + nameOf(party.leader()) + " is now leader.");
            }
        }
    }

    public void shutdown() {
        for (Map<UUID, Pending> m : invites.values()) m.values().forEach(p -> p.expiry().cancel());
        invites.clear();
    }

    // ------------------------------------------------------------------ helpers

    private DungeonParty createParty(Player leader) {
        DungeonParty party = new DungeonParty(leader.getUniqueId());
        partyById.put(party.id(), party);
        playerToParty.put(leader.getUniqueId(), party.id());
        return party;
    }

    private void removeFromParty(UUID player, DungeonParty party) {
        playerToParty.remove(player);
        boolean empty = party.remove(player);
        if (empty) partyById.remove(party.id());
        else party.clearReady(); // roster changed
    }

    private void expireInvite(UUID target, UUID partyId) {
        Pending p = clearInvite(target, partyId);
        if (p == null) return;
        Player inviter = Bukkit.getPlayer(p.inviter());
        if (inviter != null) msg(inviter, "Your party invite to " + nameOf(target) + " expired.", NamedTextColor.YELLOW);
    }

    @Nullable
    private Pending findInvite(UUID target, @Nullable String inviterName) {
        Map<UUID, Pending> forTarget = invites.get(target);
        if (forTarget == null || forTarget.isEmpty()) return null;
        if (inviterName != null) {
            Player inviter = Bukkit.getPlayerExact(inviterName);
            if (inviter == null) return null;
            for (Pending p : forTarget.values()) if (p.inviter().equals(inviter.getUniqueId())) return p;
            return null;
        }
        return forTarget.size() == 1 ? forTarget.values().iterator().next() : null;
    }

    @Nullable
    private Pending clearInvite(UUID target, UUID partyId) {
        Map<UUID, Pending> forTarget = invites.get(target);
        if (forTarget == null) return null;
        Pending p = forTarget.remove(partyId);
        if (p != null) p.expiry().cancel();
        if (forTarget.isEmpty()) invites.remove(target);
        return p;
    }

    private void broadcast(DungeonParty party, String message) {
        for (UUID m : party.members()) {
            Player p = Bukkit.getPlayer(m);
            if (p != null) p.sendMessage(PREFIX.append(Component.text(message, NamedTextColor.AQUA)));
        }
    }

    private void msg(Player p, String message, NamedTextColor color) {
        p.sendMessage(PREFIX.append(Component.text(message, color)));
    }

    private static String nameOf(UUID id) {
        Player online = Bukkit.getPlayer(id);
        if (online != null) return online.getName();
        String cached = Bukkit.getOfflinePlayer(id).getName();
        return cached != null ? cached : "someone";
    }
}
