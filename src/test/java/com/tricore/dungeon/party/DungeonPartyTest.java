package com.tricore.dungeon.party;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-logic regression for party membership: the leader is always a member, leadership auto-transfers when the
 * leader leaves, disband is signalled when the last member leaves, and the ready-check gate requires every current
 * member ({@code dungeons-design.md} P4).
 */
class DungeonPartyTest {

    @Test
    void leaderIsAMemberOnCreate() {
        UUID a = UUID.randomUUID();
        DungeonParty p = new DungeonParty(a);
        assertTrue(p.isMember(a));
        assertTrue(p.isLeader(a));
        assertEquals(1, p.size());
    }

    @Test
    void leadershipAutoTransfersWhenLeaderLeaves() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        DungeonParty p = new DungeonParty(a);
        p.add(b);
        p.add(c);
        assertFalse(p.remove(a), "party not empty after leader leaves");
        assertEquals(b, p.leader(), "leadership passes to the next member in join order");
        assertFalse(p.isMember(a));
    }

    @Test
    void removingLastMemberSignalsEmpty() {
        UUID a = UUID.randomUUID();
        DungeonParty p = new DungeonParty(a);
        assertTrue(p.remove(a), "removing the sole member empties the party");
    }

    @Test
    void readyCheckRequiresEveryMember() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        DungeonParty p = new DungeonParty(a);
        p.add(b);
        p.setReady(a, true);
        assertFalse(p.allReady(), "not all ready yet");
        p.setReady(b, true);
        assertTrue(p.allReady());
        p.clearReady();
        assertFalse(p.allReady(), "clearReady resets the gate");
    }

    @Test
    void readyOfNonMemberIsIgnored() {
        UUID a = UUID.randomUUID(), stranger = UUID.randomUUID();
        DungeonParty p = new DungeonParty(a);
        p.setReady(stranger, true);
        assertFalse(p.isReady(stranger));
        p.setReady(a, true);
        assertTrue(p.allReady(), "a solo ready leader is fully ready");
    }
}
