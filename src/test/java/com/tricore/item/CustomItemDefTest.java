package com.tricore.item;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pure-logic tests for {@link CustomItemDef} post-redesign: no rarity, opt-in glint, optional abilityId. */
class CustomItemDefTest {

    @Test
    void simpleFactorySetsCoreFieldsAndLeavesOptionalsNull() {
        CustomItemDef d = CustomItemDef.simple("mat_soul_fragment", Material.GHAST_TEAR, "Soul Fragment");
        assertEquals("mat_soul_fragment", d.id());
        assertEquals(Material.GHAST_TEAR, d.material());
        assertEquals("Soul Fragment", d.nameMini());
        assertNull(d.model());
        assertNull(d.customModelData());
        assertNull(d.weaponArchetype());
        assertNull(d.itemClass());
        assertNull(d.glint());
        assertNull(d.presentation());
        assertNull(d.abilityId());
    }

    @Test
    void glintIsOptInAndDefaultsOff() { // no rarity default anymore
        assertFalse(CustomItemDef.simple("a", Material.PAPER, "x").glints());
        CustomItemDef on = new CustomItemDef("b", Material.PAPER, "x", null, null, null, null, Boolean.TRUE, null, null);
        CustomItemDef off = new CustomItemDef("c", Material.PAPER, "x", null, null, null, null, Boolean.FALSE, null, null);
        assertTrue(on.glints(), "explicit glint=true opts in");
        assertFalse(off.glints(), "explicit glint=false stays off");
    }

    @Test
    void abilityClassAndModelTagsAreCarried() {
        CustomItemDef tome = new CustomItemDef("tome_cleave", Material.ENCHANTED_BOOK, "Cleave Tome",
                "tricore:tome_cleave", null, null, null, null, null, "cleave");
        assertEquals("cleave", tome.abilityId());
        assertEquals("tricore:tome_cleave", tome.model());

        CustomItemDef template = new CustomItemDef("template_warrior", Material.PAPER, "Warrior's Template",
                null, null, null, "warrior", null, null, null);
        assertEquals("warrior", template.itemClass());
    }

    @Test
    void hasNoRarityComponentPostRedesign() {
        boolean hasRarity = Arrays.stream(CustomItemDef.class.getRecordComponents())
                .anyMatch(c -> c.getName().equalsIgnoreCase("rarity"));
        assertFalse(hasRarity, "CustomItemDef must not carry a rarity component after the redesign");
    }
}
