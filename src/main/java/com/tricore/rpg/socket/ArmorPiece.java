package com.tricore.rpg.socket;

import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlot;

/**
 * The four wearable armour slots (R8 Armor Rune / Stone system). Used for a Stone's <b>slot restriction</b> (a
 * boots-only Stone may only be socketed into boots, an Air Stone only into a helmet, …) and for reading the worn
 * set. Identity is derived from the piece's {@link Material}; a {@code null} return means the item is not an
 * armour piece.
 */
public enum ArmorPiece {
    HELMET(EquipmentSlot.HEAD),
    CHESTPLATE(EquipmentSlot.CHEST),
    LEGGINGS(EquipmentSlot.LEGS),
    BOOTS(EquipmentSlot.FEET);

    private final EquipmentSlot slot;

    ArmorPiece(EquipmentSlot slot) {
        this.slot = slot;
    }

    public EquipmentSlot slot() {
        return slot;
    }

    /** The armour piece a material represents, or {@code null} if it is not wearable armour. */
    public static ArmorPiece of(Material m) {
        if (m == null) return null;
        String n = m.name();
        if (n.endsWith("_HELMET") || m == Material.TURTLE_HELMET) return HELMET;
        if (n.endsWith("_CHESTPLATE")) return CHESTPLATE;
        if (n.endsWith("_LEGGINGS")) return LEGGINGS;
        if (n.endsWith("_BOOTS")) return BOOTS;
        return null;
    }

    /** Lower-cased human label ({@code "boots"}, {@code "helmet"}). */
    public String label() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
