package com.tricore.crown;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Equippable;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * "Crowns" — a helmet you can craft from a range of materials. Every crown, whatever its material, is a
 * head-equippable cosmetic that grants a fixed armor bonus (default +2.5 armor, +1 toughness); the material is
 * purely visual. A remake of the look of kreezxil/Just-Enough-Crowns, but server-side: identity lives in the
 * item's PDC (so a crown is recognised even without the resource pack), the held look uses the modern
 * {@code item_model} component and the worn look uses the {@code equippable} component's custom asset. Both point
 * at {@code tricore:crown_<material>} assets shipped in the TriCore resource pack.
 *
 * <p>The base item is inert ({@link Material#PAPER}) so the crown carries EXACTLY the configured armor values with
 * no innate helmet armor leaking in; the {@code equippable} component is what makes it wearable on the head.
 */
public final class CrownManager {

    /** One craftable crown variant. */
    public record CrownDef(String id, Material ingredient, String nameMini, int customModelData) {
    }

    /** A resolved crafting recipe for one crown: the grid shape plus what each character maps to. */
    public record RecipeSpec(List<String> shape, Map<Character, Material> ingredients) {
    }

    private final JavaPlugin plugin;
    private final MiniMessage mm = MiniMessage.miniMessage();

    private final NamespacedKey crownKey;       // PDC marker: which crown material this is
    private final NamespacedKey armorModKey;    // attribute-modifier keys (stable, so reloads replace cleanly)
    private final NamespacedKey toughnessModKey;

    /** id -> definition, in display order. */
    private final Map<String, CrownDef> defs = new LinkedHashMap<>();
    /** id -> resolved crafting recipe (built from defaults + config in {@link #reload()}). */
    private final Map<String, RecipeSpec> recipes = new LinkedHashMap<>();
    private final List<NamespacedKey> registeredRecipes = new ArrayList<>();

    // ---- config ----
    private boolean enabled;
    private double armor;
    private double toughness;
    private boolean useItemModels;
    private List<String> recipeShape;

    /** The built-in roster (owner-confirmed): gold + five recolours. Ingredient + name colour per material. */
    private static final List<CrownDef> DEFAULTS = List.of(
            new CrownDef("gold", Material.GOLD_INGOT, "<gradient:#dba213:#eaee57>Gold Crown</gradient>", 3910001),
            new CrownDef("diamond", Material.DIAMOND, "<gradient:#4e9ea0:#b4f6fa>Diamond Crown</gradient>", 3910002),
            new CrownDef("netherite", Material.NETHERITE_INGOT, "<gradient:#3a2f33:#8a747a>Netherite Crown</gradient>", 3910003),
            new CrownDef("emerald", Material.EMERALD, "<gradient:#1b8a4f:#7de89a>Emerald Crown</gradient>", 3910004),
            new CrownDef("amethyst", Material.AMETHYST_SHARD, "<gradient:#8a4ec2:#cba2f2>Amethyst Crown</gradient>", 3910005),
            new CrownDef("copper", Material.COPPER_INGOT, "<gradient:#8a3f28:#e8966e>Copper Crown</gradient>", 3910006));

    public CrownManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.crownKey = new NamespacedKey(plugin, "crown");
        this.armorModKey = new NamespacedKey(plugin, "crown_armor");
        this.toughnessModKey = new NamespacedKey(plugin, "crown_toughness");
        reload();
    }

    public void reload() {
        var c = plugin.getConfig();
        enabled = c.getBoolean("crowns.enabled", true);
        armor = c.getDouble("crowns.armor", 2.5);
        toughness = c.getDouble("crowns.toughness", 1.0);
        useItemModels = c.getBoolean("crowns.use-item-models", true);
        recipeShape = c.getStringList("crowns.recipe-shape");
        if (recipeShape == null || !validShape(recipeShape)) {
            recipeShape = List.of("M M", "MMM"); // two points over a band — reads as a crown
        }
        defs.clear();
        recipes.clear();
        ConfigurationSection mats = c.getConfigurationSection("crowns.materials");
        for (CrownDef d : DEFAULTS) {
            defs.put(d.id(), d);
            recipes.put(d.id(), resolveRecipe(d, mats == null ? null : mats.getConfigurationSection(d.id())));
        }
    }

    /** Builds the recipe for a crown: the global crown shape with 'M' = its material, plus any per-crown overrides
     *  ({@code crowns.materials.<id>.shape} / {@code .ingredient} / {@code .ingredients: {X: MATERIAL}}). */
    private RecipeSpec resolveRecipe(CrownDef d, ConfigurationSection ms) {
        List<String> shape = recipeShape;
        Material main = d.ingredient();
        Map<Character, Material> ing = new LinkedHashMap<>();
        if (ms != null) {
            List<String> s = ms.getStringList("shape");
            if (s != null && validShape(s)) shape = s;
            Material ov = materialOf(ms.getString("ingredient"));
            if (ov != null) main = ov;
            ConfigurationSection extra = ms.getConfigurationSection("ingredients");
            if (extra != null) {
                for (String ch : extra.getKeys(false)) {
                    if (ch.length() != 1) continue;
                    Material em = materialOf(extra.getString(ch));
                    if (em != null) ing.put(ch.charAt(0), em);
                }
            }
        }
        ing.putIfAbsent('M', main); // 'M' always defaults to the crown's own material
        return new RecipeSpec(shape, ing);
    }

    private static boolean validShape(List<String> shape) {
        if (shape.isEmpty() || shape.size() > 3) return false;
        for (String row : shape) {
            if (row == null || row.isEmpty() || row.length() > 3) return false;
        }
        return true;
    }

    private static Material materialOf(String name) {
        if (name == null || name.isBlank()) return null;
        try {
            return Material.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public boolean enabled() {
        return enabled;
    }

    public java.util.Collection<CrownDef> definitions() {
        return defs.values();
    }

    public CrownDef def(String id) {
        return id == null ? null : defs.get(id.toLowerCase(Locale.ROOT));
    }

    // ------------------------------------------------------------------ item building

    /** Builds a fresh crown item for {@code id}, or null if unknown. */
    public ItemStack create(String id) {
        CrownDef d = def(id);
        if (d == null) return null;
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        meta.displayName(mm.deserialize(d.nameMini()).decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                mm.deserialize("<gray>A crown fit for royalty.").decoration(TextDecoration.ITALIC, false),
                mm.deserialize("<dark_gray>+" + trim(armor) + " Armor, +" + trim(toughness) + " Toughness")
                        .decoration(TextDecoration.ITALIC, false)));
        meta.setMaxStackSize(1);
        meta.setEnchantmentGlintOverride(true); // a subtle royal shimmer

        // Fixed armor on the head slot only — base PAPER has no innate armor, so these are the exact totals.
        meta.addAttributeModifier(Attribute.ARMOR,
                new AttributeModifier(armorModKey, armor, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.HEAD));
        meta.addAttributeModifier(Attribute.ARMOR_TOUGHNESS,
                new AttributeModifier(toughnessModKey, toughness, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.HEAD));

        // Held/inventory look (resource pack). Kept off when no pack is in use so it doesn't show missing-texture.
        if (useItemModels) {
            meta.setItemModel(new NamespacedKey("tricore", "crown_" + d.id()));
            meta.setCustomModelData(d.customModelData()); // fallback for older packs / Geyser custom-item mapping
        }

        // Identity by PDC — survives with or without the pack, never collides with a vanilla item.
        meta.getPersistentDataContainer().set(crownKey, PersistentDataType.STRING, d.id());
        item.setItemMeta(meta);

        // Worn look + makes any base item wearable on the head. equipOnInteract = right-click to wear.
        item.setData(DataComponentTypes.EQUIPPABLE, Equippable.equippable(EquipmentSlot.HEAD)
                .assetId(Key.key("tricore", "crown_" + d.id()))
                .equipOnInteract(true)
                .swappable(true)
                .dispensable(true)
                .damageOnHurt(false)
                .build());
        return item;
    }

    /** @return the crown material id carried by {@code item}, or null if it isn't a TriCore crown. */
    public String crownId(ItemStack item) {
        if (item == null || item.getType().isAir()) return null;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;
        return meta.getPersistentDataContainer().get(crownKey, PersistentDataType.STRING);
    }

    public boolean isCrown(ItemStack item) {
        return crownId(item) != null;
    }

    // ------------------------------------------------------------------ recipes

    /** (Re)registers one shaped crown recipe per material and grants it to online players. Safe to call on reload. */
    public void registerRecipes() {
        unregisterRecipes();
        if (!enabled) return;
        for (CrownDef d : defs.values()) {
            try {
                RecipeSpec spec = recipes.get(d.id());
                if (spec == null) continue;
                NamespacedKey key = new NamespacedKey(plugin, "crown_" + d.id());
                ShapedRecipe recipe = new ShapedRecipe(key, create(d.id()));
                recipe.shape(spec.shape().toArray(new String[0]));
                for (Map.Entry<Character, Material> e : spec.ingredients().entrySet()) {
                    recipe.setIngredient(e.getKey(), e.getValue());
                }
                Bukkit.addRecipe(recipe);
                registeredRecipes.add(key);
            } catch (Throwable t) {
                plugin.getLogger().warning("crowns: could not register recipe for '" + d.id() + "': " + t.getMessage());
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) discover(p); // show them in the recipe book right away
    }

    public void unregisterRecipes() {
        for (NamespacedKey k : registeredRecipes) {
            try {
                Bukkit.removeRecipe(k);
            } catch (Throwable ignored) {
            }
        }
        registeredRecipes.clear();
    }

    /** Unlocks the crown recipes in {@code p}'s recipe book (added recipes aren't discoverable until granted). */
    public void discover(Player p) {
        if (!enabled || p == null || registeredRecipes.isEmpty()) return;
        try {
            p.discoverRecipes(registeredRecipes);
        } catch (Throwable t) {
            for (NamespacedKey k : registeredRecipes) {
                try {
                    p.discoverRecipe(k);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** The resolved recipe for a crown (for display), or null if unknown. */
    public RecipeSpec recipe(String id) {
        return id == null ? null : recipes.get(id.toLowerCase(Locale.ROOT));
    }

    public Component name(String id) {
        CrownDef d = def(id);
        return d == null ? Component.text(id) : mm.deserialize(d.nameMini());
    }

    public Component msg(String mini) {
        return mm.deserialize(mini);
    }

    private static String trim(double v) {
        return (v == Math.floor(v)) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
