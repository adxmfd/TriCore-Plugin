package com.tricore.faction.api;

import com.tricore.faction.Faction;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The public faction API (Season 2), registered with Bukkit's {@link org.bukkit.plugin.ServicesManager}
 * so other TriCore modules (Monument, events, quests) can read faction state and record contributions
 * without a hard dependency:
 *
 * <pre>{@code
 * RegisteredServiceProvider<FactionService> rsp =
 *         Bukkit.getServicesManager().getRegistration(FactionService.class);
 * if (rsp != null && rsp.getProvider().areAtWar(a, b)) { ... }
 * }</pre>
 *
 * <p><b>Design guardrails.</b> Factions are guilds/politics <em>within</em> the one shared town — the town
 * sits above the factions. There is deliberately no faction XP, levels, or prestige points. Wars are a
 * scoreboard overlay only and never change block/PvP/grief protection.
 */
public interface FactionService {

    // ---- lookups ----

    @Nullable
    Faction getFaction(String name);

    @Nullable
    Faction getFactionOf(UUID player);

    List<Faction> getFactions();

    // ---- relationships ----

    /** True if {@code a} regards {@code b} as an ally. (Mutual-accept alliances arrive in a later phase.) */
    boolean areAllies(Faction a, Faction b);

    /** True if {@code a} regards {@code b} as a rival (social/competitive — never a grief/PvP licence). */
    boolean areRivals(Faction a, Faction b);

    /** True if the two factions are in an active, mutually-declared war event. (Event wars arrive later.) */
    boolean areAtWar(Faction a, Faction b);

    // ---- history ----

    /** Appends an entry to a faction's history log. {@code type} is a short uppercase category. */
    void recordFactionEvent(Faction faction, String type, @Nullable String actor, String detail);

    /** The distinct factions the given players belong to (factionless players are ignored). */
    Set<Faction> getParticipatingFactions(Collection<UUID> players);
}
