package com.tricore.rpg.tome;

import com.tricore.item.ItemKeys;
import org.bukkit.NamespacedKey;

/**
 * The two independent Tome slots an eligible weapon can hold (R8 two-slot model).
 *
 * <p><b>Slot I reuses the original {@code tome_id}/{@code ability_id} PDC keys</b>, so every pre-R8 one-tome item
 * is already a valid Slot-I item with an empty Slot II — the two-slot upgrade needs <b>no data migration</b>.
 * Slot II uses the new {@code tome_id_2}/{@code ability_id_2} keys. A Boss Unique's inherent baked mechanic lives
 * on the separate {@code baked_ability_id} key and does <b>not</b> occupy either slot.
 */
public enum TomeSlot {
    I,
    II;

    /** The {@code tome_id} PDC key for this slot. */
    public NamespacedKey tomeKey(ItemKeys k) {
        return this == I ? k.tomeId : k.tomeId2;
    }

    /** The {@code ability_id} PDC key for this slot. */
    public NamespacedKey abilityKey(ItemKeys k) {
        return this == I ? k.abilityId : k.abilityId2;
    }

    /** Human slot number (1 or 2) for messages/lore. */
    public int number() {
        return this == I ? 1 : 2;
    }

    /** The slots in application order (Slot I is filled first). */
    public static TomeSlot[] order() {
        return new TomeSlot[]{I, II};
    }
}
