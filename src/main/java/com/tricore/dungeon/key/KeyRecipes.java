package com.tricore.dungeon.key;

import com.tricore.item.CustomItemRegistry;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Registers the craftable dungeon keys ({@code dungeons-design.md} P4 / economy §6). {@code key_blank} is a pure
 * vanilla craft (copper + gold + amethyst — cheap friction); each dungeon key combines a {@code key_blank} with
 * that dungeon's material ({@code key_crypt} uses vanilla undead drops as the bootstrap so the first run is
 * reachable before any dungeon loot exists). The shaped recipe governs slot-acceptance by <i>material</i>;
 * {@link KeyCraftListener} enforces the real custom-item identity by PDC so a plain tripwire hook / plain material
 * can never satisfy a key recipe. Re-registrable (remove-then-add) so a module reload is safe.
 */
public final class KeyRecipes {

    private KeyRecipes() {}

    public static void register(JavaPlugin plugin, CustomItemRegistry registry) {
        // key_blank — 4 copper + 1 gold + 1 amethyst (all vanilla; no PDC validation needed).
        shaped(plugin, registry, "key_blank", new String[]{"CGC", "CAC", "   "}, r -> {
            r.setIngredient('C', new RecipeChoice.MaterialChoice(Material.COPPER_INGOT));
            r.setIngredient('G', new RecipeChoice.MaterialChoice(Material.GOLD_INGOT));
            r.setIngredient('A', new RecipeChoice.MaterialChoice(Material.AMETHYST_SHARD));
        });
        // key_crypt — key_blank + vanilla undead drops (bootstrap; craftable before any dungeon material drops).
        shaped(plugin, registry, "key_crypt", new String[]{"BOB", "OKO", "BOB"}, r -> {
            r.setIngredient('K', new RecipeChoice.MaterialChoice(Material.TRIPWIRE_HOOK)); // validated = key_blank
            r.setIngredient('B', new RecipeChoice.MaterialChoice(Material.BONE));
            r.setIngredient('O', new RecipeChoice.MaterialChoice(Material.ROTTEN_FLESH));
        });
        // key_infested/ember/sculk/void — key_blank + 4× that dungeon's material (PDC-validated).
        matKey(plugin, registry, "key_infested", Material.PHANTOM_MEMBRANE);
        matKey(plugin, registry, "key_ember", Material.BLAZE_POWDER);
        matKey(plugin, registry, "key_sculk", Material.AMETHYST_SHARD);
        matKey(plugin, registry, "key_void", Material.PRISMARINE_CRYSTALS);
    }

    private static void matKey(JavaPlugin plugin, CustomItemRegistry registry, String keyId, Material mat) {
        shaped(plugin, registry, keyId, new String[]{" M ", "MKM", " M "}, r -> {
            r.setIngredient('K', new RecipeChoice.MaterialChoice(Material.TRIPWIRE_HOOK)); // validated = key_blank
            r.setIngredient('M', new RecipeChoice.MaterialChoice(mat));                    // validated = the mat_* item
        });
    }

    private interface Shaper {
        void apply(ShapedRecipe r);
    }

    private static void shaped(JavaPlugin plugin, CustomItemRegistry registry, String id, String[] shape, Shaper shaper) {
        ItemStack result = registry.create(id);
        if (result == null) {
            plugin.getLogger().warning("[Dungeon] key recipe skipped — item '" + id + "' is not registered.");
            return;
        }
        NamespacedKey key = new NamespacedKey(plugin, "key_recipe_" + id);
        try {
            Bukkit.removeRecipe(key);
        } catch (Throwable ignored) {
            // older API without removeRecipe(key) — a fresh addRecipe will throw below and be caught
        }
        ShapedRecipe recipe = new ShapedRecipe(key, result);
        recipe.shape(shape);
        shaper.apply(recipe);
        try {
            Bukkit.addRecipe(recipe);
        } catch (IllegalStateException dup) {
            // already registered this session (reload without a clean remove) — safe to ignore
        }
    }
}
