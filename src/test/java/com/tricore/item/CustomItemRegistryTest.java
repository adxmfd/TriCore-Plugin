package com.tricore.item;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests the id → def storage/lookup behaviour of {@link CustomItemRegistry} (pure map ops; null factory). */
class CustomItemRegistryTest {

    private static CustomItemDef def(String id) {
        return CustomItemDef.simple(id, Material.PAPER, id);
    }

    @Test
    void registerReturnsTheDefAndItIsRetrievable() {
        CustomItemRegistry reg = new CustomItemRegistry(null);
        CustomItemDef d = def("mat_grave_dust");
        assertSame(d, reg.register(d));
        assertSame(d, reg.get("mat_grave_dust"));
        assertTrue(reg.contains("mat_grave_dust"));
        assertEquals(1, reg.size());
    }

    @Test
    void unknownAndNullLookupsAreSafe() {
        CustomItemRegistry reg = new CustomItemRegistry(null);
        reg.register(def("key_crypt"));
        assertNull(reg.get("nope"));
        assertNull(reg.get(null));
        assertFalse(reg.contains("nope"));
        assertFalse(reg.contains(null));
    }

    @Test
    void allPreservesRegistrationOrderAndIsUnmodifiable() {
        CustomItemRegistry reg = new CustomItemRegistry(null);
        reg.register(def("a"));
        reg.register(def("b"));
        reg.register(def("c"));
        List<String> ids = new ArrayList<>();
        reg.all().forEach(d -> ids.add(d.id()));
        assertEquals(List.of("a", "b", "c"), ids);
        assertThrows(UnsupportedOperationException.class, () -> reg.all().add(def("z")));
    }

    @Test
    void registeringSameIdReplaces() {
        CustomItemRegistry reg = new CustomItemRegistry(null);
        reg.register(def("template_warrior"));
        CustomItemDef replacement = CustomItemDef.simple("template_warrior", Material.NETHER_STAR, "v2");
        reg.register(replacement);
        assertEquals(1, reg.size());
        assertSame(replacement, reg.get("template_warrior"));
        assertEquals(Material.NETHER_STAR, reg.get("template_warrior").material());
    }
}
