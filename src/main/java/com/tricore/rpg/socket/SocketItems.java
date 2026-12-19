package com.tricore.rpg.socket;

import com.tricore.item.ItemKeys;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * Small read helpers for the socket PDC (R8): the rune socketed in an armour piece and its up-to-two stone slots,
 * plus a scan of a player's four worn pieces into a rune-count map and a stone-count map (the input both the Stone
 * worn-set recompute and the Rune threshold detection consume). All reads are pure PDC lookups — identity is never
 * name/lore/model. This helper never mutates an item.
 */
public final class SocketItems {

    private SocketItems() {}

    /** The rune id socketed in {@code item} (PDC {@code socket_rune}), or null. */
    public static String runeId(ItemStack item, ItemKeys keys) {
        return read(item, keys.socketRune);
    }

    /** The stone id in {@code item}'s Stone Slot I (PDC {@code socket_stone_1}), or null. */
    public static String stone1(ItemStack item, ItemKeys keys) {
        return read(item, keys.socketStone1);
    }

    /** The stone id in {@code item}'s Stone Slot II (PDC {@code socket_stone_2}), or null. */
    public static String stone2(ItemStack item, ItemKeys keys) {
        return read(item, keys.socketStone2);
    }

    /** True if {@code item} carries any socket (rune or either stone). */
    public static boolean hasAnySocket(ItemStack item, ItemKeys keys) {
        return runeId(item, keys) != null || stone1(item, keys) != null || stone2(item, keys) != null;
    }

    /** The player's four worn pieces (helmet, chestplate, leggings, boots), any of which may be null/air. */
    public static ItemStack[] wornPieces(Player p) {
        var inv = p.getInventory();
        return new ItemStack[]{inv.getHelmet(), inv.getChestplate(), inv.getLeggings(), inv.getBoots()};
    }

    /** rune id → number of worn armour pieces carrying that rune (1–4). Empty when no runes are worn. */
    public static Map<String, Integer> wornRuneCounts(Player p, ItemKeys keys) {
        Map<String, Integer> counts = new HashMap<>();
        for (ItemStack piece : wornPieces(p)) {
            String rune = runeId(piece, keys);
            if (rune != null) counts.merge(rune, 1, Integer::sum);
        }
        return counts;
    }

    /** {@link StoneStat} → number of stone-slot occurrences across all worn pieces (a piece may hold two). */
    public static Map<StoneStat, Integer> wornStoneCounts(Player p, ItemKeys keys) {
        Map<StoneStat, Integer> counts = new EnumMap<>(StoneStat.class);
        for (ItemStack piece : wornPieces(p)) {
            addStone(counts, stone1(piece, keys));
            addStone(counts, stone2(piece, keys));
        }
        return counts;
    }

    private static void addStone(Map<StoneStat, Integer> counts, String id) {
        StoneStat s = StoneStat.byId(id);
        if (s != null) counts.merge(s, 1, Integer::sum);
    }

    private static String read(ItemStack item, org.bukkit.NamespacedKey key) {
        if (item == null || item.getType().isAir()) return null;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;
        return meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }
}
