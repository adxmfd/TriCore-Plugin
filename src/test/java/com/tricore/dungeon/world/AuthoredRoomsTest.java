package com.tricore.dungeon.world;

import com.tricore.dungeon.def.RoomTemplate;
import com.tricore.dungeon.def.RoomType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-data regression for the {@link AuthoredRooms} catalog ({@code same-day} Phases 2/7/8): the code metadata that
 * wires the owner's structure-block NBTs into the authored-room system. Verifies the five universal rooms are shared,
 * the shared pool covers every required non-boss {@link RoomType} (so every family is route-complete via shared + its
 * own boss), each family has exactly one boss arena, and every entry declares at least one connector.
 */
class AuthoredRoomsTest {

    /** The non-boss room types a run can contain — every family must have a template for each (via shared here). */
    private static final Set<RoomType> REQUIRED_NON_BOSS = EnumSet.of(
            RoomType.ENTRANCE, RoomType.COMBAT, RoomType.OBJECTIVE, RoomType.PUZZLE,
            RoomType.TRAVERSAL, RoomType.TREASURE, RoomType.ELITE, RoomType.REST, RoomType.RARE);

    @Test
    void everyEntryHasTypesAndConnectors() {
        for (AuthoredRooms.Entry e : AuthoredRooms.CATALOG) {
            assertFalse(e.types().isEmpty(), e.base() + " must declare at least one room type");
            assertFalse(e.connectors().isEmpty(), e.base() + " must declare at least one connector doorway");
        }
    }

    @Test
    void theFiveUniversalRoomsAreSharedWithTheExpectedConnectorCounts() {
        assertTrue(entry("dungeon_straight").shared());
        assertTrue(entry("dungeon_corner").shared());
        assertTrue(entry("dungeon_tjunction").shared());
        assertTrue(entry("dungeon_combat").shared());
        assertTrue(entry("dungeon_deadend").shared());
        assertEquals(2, entry("dungeon_straight").connectors().size(), "straight = 2 opposite");
        assertEquals(2, entry("dungeon_corner").connectors().size(), "corner = 2 adjacent");
        assertEquals(3, entry("dungeon_tjunction").connectors().size(), "t-junction = 3");
        assertEquals(2, entry("dungeon_combat").connectors().size(), "combat = 2 opposite");
        assertEquals(1, entry("dungeon_deadend").connectors().size(), "dead-end = 1");
    }

    @Test
    void sharedPoolCoversEveryRequiredNonBossType() {
        Set<RoomType> sharedTypes = new HashSet<>();
        for (AuthoredRooms.Entry e : AuthoredRooms.CATALOG) {
            if (e.shared()) sharedTypes.addAll(e.types());
        }
        for (RoomType t : REQUIRED_NON_BOSS) {
            assertTrue(sharedTypes.contains(t), "shared universal rooms must cover " + t + " (so every family is complete)");
        }
    }

    @Test
    void eachFamilyHasExactlyOneBossArena() {
        for (String family : List.of("crypt", "mines", "bastion", "catacombs", "vault")) {
            List<AuthoredRooms.Entry> bosses = new ArrayList<>();
            for (AuthoredRooms.Entry e : AuthoredRooms.CATALOG) {
                if (family.equals(e.family()) && e.types().contains(RoomType.BOSS)) bosses.add(e);
            }
            assertEquals(1, bosses.size(), family + " must have exactly one authored boss arena");
        }
    }

    @Test
    void allCryptSignatureRoomsAreCryptScoped() {
        // All four crypt_-prefixed signature rooms present on disk are Crypt-family (none belongs to another pool).
        for (String base : List.of("crypt_burial_hall", "crypt_reliquary_chamber", "crypt_catacombs_crossroads",
                "crypt_sunken_cistern")) {
            assertEquals("crypt", entry(base).family(), base + " must be a CRYPT-family room");
        }
    }

    /** Issue #1 regression: crypt_catacombs_crossroads.nbt is a CRYPT room, NOT a Sculk Catacombs room. */
    @Test
    void catacombsCrossroadsResolvesAsCryptNotCatacombs() {
        AuthoredRooms.Entry crossroads = entry("crypt_catacombs_crossroads");
        assertEquals("crypt", crossroads.family(),
                "crypt_catacombs_crossroads.nbt must resolve as family=crypt (its crypt_ prefix is canonical)");
        assertFalse(crossroads.shared(), "the crossroads is a family-scoped Crypt room, not a shared universal room");
        // It must NOT be catalogued under the catacombs family anywhere.
        assertTrue(AuthoredRooms.CATALOG.stream()
                        .noneMatch(e -> e.base().equals("crypt_catacombs_crossroads") && "catacombs".equals(e.family())),
                "crypt_catacombs_crossroads must not be part of the Sculk Catacombs room pool");
    }

    /** Issue #3 regression: crypt_sunken_cistern is catalogued (routable) with its connector at the real entrance
     * elevation (y=2, the raised-sill opening bottom), NOT excluded. */
    @Test
    void sunkenCisternIsRoutableWithRaisedSillConnector() {
        AuthoredRooms.Entry cistern = entry("crypt_sunken_cistern");
        assertEquals("crypt", cistern.family());
        assertEquals(1, cistern.connectors().size(), "sunken cistern has a single SOUTH doorway");
        RoomTemplate.ConnectorSpec c = cistern.connectors().get(0);
        assertEquals(2, c.y(), "connector sits at the true entrance elevation (opening bottom y=2), not the pool floor");
        assertEquals(org.bukkit.block.BlockFace.SOUTH, c.facing(), "the single doorway opens SOUTH");
        assertTrue(c.x() >= 6 && c.x() <= 9, "connector x must sit inside the 4-wide centred doorway (x6-9)");
    }

    private static AuthoredRooms.Entry entry(String base) {
        return AuthoredRooms.CATALOG.stream().filter(e -> e.base().equals(base)).findFirst()
                .orElseThrow(() -> new AssertionError("missing catalog entry: " + base));
    }
}
