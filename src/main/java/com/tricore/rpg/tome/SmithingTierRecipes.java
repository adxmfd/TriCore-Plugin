package com.tricore.rpg.tome;

import com.tricore.item.CustomItemDef;
import com.tricore.item.CustomItemFactory;
import com.tricore.item.CustomItemRegistry;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.SmithingTransformRecipe;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

/**
 * Registers the post-Netherite tier upgrades as real {@link SmithingTransformRecipe}s (R4 feel-check fix).
 *
 * <p><b>Why this is required:</b> the vanilla Smithing Table gates each input slot by the <em>registered smithing
 * recipes</em> — the base slot's {@code mayPlace} predicate only accepts an item that is the base ingredient of some
 * registered recipe (in 1.21.2+ this is the {@code SMITHING_BASE} recipe-property set, the union of every smithing
 * recipe's base ingredient). A Netherite item is the base of <b>no</b> vanilla recipe, so the GUI refused to accept
 * it into the base slot — and {@link PrepareSmithingEvent} only fires <em>after</em> inputs are placed, so listening
 * for it alone could never help (R3's mistake). Registering these recipes adds the tier weapons/armor to
 * {@code SMITHING_BASE} and the tier materials to {@code SMITHING_ADDITION}, so the slots accept them and the event
 * fires. {@link SmithingTierListener} then overrides the result with the meta-preserving clone and does the atomic
 * anti-dupe take (the registered result is only a never-shown placeholder).
 *
 * <p><b>Match precision (no exploit):</b> the template ingredient is an {@link RecipeChoice.ExactChoice} of the minted
 * tier template, so only a genuine TriCore template triggers the recipe (a vanilla netherite template can never match,
 * closing a placeholder-dupe path). The template slot itself already accepts the item because it shares the vanilla
 * {@code NETHERITE_UPGRADE_SMITHING_TEMPLATE} material. Base/addition use {@link RecipeChoice.MaterialChoice} so the
 * slots are guaranteed to accept the required items — note the addition materials are now plain vanilla items (Netherite
 * Scrap / Echo Shard / Amethyst Shard, R4 visual pass), so {@link RecipeChoice.MaterialChoice} governs slot-acceptance
 * only. Validity is decided by {@link SmithingTierService#tryUpgrade}, which re-checks the exact tier + the material's
 * {@code item_id} PDC (a plain vanilla scrap/shard has none) on BOTH the preview and the atomic take — so a wrong-tier
 * base or a look-alike vanilla material yields no result and is never consumed.
 */
public final class SmithingTierRecipes {

    private SmithingTierRecipes() {}

    /** Base-slot materials the tier upgrades accept: Netherite weapons/armor + the single-material weapons. */
    private static final String[] BASE_MATERIAL_NAMES = {
            "NETHERITE_SWORD", "NETHERITE_AXE", "NETHERITE_SPEAR",           // material-ladder weapons (Netherite tier)
            "MACE", "BOW", "CROSSBOW", "TRIDENT", "SHIELD",                  // single-material weapons (no ladder)
            "NETHERITE_HELMET", "NETHERITE_CHESTPLATE", "NETHERITE_LEGGINGS", "NETHERITE_BOOTS", // armor (Protection V)
    };

    /**
     * (Re)register the three tier recipes. Idempotent — removes any prior registration first, so a plugin reload is
     * safe. Called from {@link com.tricore.rpg.RpgModule#enable()} after the canon items are registered.
     */
    public static void register(JavaPlugin plugin, CustomItemRegistry registry, CustomItemFactory factory) {
        RecipeChoice.MaterialChoice base = baseChoice();
        if (base == null) {
            plugin.getLogger().warning("[RPG] No tier base materials resolved — smithing tier recipes NOT registered.");
            return;
        }
        registerOne(plugin, registry, factory, "tier_forging", "template_forging", "mat_infernal_steel", base);
        registerOne(plugin, registry, factory, "tier_tempering", "template_tempering", "mat_hollow_essence", base);
        registerOne(plugin, registry, factory, "tier_masterwork", "template_masterwork", "mat_astral_crystal", base);
    }

    private static void registerOne(JavaPlugin plugin, CustomItemRegistry registry, CustomItemFactory factory,
                                    String keyName, String templateId, String mineralId, RecipeChoice.MaterialChoice base) {
        CustomItemDef templateDef = registry.get(templateId);
        CustomItemDef mineralDef = registry.get(mineralId);
        if (templateDef == null || mineralDef == null) {
            plugin.getLogger().warning("[RPG] Missing tier def (" + templateId + "/" + mineralId + ") — recipe skipped.");
            return;
        }
        ItemStack template = factory.create(templateDef);          // minted exactly as a player receives it
        NamespacedKey key = new NamespacedKey(plugin, keyName);
        try {
            Bukkit.removeRecipe(key);                               // idempotent on reload
        } catch (Throwable ignored) {
            // older API without removeRecipe(key) — a fresh addRecipe will throw below and be caught
        }
        // Placeholder result: ALWAYS overridden by SmithingTierListener#onPrepare (a matching combo always carries a
        // tier template → the listener owns the result), so this is never shown to a player.
        ItemStack placeholder = new ItemStack(Material.NETHERITE_SWORD);
        SmithingTransformRecipe recipe = new SmithingTransformRecipe(
                key, placeholder,
                new RecipeChoice.ExactChoice(template),             // template — precise (only OUR tier template)
                base,                                               // base — Netherite weapons/armor + single-mat weapons
                new RecipeChoice.MaterialChoice(mineralDef.material())); // addition — the tier material's base material
        try {
            Bukkit.addRecipe(recipe);
        } catch (Throwable t) {
            plugin.getLogger().warning("[RPG] Failed to register tier recipe " + keyName + ": " + t);
        }
    }

    private static RecipeChoice.MaterialChoice baseChoice() {
        List<Material> mats = baseMaterials();
        return mats.isEmpty() ? null : new RecipeChoice.MaterialChoice(mats);
    }

    /** The resolved base-slot materials (materials absent on this build are dropped). Package-private for tests. */
    static List<Material> baseMaterials() {
        List<Material> mats = new ArrayList<>();
        for (String name : BASE_MATERIAL_NAMES) {
            Material m = Material.getMaterial(name); // tolerate a material absent on this build (e.g. NETHERITE_SPEAR)
            if (m != null) mats.add(m);
        }
        return mats;
    }
}
