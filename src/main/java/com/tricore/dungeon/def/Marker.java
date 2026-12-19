package com.tricore.dungeon.def;

import java.util.Locale;
import java.util.Optional;

/**
 * The {@code structure_block} DATA markers a room template carries (roadmap P3 "Marker plumbing"). At paste time
 * {@link com.tricore.dungeon.world.RoomPaster} reads every marker block's metadata string, records its role +
 * world position, and then <b>strips the marker block</b> so it never appears in the played room. The engine uses
 * the recorded positions to place spawns, chests, the boss, objectives, etc.
 *
 * <p>Door/connection anchors (jigsaw facing + connection-tag) are handled separately by the room-template layer;
 * this enum covers only the point/role DATA markers. A marker's raw string may carry a colon-separated <b>tag</b>
 * (e.g. {@code "objective:altars"}); {@link #parse(String)} returns the matched role plus that tag.
 */
public enum Marker {

    /** Where party members are teleported in (entrance room). */
    PARTY_SPAWN("party:spawn"),
    /** A trash-mob spawn point. */
    SPAWN_TRASH("spawn:trash"),
    /** An elite-mob spawn point. */
    SPAWN_ELITE("spawn:elite"),
    /** The boss spawn point (boss room). */
    SPAWN_BOSS("spawn:boss"),
    /** The boss arena centre / leash anchor. */
    BOSS_CENTER("boss:center"),
    /** A boss add-spawn / cracked-earth anchor. */
    BOSS_ADD("boss:add"),
    /** A standard loot chest. */
    CHEST_LOOT("chest:loot"),
    /** A completion reward chest (boss room). */
    CHEST_REWARD("chest:reward"),
    /** A treasure-room bonus cache. */
    CHEST_TREASURE("chest:treasure"),
    /** An objective anchor; the tag names the objective variant (e.g. {@code objective:altars}). */
    OBJECTIVE("objective"),
    /** A secret-room discovery trigger. */
    SECRET_TRIGGER("secret:trigger"),
    /** A rest-room anchor (heal / loadout-swap point). */
    REST_ANCHOR("rest:anchor");

    private final String token;

    Marker(String token) {
        this.token = token;
    }

    /** The canonical marker token (e.g. {@code "spawn:trash"}). */
    public String token() {
        return token;
    }

    /** A recognised marker plus any trailing {@code :tag} ({@code tag} is "" when none). */
    public record Parsed(Marker marker, String tag) {}

    /**
     * Parses a structure-block metadata string into a role + tag. Matching is by the <b>longest</b> token prefix,
     * so {@code "spawn:trash"} resolves to {@link #SPAWN_TRASH} (not a shorter accidental match) and
     * {@code "objective:altars"} resolves to {@link #OBJECTIVE} with tag {@code "altars"}. Case-insensitive.
     * Returns empty for an unrecognised string.
     */
    public static Optional<Parsed> parse(String raw) {
        if (raw == null) return Optional.empty();
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return Optional.empty();
        Marker best = null;
        for (Marker m : values()) {
            if (s.equals(m.token) || s.startsWith(m.token + ":")) {
                if (best == null || m.token.length() > best.token.length()) best = m;
            }
        }
        if (best == null) return Optional.empty();
        String tag = s.length() > best.token.length() ? s.substring(best.token.length() + 1) : "";
        return Optional.of(new Parsed(best, tag));
    }
}
