package com.tricore.monument.setup;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.List;

/**
 * The Monument Setup Wand — a glowing stick bound to one relic that lets an admin configure pedestals by
 * clicking instead of typing coordinates. Identity + the bound relic live in the wand's PDC. It sets no
 * custom item model, so it always renders as a normal stick (no resource pack needed).
 */
public final class MonumentWand {

    /** Sentinel "relic" the wand can be bound to for configuring the central Core. */
    public static final String CORE = "@core";

    private final MiniMessage mm = MiniMessage.miniMessage();
    private final NamespacedKey wandKey;
    private final NamespacedKey relicKey;

    public MonumentWand(Plugin plugin) {
        this.wandKey = new NamespacedKey(plugin, "monument_wand");
        this.relicKey = new NamespacedKey(plugin, "monument_wand_relic");
    }

    /** Builds a wand bound to {@code relicId}. */
    public ItemStack create(String relicId) {
        ItemStack item = new ItemStack(Material.STICK);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(mm.deserialize("<gradient:#FFD700:#FFFFFF>Monument Setup Wand</gradient>")
                .decoration(TextDecoration.ITALIC, false));
        Component bound = CORE.equals(relicId)
                ? line("<gray>Bound to: <gold>the Monument Core", null)
                : line("<gray>Bound to: <yellow><relic>", relicId);
        meta.lore(List.of(
                bound,
                line("", null),
                line("<white>Right-click block <dark_gray>» <gray>set pedestal/Core here", null),
                line("<white>Shift + right-click block <dark_gray>» <gray>add light block", null),
                line("<white>Shift + right-click air <dark_gray>» <gray>add energy waypoint (your spot)", null),
                line("<white>Right-click air <dark_gray>» <gray>cycle relic (… then the Core)", null)));
        meta.setEnchantmentGlintOverride(true); // subtle glow, no texture needed
        var pdc = meta.getPersistentDataContainer();
        pdc.set(wandKey, PersistentDataType.STRING, "true");
        pdc.set(relicKey, PersistentDataType.STRING, relicId);
        item.setItemMeta(meta);
        return item;
    }

    public boolean isWand(ItemStack item) {
        if (item == null || item.getType() != Material.STICK) return false;
        ItemMeta meta = item.getItemMeta();
        return meta != null && "true".equals(meta.getPersistentDataContainer().get(wandKey, PersistentDataType.STRING));
    }

    /** @return the relic this wand is bound to, or null if it isn't a wand. */
    public String boundRelic(ItemStack item) {
        if (!isWand(item)) return null;
        return item.getItemMeta().getPersistentDataContainer().get(relicKey, PersistentDataType.STRING);
    }

    private Component line(String miniMessage, String relicId) {
        Component c = relicId == null
                ? mm.deserialize(miniMessage)
                : mm.deserialize(miniMessage, Placeholder.unparsed("relic", relicId));
        return c.decoration(TextDecoration.ITALIC, false);
    }
}
