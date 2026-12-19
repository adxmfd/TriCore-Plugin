package com.tricore.dungeon.key;

import com.tricore.item.CustomItemFactory;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;

import java.util.Map;

/**
 * Enforces custom-item identity on the {@link KeyRecipes} outputs ({@code dungeons-design.md} P4). A shaped recipe
 * only matches by material, so a plain tripwire hook + plain phantom membrane would otherwise mint a real dungeon
 * key. This clears the result unless the grid holds the genuine PDC-identified ingredients — the exact pattern the
 * smithing tier system uses (recipe for slot-acceptance, listener for identity). Mirrors {@code SmithingTierListener}.
 */
public final class KeyCraftListener implements Listener {

    private final CustomItemFactory factory;

    /** result key id → required custom ingredient ids and their counts. */
    private static final Map<String, Map<String, Integer>> REQUIRED = Map.of(
            "key_crypt", Map.of("key_blank", 1),
            "key_infested", Map.of("key_blank", 1, "mat_chitin_fragment", 4),
            "key_ember", Map.of("key_blank", 1, "mat_ember_core", 4),
            "key_sculk", Map.of("key_blank", 1, "mat_resonant_shard", 4),
            "key_void", Map.of("key_blank", 1, "mat_void_fragment", 4));

    public KeyCraftListener(CustomItemFactory factory) {
        this.factory = factory;
    }

    @EventHandler
    public void onPrepare(PrepareItemCraftEvent event) {
        Recipe recipe = event.getRecipe();
        if (recipe == null) return;
        ItemStack result = event.getInventory().getResult();
        if (result == null || result.getType().isAir()) return;
        String resultId = factory.itemId(result);
        Map<String, Integer> required = resultId == null ? null : REQUIRED.get(resultId);
        if (required == null) return; // not a PDC-gated key recipe (key_blank is pure-vanilla, no gate)

        // Count the genuine custom ingredients present in the matrix by their item_id PDC.
        java.util.HashMap<String, Integer> found = new java.util.HashMap<>();
        for (ItemStack s : event.getInventory().getMatrix()) {
            if (s == null || s.getType().isAir()) continue;
            String id = factory.itemId(s);
            if (id != null) found.merge(id, 1, Integer::sum);
        }
        for (Map.Entry<String, Integer> need : required.entrySet()) {
            if (found.getOrDefault(need.getKey(), 0) < need.getValue()) {
                event.getInventory().setResult(null); // an imposter (plain vanilla) ingredient — refuse the craft
                return;
            }
        }
    }
}
