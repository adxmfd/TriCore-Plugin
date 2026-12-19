package com.tricore.rpg.style;

import com.google.common.collect.Multimap;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;

/**
 * The seam through which the R8 Armor Rune / Stone systems ({@code com.tricore.rpg.socket}) plug into the shared
 * item pipeline owned by {@link WeaponStyleService}, without the style package depending on them.
 *
 * <p>Sockets must fold their attribute contributions into the SAME modifier set the tier/style rebuild produces —
 * that is what makes socket-before-upgrade and socket-after-upgrade converge to an identical item, and lets a socket
 * survive every {@link WeaponStyleService#refresh(org.bukkit.inventory.ItemStack)} (tier upgrade, enchant, rename,
 * reload) without a separate {@code setAttributeModifiers} write that a later refresh would wipe.
 */
public interface SocketBridge {

    /**
     * Contribute an armour piece's Stone (and any always-on rune-passive) attribute modifiers into {@code out},
     * scoped to {@code group}. Implementations MUST enforce each stone's explicit total cap and add only concrete,
     * capped modifiers (max-health, movement-speed, knockback-resistance, armor, …). Called inside the armor attribute
     * rebuild, so its effect is re-derived on every refresh. Reads the sockets from {@code meta}'s PDC.
     */
    void contributeArmorAttributes(ItemMeta meta, Material type,
                                   Multimap<Attribute, AttributeModifier> out, EquipmentSlotGroup group);

    /**
     * Static, set-independent threshold hint lines for the rune socketed in an armour piece (for the item's managed
     * lore). The live "Equipped: X/4 — ACTIVE/LOCKED" synergy state depends on the whole worn set and is shown by the
     * Rune HUD, not here. May return an empty list.
     */
    List<Component> runeThresholdLines(String runeId);
}
