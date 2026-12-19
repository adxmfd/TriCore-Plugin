package com.tricore.storage;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One-shot copy of all persistent player/faction data from one {@link Storage} backend to another
 * (used by {@code /tricore migrate mysql} to move a live SQLite database into MySQL). It reads everything
 * from {@code source} and writes it into {@code target} using the target's own upsert methods, so the
 * migration is idempotent and re-runnable and never deletes the source. Transient state (login attempts,
 * sessions, and the forensic audit log) is intentionally not copied.
 */
public final class StorageMigrator {

    private StorageMigrator() {}

    /** Copies all data and returns per-table row counts (for reporting). Runs synchronously — call off-thread. */
    public static Map<String, Integer> migrate(Storage source, Storage target) {
        Map<String, Integer> counts = new LinkedHashMap<>();

        List<Account> accounts = source.allAccounts();
        for (Account a : accounts) target.saveAccount(a);
        counts.put("accounts", accounts.size());

        int homeCount = 0;
        for (Map.Entry<UUID, Map<String, Home>> e : source.allHomes().entrySet()) {
            for (Home h : e.getValue().values()) {
                target.saveHome(e.getKey(), h);
                homeCount++;
            }
        }
        counts.put("homes", homeCount);

        Map<UUID, ChatPrefs> prefs = source.allChatPrefs();
        prefs.forEach(target::saveChatPrefs);
        counts.put("chat_prefs", prefs.size());

        Map<String, Warp> warps = source.loadWarps();
        for (Warp w : warps.values()) target.saveWarp(w);
        counts.put("warps", warps.size());

        List<FactionRow> factions = source.loadFactions();
        for (FactionRow f : factions) target.saveFaction(f);
        counts.put("factions", factions.size());

        Map<UUID, String> members = source.loadFactionMembers();
        members.forEach(target::setFactionMember);
        counts.put("faction_members", members.size());

        List<RelationRow> relations = source.loadFactionRelations();
        for (RelationRow r : relations) target.setFactionRelation(r.faction(), r.other(), r.relation());
        counts.put("faction_relations", relations.size());

        Map<String, String> echests = source.allFactionEchests();
        echests.forEach(target::saveFactionEchest);
        counts.put("faction_echest", echests.size());
        // The faction_history log and active wars are transient (like the audit log) — intentionally not copied.

        List<String[]> trusted = source.allTrustedIps();
        for (String[] row : trusted) {
            try {
                target.addTrustedIp(UUID.fromString(row[0]), row[1]);
            } catch (IllegalArgumentException ignored) {
            }
        }
        counts.put("trusted_ips", trusted.size());

        return counts;
    }
}
