package com.tricore.monument.recipe;

import com.tricore.monument.blessing.BlessingManager;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Blessing-gated custom recipes — the mechanism behind <b>Ancient Knowledge</b> (and reusable for any blessing).
 * Recipes are defined in {@code monument.yml → recipes.*} with an optional {@code requires-blessing: <relicId>};
 * they're registered normally but can only be <em>crafted</em> while that blessing is active. A recipe with no
 * {@code requires-blessing} is always craftable. This lets the owner add powerful recipes later, gated behind a
 * relic, without touching code.
 */
public final class RecipeManager implements Listener {

    private final JavaPlugin plugin;
    private final BlessingManager blessings;
    private final MiniMessage mm = MiniMessage.miniMessage();

    private volatile ConfigurationSection recipes; // monument.yml → "recipes"
    /** Our registered recipe keys → the relicId whose blessing gates them (null = ungated). */
    private final Map<NamespacedKey, String> gate = new HashMap<>();
    private final List<NamespacedKey> registered = new ArrayList<>();

    public RecipeManager(JavaPlugin plugin, BlessingManager blessings, FileConfiguration raw) {
        this.plugin = plugin;
        this.blessings = blessings;
        applyRaw(raw);
    }

    public void applyRaw(FileConfiguration raw) {
        this.recipes = raw != null ? raw.getConfigurationSection("recipes") : null;
    }

    // ------------------------------------------------------------------ (re)registration

    public void registerAll() {
        unregisterAll();
        if (recipes == null) return;
        for (String key : recipes.getKeys(false)) {
            ConfigurationSection r = recipes.getConfigurationSection(key);
            if (r == null) continue;
            try {
                register(key, r);
            } catch (Throwable t) {
                plugin.getLogger().warning("Monument: could not register recipe '" + key + "': " + t.getMessage());
            }
        }
    }

    public void unregisterAll() {
        for (NamespacedKey k : registered) {
            try {
                Bukkit.removeRecipe(k);
            } catch (Throwable ignored) {
            }
        }
        registered.clear();
        gate.clear();
    }

    private void register(String key, ConfigurationSection r) {
        ItemStack result = buildResult(r.getConfigurationSection("result"));
        if (result == null) return;
        NamespacedKey nk = new NamespacedKey(plugin, "unlock_" + key.toLowerCase(Locale.ROOT));
        String type = r.getString("type", "shaped").toLowerCase(Locale.ROOT);
        Recipe recipe;
        if (type.equals("shapeless")) {
            ShapelessRecipe sr = new ShapelessRecipe(nk, result);
            for (String ing : r.getStringList("ingredients")) {
                Material m = material(ing);
                if (m != null) sr.addIngredient(m);
            }
            recipe = sr;
        } else {
            ShapedRecipe sr = new ShapedRecipe(nk, result);
            List<String> shape = r.getStringList("shape");
            if (shape.isEmpty() || shape.size() > 3) return;
            sr.shape(shape.toArray(new String[0]));
            ConfigurationSection ing = r.getConfigurationSection("ingredients");
            if (ing != null) {
                for (String ch : ing.getKeys(false)) {
                    if (ch.length() != 1) continue;
                    Material m = material(ing.getString(ch));
                    if (m != null) sr.setIngredient(ch.charAt(0), m);
                }
            }
            recipe = sr;
        }
        Bukkit.addRecipe(recipe);
        registered.add(nk);
        String reqBlessing = r.getString("requires-blessing");
        if (reqBlessing != null && !reqBlessing.isBlank()) gate.put(nk, reqBlessing.toLowerCase(Locale.ROOT));
    }

    private ItemStack buildResult(ConfigurationSection res) {
        if (res == null) return null;
        Material mat = material(res.getString("material"));
        if (mat == null) return null;
        ItemStack item = new ItemStack(mat, Math.max(1, res.getInt("amount", 1)));
        String name = res.getString("name");
        List<String> lore = res.getStringList("lore");
        if (name != null || !lore.isEmpty()) {
            ItemMeta meta = item.getItemMeta();
            if (name != null) meta.displayName(mm.deserialize(name).decoration(TextDecoration.ITALIC, false));
            if (!lore.isEmpty()) {
                List<net.kyori.adventure.text.Component> l = new ArrayList<>();
                for (String s : lore) l.add(mm.deserialize(s).decoration(TextDecoration.ITALIC, false));
                meta.lore(l);
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    // ------------------------------------------------------------------ gating

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepare(PrepareItemCraftEvent event) {
        Recipe recipe = event.getRecipe();
        String relic = gatedRelic(recipe);
        if (relic != null && !blessings.isActive(relic)) {
            event.getInventory().setResult(null); // can't craft without the blessing
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        String relic = gatedRelic(event.getRecipe());
        if (relic != null && !blessings.isActive(relic)) {
            event.setCancelled(true);
        }
    }

    private String gatedRelic(Recipe recipe) {
        if (recipe instanceof Keyed k) return gate.get(k.getKey());
        return null;
    }

    // ------------------------------------------------------------------ helpers

    private static Material material(String name) {
        if (name == null || name.isBlank()) return null;
        try {
            return Material.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
