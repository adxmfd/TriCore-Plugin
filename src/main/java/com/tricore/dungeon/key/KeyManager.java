package com.tricore.dungeon.key;

import com.tricore.dungeon.def.DungeonDefinition;
import com.tricore.item.CustomItemRegistry;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Dungeon key validation + consumption ({@code dungeons-design.md} P4). Keys are ordinary {@link CustomItemRegistry}
 * items ({@code key_crypt}…{@code key_void}) identified by their {@code item_id} PDC — never by material, so a plain
 * tripwire hook is never a key. The entry flow consumes exactly one key <b>atomically</b> only once instance
 * creation has started, and {@link #refund} returns it if creation fails, so a failed run never eats a key.
 */
public final class KeyManager {

    private final CustomItemRegistry registry;

    public KeyManager(CustomItemRegistry registry) {
        this.registry = registry;
    }

    /**
     * The key id required to open a dungeon, resolved from the dungeon's own definition — each family names its key
     * independently ({@code crypt}→{@code key_crypt}, {@code mines}→{@code key_infested}, {@code bastion}→{@code key_ember},
     * {@code catacombs}→{@code key_sculk}, {@code vault}→{@code key_void}). Falls back to {@code key_<id>} only for an
     * unknown/non-canon id. (Previously this hardcoded {@code "key_" + dungeonId}, which matched only Crypt and made the
     * other four un-enterable because their real crafted key was never recognised.)
     */
    public static String keyIdFor(String dungeonId) {
        DungeonDefinition def = DungeonDefinition.defaultFor(dungeonId);
        return def != null ? def.keyId() : "key_" + dungeonId;
    }

    /** True if {@code player} is holding at least one {@code key_<dungeonId>} anywhere in their inventory. */
    public boolean hasKey(Player player, String dungeonId) {
        return findSlot(player, keyIdFor(dungeonId)) >= 0;
    }

    /** Remove exactly one {@code key_<dungeonId>} from {@code player}. Returns true if one was consumed. */
    public boolean consumeOne(Player player, String dungeonId) {
        int slot = findSlot(player, keyIdFor(dungeonId));
        if (slot < 0) return false;
        ItemStack stack = player.getInventory().getItem(slot);
        if (stack == null || stack.getAmount() <= 0) return false;
        if (stack.getAmount() == 1) player.getInventory().setItem(slot, null);
        else stack.setAmount(stack.getAmount() - 1);
        return true;
    }

    /** Give one {@code key_<dungeonId>} back (drops at the player's feet if the inventory is full). */
    public void refund(Player player, String dungeonId) {
        ItemStack key = registry.create(keyIdFor(dungeonId));
        if (key == null) return;
        var overflow = player.getInventory().addItem(key);
        overflow.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
    }

    /** First inventory slot holding an item whose {@code item_id} PDC matches {@code keyId}, or -1. */
    private int findSlot(Player player, String keyId) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack s = contents[i];
            if (s == null || s.getType().isAir()) continue;
            if (keyId.equals(registry.factory().itemId(s))) return i;
        }
        return -1;
    }
}
