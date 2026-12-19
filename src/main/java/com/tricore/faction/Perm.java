package com.tricore.faction;

import java.util.EnumSet;

/**
 * A faction permission a role can grant. Stored per-role as an {@code int} bitmask ({@code 1 << ordinal()}),
 * so a whole permission set fits one column and round-trips through {@link #bits}/{@link #toSet}.
 * {@code DISBAND} and {@code TRANSFER} are deliberately NOT permissions — they stay leader-only.
 */
public enum Perm {
    // New perms MUST be appended at the END so existing stored bitmasks (1 << ordinal) stay stable.
    INVITE, KICK, SET_RELATION, SET_TAG, SET_COLOR, SET_STYLE, MANAGE_ROLES, ASSIGN_ROLES, USE_ECHEST;

    public int bit() {
        return 1 << ordinal();
    }

    public static int bits(EnumSet<Perm> set) {
        int b = 0;
        for (Perm p : set) b |= p.bit();
        return b;
    }

    public static EnumSet<Perm> toSet(int bits) {
        EnumSet<Perm> s = EnumSet.noneOf(Perm.class);
        for (Perm p : values()) {
            if ((bits & p.bit()) != 0) s.add(p);
        }
        return s;
    }
}
