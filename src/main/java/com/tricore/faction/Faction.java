package com.tricore.faction;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A player faction (identity + relations model — no land/power). Its {@code name} is its unique,
 * case-insensitive identity; {@code tag} is a short 1-6 char label shown (coloured) in chat/tab.
 * Mutable and thread-safe enough for the mostly-main-thread {@code FactionManager} (member/relation
 * collections are concurrent so the faction-list embed can read them off-thread).
 */
public final class Faction {

    private final String name;
    private String tag;
    private String color;              // MiniMessage colour name or #hex
    private boolean bold;              // tag styling
    private boolean italic;
    private UUID leader;
    private final long created;
    private final Set<UUID> members = ConcurrentHashMap.newKeySet();
    /** other faction name (lowercased) -> relation (only non-NEUTRAL stored). */
    private final Map<String, Relation> relations = new ConcurrentHashMap<>();
    /** role key (lowercased) -> role. Always contains the implicit default "member" role. */
    private final Map<String, Role> roles = new ConcurrentHashMap<>();
    /** member uuid -> custom role key. Absent = the default Member role (leader is implicit-all). */
    private final Map<UUID, String> memberRoles = new ConcurrentHashMap<>();

    public Faction(String name, String tag, String color, UUID leader, long created, boolean bold, boolean italic) {
        this.name = name;
        this.tag = tag;
        this.color = color;
        this.bold = bold;
        this.italic = italic;
        this.leader = leader;
        this.created = created;
        if (leader != null) members.add(leader);
        // Every faction has the implicit default Member role (rank 0); it carries USE_ECHEST so existing
        // members keep shared-ender-chest access after an upgrade. It is never persisted to faction_roles.
        roles.put("member", new Role("Member", 0, EnumSet.of(Perm.USE_ECHEST)));
    }

    public String name() { return name; }
    public String key() { return name.toLowerCase(Locale.ROOT); }

    public String tag() { return tag; }
    public void tag(String tag) { this.tag = tag; }

    public String color() { return color; }
    public void color(String color) { this.color = color; }

    public boolean bold() { return bold; }
    public void bold(boolean bold) { this.bold = bold; }
    public boolean italic() { return italic; }
    public void italic(boolean italic) { this.italic = italic; }

    public UUID leader() { return leader; }
    public void leader(UUID leader) { this.leader = leader; }

    public long created() { return created; }

    // ---- roles ----

    public Map<String, Role> roles() { return roles; }
    public void putRole(Role r) { roles.put(r.name().toLowerCase(Locale.ROOT), r); }
    public void removeRole(String name) { roles.remove(name.toLowerCase(Locale.ROOT)); }
    public Map<UUID, String> memberRoles() { return memberRoles; }

    public void setMemberRole(UUID u, String key) {
        if (key == null) memberRoles.remove(u);
        else memberRoles.put(u, key.toLowerCase(Locale.ROOT));
    }

    /** The effective role of a member: their custom role, else the default Member. Leader -> null (implicit-all). */
    public Role roleOf(UUID u) {
        if (u.equals(leader)) return null;
        String key = memberRoles.get(u);
        Role r = key == null ? null : roles.get(key);
        return r != null ? r : roles.get("member");
    }

    public Set<UUID> members() { return members; }
    public boolean isMember(UUID uuid) { return members.contains(uuid); }
    public int size() { return members.size(); }

    public Map<String, Relation> relations() { return relations; }

    public Relation relationTo(String otherName) {
        return relations.getOrDefault(otherName.toLowerCase(Locale.ROOT), Relation.NEUTRAL);
    }

    public void setRelation(String otherName, Relation relation) {
        String k = otherName.toLowerCase(Locale.ROOT);
        if (relation == Relation.NEUTRAL) relations.remove(k);
        else relations.put(k, relation);
    }
}
