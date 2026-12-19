package com.tricore.rpg.tome;

import com.tricore.item.ItemKeys;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Pure-logic tests for the R8 two-slot {@link TomeSlot} mapping. Slot I <b>reuses</b> the original
 * {@code tome_id}/{@code ability_id} PDC keys (so every pre-R8 one-tome item is a valid Slot-I item with no data
 * migration); Slot II uses the new {@code tome_id_2}/{@code ability_id_2} keys. The {@code NamespacedKey} plumbing
 * links purely (a proxy {@link Plugin}, as in {@code ItemKeysTest}); the on-ItemStack PDC read/write is in-game.
 */
class TomeSlotTest {

    private static Plugin fakePlugin(String name) {
        return (Plugin) Proxy.newProxyInstance(
                TomeSlotTest.class.getClassLoader(),
                new Class<?>[]{Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "namespace", "getName" -> name;
                    case "toString" -> "FakePlugin(" + name + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> {
                        Class<?> rt = method.getReturnType();
                        if (rt == boolean.class) yield false;
                        if (rt.isPrimitive()) yield 0;
                        yield null;
                    }
                });
    }

    private final ItemKeys keys = new ItemKeys(fakePlugin("tricore"));

    @Test
    void slotOneReusesTheOriginalKeysAndSlotTwoUsesTheNewKeys() {
        // Slot I → the legacy single-tome keys (no migration for pre-R8 items).
        assertSame(keys.tomeId, TomeSlot.I.tomeKey(keys));
        assertSame(keys.abilityId, TomeSlot.I.abilityKey(keys));
        assertEquals("tome_id", TomeSlot.I.tomeKey(keys).getKey());
        assertEquals("ability_id", TomeSlot.I.abilityKey(keys).getKey());

        // Slot II → the new second-slot keys.
        assertSame(keys.tomeId2, TomeSlot.II.tomeKey(keys));
        assertSame(keys.abilityId2, TomeSlot.II.abilityKey(keys));
        assertEquals("tome_id_2", TomeSlot.II.tomeKey(keys).getKey());
        assertEquals("ability_id_2", TomeSlot.II.abilityKey(keys).getKey());
    }

    @Test
    void theTwoSlotsNeverShareAKey() {
        assertNotSame(TomeSlot.I.tomeKey(keys), TomeSlot.II.tomeKey(keys));
        assertNotSame(TomeSlot.I.abilityKey(keys), TomeSlot.II.abilityKey(keys));
    }

    @Test
    void humanSlotNumbersAreOneAndTwo() {
        assertEquals(1, TomeSlot.I.number());
        assertEquals(2, TomeSlot.II.number());
    }

    @Test
    void applicationOrderFillsSlotOneFirst() {
        assertArrayEquals(new TomeSlot[]{TomeSlot.I, TomeSlot.II}, TomeSlot.order());
        // order() hands back a fresh array each call (no shared mutable state to corrupt).
        assertNotSame(TomeSlot.order(), TomeSlot.order());
    }
}
