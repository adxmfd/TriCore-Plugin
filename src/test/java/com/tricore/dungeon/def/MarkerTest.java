package com.tricore.dungeon.def;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for structure-block marker parsing. The longest-prefix rule is load-bearing: a bare
 * {@code "spawn"} must not shadow {@code "spawn:trash"}, and tagged markers ({@code objective:altars}) must return
 * both the role and the tag so the engine can theme the objective.
 */
class MarkerTest {

    @Test
    void parsesPlainRoles() {
        assertEquals(Marker.SPAWN_TRASH, Marker.parse("spawn:trash").orElseThrow().marker());
        assertEquals(Marker.BOSS_CENTER, Marker.parse("boss:center").orElseThrow().marker());
        assertEquals(Marker.CHEST_REWARD, Marker.parse("chest:reward").orElseThrow().marker());
        assertEquals(Marker.PARTY_SPAWN, Marker.parse("party:spawn").orElseThrow().marker());
        assertEquals("", Marker.parse("boss:center").orElseThrow().tag());
    }

    @Test
    void longestPrefixWinsOverShorterAccidentalMatch() {
        // "spawn:elite" must resolve to SPAWN_ELITE, never to a shorter "spawn:*" sibling.
        Marker.Parsed p = Marker.parse("spawn:elite").orElseThrow();
        assertEquals(Marker.SPAWN_ELITE, p.marker());
    }

    @Test
    void tagIsExtractedForTaggedMarkers() {
        Marker.Parsed p = Marker.parse("objective:altars").orElseThrow();
        assertEquals(Marker.OBJECTIVE, p.marker());
        assertEquals("altars", p.tag());
    }

    @Test
    void caseInsensitiveAndTrimmed() {
        assertEquals(Marker.SECRET_TRIGGER, Marker.parse("  SECRET:TRIGGER ").orElseThrow().marker());
    }

    @Test
    void unrecognisedIsEmpty() {
        assertTrue(Marker.parse("not_a_marker").isEmpty());
        assertTrue(Marker.parse("").isEmpty());
        assertTrue(Marker.parse(null).isEmpty());
    }

    @Test
    void everyRoleTokenRoundTrips() {
        for (Marker m : Marker.values()) {
            Optional<Marker.Parsed> p = Marker.parse(m.token());
            assertTrue(p.isPresent(), m.token());
            assertEquals(m, p.get().marker(), m.token());
        }
    }
}
