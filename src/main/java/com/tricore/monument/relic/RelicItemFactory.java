package com.tricore.monument.relic;

import com.tricore.monument.config.MonumentConfig;
import com.tricore.monument.config.RelicDefinition;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds and identifies Monument relic items. Identity lives entirely in the
 * {@link PersistentDataContainer} ({@code tricore:monument_item = relic}, {@code tricore:monument_relic_id
 * = <id>}), independent of the resource-pack model — so a relic is recognised even without the pack, and can
 * never be confused with a vanilla item that merely shares its base material.
 *
 * <p>On Paper 26.2 the appearance is driven by the modern item-model component
 * ({@link ItemMeta#setItemModel}); a legacy {@code custom-model-data} value is also applied when configured,
 * as a fallback for older client packs.
 */
public final class RelicItemFactory {

    private final MiniMessage mm = MiniMessage.miniMessage();
    private final NamespacedKey itemKey;      // marks the stack as a monument relic
    private final NamespacedKey relicIdKey;   // stores which relic it is
    private volatile MonumentConfig config;

    private static final String RELIC_MARKER = "relic";

    public RelicItemFactory(Plugin plugin, MonumentConfig config) {
        this.itemKey = new NamespacedKey(plugin, "monument_item");
        this.relicIdKey = new NamespacedKey(plugin, "monument_relic_id");
        this.config = config;
    }

    public void applyConfig(MonumentConfig config) {
        this.config = config;
    }

    /** @return a fresh relic item for {@code relicId}, or null if unknown. */
    public ItemStack createRelic(String relicId) {
        RelicDefinition def = config.relic(relicId);
        if (def == null) return null;
        ItemStack item = new ItemStack(def.material());
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        meta.displayName(mm.deserialize(def.nameMini()).decoration(TextDecoration.ITALIC, false));

        List<String> loreMini = def.loreMini();
        if (loreMini != null && !loreMini.isEmpty()) {
            List<Component> lore = new ArrayList<>(loreMini.size());
            for (String line : loreMini) lore.add(mm.deserialize(line).decoration(TextDecoration.ITALIC, false));
            meta.lore(lore);
        }

        // Only apply the custom appearance once a resource pack is in use — otherwise the item_model key
        // resolves to nothing client-side and shows the missing-texture (purple/black) model.
        if (config.useItemModels) {
            if (def.model() != null && !def.model().isBlank()) {
                NamespacedKey modelKey = NamespacedKey.fromString(def.model());
                if (modelKey != null) meta.setItemModel(modelKey);
            }
            if (def.customModelData() != null) {
                meta.setCustomModelData(def.customModelData());
            }
        }

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(itemKey, PersistentDataType.STRING, RELIC_MARKER);
        pdc.set(relicIdKey, PersistentDataType.STRING, def.id());

        item.setItemMeta(meta);
        return item;
    }

    /** True if {@code item} is a Monument relic (by PDC, not by model). */
    public boolean isRelic(ItemStack item) {
        return getRelicId(item) != null;
    }

    /** @return the relic id carried by {@code item}, or null if it isn't a Monument relic. */
    public String getRelicId(ItemStack item) {
        if (item == null || item.getType().isAir()) return null;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        String marker = pdc.get(itemKey, PersistentDataType.STRING);
        if (!RELIC_MARKER.equals(marker)) return null;
        return pdc.get(relicIdKey, PersistentDataType.STRING);
    }
}
