package com.tricore.item;

import org.bukkit.NamespacedKey;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Tests the PDC-identity foundation ({@link ItemKeys}) post-redesign: the {@code item_rarity} key is gone; the
 * tome/tier keys ({@code tome_id}, {@code ability_id}, {@code item_tier}, {@code bound_owner}) are present. Uses a
 * proxy {@link Plugin} so no server is required.
 */
class ItemKeysTest {

    private static Plugin fakePlugin(String name) {
        return (Plugin) Proxy.newProxyInstance(
                ItemKeysTest.class.getClassLoader(),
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

    @Test
    void keysAreNamespacedUnderThePluginWithTheExpectedNames() {
        ItemKeys k = new ItemKeys(fakePlugin("tricore"));
        assertEquals("tricore", k.itemId.getNamespace());
        assertEquals("item_id", k.itemId.getKey());
        assertEquals("weapon_archetype", k.weaponArchetype.getKey());
        assertEquals("item_class", k.itemClass.getKey());
        assertEquals("tome_id", k.tomeId.getKey());
        assertEquals("ability_id", k.abilityId.getKey());
        assertEquals("tome_id_2", k.tomeId2.getKey());
        assertEquals("ability_id_2", k.abilityId2.getKey());
        assertEquals("baked_ability_id", k.bakedAbilityId.getKey());
        assertEquals("item_tier", k.itemTier.getKey());
        assertEquals("bound_owner", k.boundOwner.getKey());
        assertEquals("dungeon_instance", k.instance.getKey());
        assertEquals("dungeon_bound", k.dungeonBound.getKey());
        assertEquals("socket_rune", k.socketRune.getKey());
        assertEquals("socket_stone_1", k.socketStone1.getKey());
        assertEquals("socket_stone_2", k.socketStone2.getKey());
    }

    @Test
    void allKeysAreDistinct() {
        ItemKeys k = new ItemKeys(fakePlugin("tricore"));
        Set<NamespacedKey> all = Set.of(k.itemId, k.weaponArchetype, k.itemClass, k.tomeId, k.abilityId,
                k.tomeId2, k.abilityId2, k.bakedAbilityId, k.itemTier, k.boundOwner, k.instance, k.dungeonBound,
                k.socketRune, k.socketStone1, k.socketStone2);
        assertEquals(15, all.size(), "each PDC key must be unique so identity fields don't collide");
    }

    @Test
    void hasNoRarityKeyPostRedesign() {
        boolean hasRarityField = java.util.Arrays.stream(ItemKeys.class.getFields())
                .anyMatch(f -> f.getName().equalsIgnoreCase("rarity"));
        org.junit.jupiter.api.Assertions.assertFalse(hasRarityField, "ItemKeys must not expose a rarity key");
    }

    @Test
    void dataKeysArePrefixedAndStableAcrossCalls() {
        ItemKeys k = new ItemKeys(fakePlugin("tricore"));
        NamespacedKey charge = k.data("charge");
        assertEquals("tricore", charge.getNamespace());
        assertEquals("item_charge", charge.getKey());
        assertEquals(k.data("charge"), k.data("charge"));
        assertNotEquals(k.data("charge"), k.data("cooldown"));
    }
}
