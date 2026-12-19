package com.tricore.dungeon.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Filesystem-level regression for authored-NBT discovery ({@code same-day} bugfix). Reproduces the real DEV layout —
 * {@code <world>/generated/tricore/structure/*.nbt} — on a temp dir and asserts {@link RoomLibrary#discoverNbts} finds
 * the files from the SINGULAR {@code structure} path (the observed failure was that discovery found nothing there), from
 * the plural {@code structures} path, and that the singular root wins without duplicates when both contain the same
 * structure. Pure JVM (no Bukkit): {@code discoverNbts}/{@code structureDirsUnder} are Bukkit-free by design.
 */
class RoomDiscoveryTest {

    private static void touch(File dir, String name) {
        try {
            Files.createDirectories(dir.toPath());
            Files.write(new File(dir, name).toPath(), new byte[]{0}); // content irrelevant to discovery
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /** Only the candidate dirs that exist, in priority order (singular before plural) — mirrors candidateRoots(). */
    private static List<File> existingRoots(File worldFolder) {
        List<File> out = new ArrayList<>();
        for (File d : RoomLibrary.structureDirsUnder(worldFolder)) {
            if (d.isDirectory()) out.add(d);
        }
        return out;
    }

    @Test
    void discoversEveryNbtFromTheSingularStructureDir(@TempDir Path world) {
        File single = new File(world.toFile(), "generated/tricore/structure");
        for (String n : List.of("gravekeeper.nbt", "dungeon_straight.nbt", "crypt_sunken_cistern.nbt")) {
            touch(single, n);
        }
        Map<String, File> found = RoomLibrary.discoverNbts(existingRoots(world.toFile()));
        assertEquals(3, found.size(), "all three NBTs in .../structure must be discovered");
        assertTrue(found.containsKey("gravekeeper"));
        assertTrue(found.containsKey("dungeon_straight"));
        assertTrue(found.containsKey("crypt_sunken_cistern"));
        assertTrue(found.get("gravekeeper").getParentFile().getName().equals("structure"));
    }

    @Test
    void discoversFromThePluralStructuresDir(@TempDir Path world) {
        File plural = new File(world.toFile(), "generated/tricore/structures");
        touch(plural, "hollow.nbt");
        Map<String, File> found = RoomLibrary.discoverNbts(existingRoots(world.toFile()));
        assertEquals(1, found.size());
        assertTrue(found.containsKey("hollow"));
        assertTrue(found.get("hollow").getParentFile().getName().equals("structures"));
    }

    @Test
    void singularWinsWithNoDuplicatesWhenBothDirsHaveTheSameStructure(@TempDir Path world) {
        File single = new File(world.toFile(), "generated/tricore/structure");
        File plural = new File(world.toFile(), "generated/tricore/structures");
        touch(single, "voidkeeper.nbt");
        touch(plural, "voidkeeper.nbt"); // same base in both — singular (added first) must win, exactly one entry
        Map<String, File> found = RoomLibrary.discoverNbts(existingRoots(world.toFile()));
        assertEquals(1, found.size(), "duplicate base across singular+plural must collapse to one");
        assertEquals("structure", found.get("voidkeeper").getParentFile().getName(),
                "the singular structure/ root must win over the plural structures/ root");
    }

    @Test
    void extensionMatchIsCaseInsensitiveAndMissingRootsAreSkipped(@TempDir Path world) {
        File single = new File(world.toFile(), "generated/tricore/structure");
        touch(single, "Emberwarden.NBT"); // upper-case extension + mixed-case name
        Map<String, File> found = RoomLibrary.discoverNbts(existingRoots(world.toFile()));
        assertEquals(1, found.size());
        assertTrue(found.containsKey("emberwarden"), "base name is lower-cased and .NBT is accepted");
        // A world with no export dirs at all yields nothing (no crash, no phantom entries).
        assertTrue(RoomLibrary.discoverNbts(existingRoots(new File(world.toFile(), "empty_world"))).isEmpty());
    }
}
