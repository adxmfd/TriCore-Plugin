package com.tricore.rpg.socket;

import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Pure-logic tests for {@link ArmorPiece} (R8 Armor Rune / Stone slot system) — the material→slot mapping every
 * socket restriction and worn-set read is derived from. {@link ArmorPiece} references only real enum constants
 * ({@code Material}, {@code EquipmentSlot}), so it loads without a server. The sibling {@link StoneStat}/{@link RuneType}
 * rosters reference registry-backed {@code Attribute}/{@code PotionEffectType} constants and therefore cannot be
 * class-loaded without a live server — their cap/roster math is an in-game check (see this task's report).
 */
class ArmorPieceTest {

    @Test
    void mapsEveryVanillaArmorMaterialFamilyToItsPiece() {
        // A representative material per armour family across the tiers.
        assertEquals(ArmorPiece.HELMET, ArmorPiece.of(Material.NETHERITE_HELMET));
        assertEquals(ArmorPiece.HELMET, ArmorPiece.of(Material.DIAMOND_HELMET));
        assertEquals(ArmorPiece.HELMET, ArmorPiece.of(Material.LEATHER_HELMET));
        assertEquals(ArmorPiece.CHESTPLATE, ArmorPiece.of(Material.NETHERITE_CHESTPLATE));
        assertEquals(ArmorPiece.CHESTPLATE, ArmorPiece.of(Material.IRON_CHESTPLATE));
        assertEquals(ArmorPiece.LEGGINGS, ArmorPiece.of(Material.NETHERITE_LEGGINGS));
        assertEquals(ArmorPiece.LEGGINGS, ArmorPiece.of(Material.GOLDEN_LEGGINGS));
        assertEquals(ArmorPiece.BOOTS, ArmorPiece.of(Material.NETHERITE_BOOTS));
        assertEquals(ArmorPiece.BOOTS, ArmorPiece.of(Material.CHAINMAIL_BOOTS));
    }

    @Test
    void turtleHelmetIsRecognisedDespiteItsIrregularName() {
        // TURTLE_HELMET ends in _HELMET so the suffix rule already catches it; the explicit branch makes it certain.
        assertEquals(ArmorPiece.HELMET, ArmorPiece.of(Material.TURTLE_HELMET));
    }

    @Test
    void nonArmorAndNullReturnNull() {
        assertNull(ArmorPiece.of(Material.DIAMOND_SWORD));
        assertNull(ArmorPiece.of(Material.STICK));
        assertNull(ArmorPiece.of(Material.ELYTRA), "the elytra is a chest slot item but not armour material");
        assertNull(ArmorPiece.of(Material.CARVED_PUMPKIN), "a wearable head block is not armour material");
        assertNull(ArmorPiece.of(null));
    }

    @Test
    void eachPieceExposesItsEquipmentSlotAndLowercaseLabel() {
        assertEquals(EquipmentSlot.HEAD, ArmorPiece.HELMET.slot());
        assertEquals(EquipmentSlot.CHEST, ArmorPiece.CHESTPLATE.slot());
        assertEquals(EquipmentSlot.LEGS, ArmorPiece.LEGGINGS.slot());
        assertEquals(EquipmentSlot.FEET, ArmorPiece.BOOTS.slot());

        assertEquals("helmet", ArmorPiece.HELMET.label());
        assertEquals("chestplate", ArmorPiece.CHESTPLATE.label());
        assertEquals("leggings", ArmorPiece.LEGGINGS.label());
        assertEquals("boots", ArmorPiece.BOOTS.label());
    }

    @Test
    void everyPieceMapsToADistinctEquipmentSlot() {
        java.util.Set<EquipmentSlot> slots = new java.util.HashSet<>();
        for (ArmorPiece p : ArmorPiece.values()) {
            org.junit.jupiter.api.Assertions.assertTrue(slots.add(p.slot()),
                    p + " must occupy a distinct equipment slot");
        }
        assertEquals(4, slots.size(), "the four wearable armour slots");
    }
}
