package com.tricore.faction;

import java.util.EnumSet;

/**
 * A named, ranked faction role with a set of {@link Perm}s. {@code name} is the role's case-insensitive
 * identity within its faction; {@code rank} orders roles (higher = more authority) and drives the
 * anti-escalation checks (you can only manage roles/members strictly below your own rank). The implicit
 * "Leader" (rank {@link Integer#MAX_VALUE}, all perms) and default "Member" (rank 0) roles are anchors
 * handled in {@link FactionManager}; custom roles occupy ranks {@code 1..MAX-1}.
 */
public final class Role {

    private final String name;
    private int rank;
    private final EnumSet<Perm> perms;

    public Role(String name, int rank, EnumSet<Perm> perms) {
        this.name = name;
        this.rank = rank;
        this.perms = perms;
    }

    public String name() { return name; }
    public int rank() { return rank; }
    public void rank(int rank) { this.rank = rank; }
    public EnumSet<Perm> perms() { return perms; }
    public boolean has(Perm p) { return perms.contains(p); }
    public void set(Perm p, boolean on) { if (on) perms.add(p); else perms.remove(p); }
}
