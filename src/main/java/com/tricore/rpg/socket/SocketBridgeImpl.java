package com.tricore.rpg.socket;

import com.google.common.collect.Multimap;
import com.tricore.rpg.style.SocketBridge;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/**
 * The R8 side of the {@link SocketBridge} seam (registered on {@code WeaponStyleService.setSocketBridge}).
 *
 * <ul>
 *   <li>{@link #contributeArmorAttributes} is a deliberate <b>no-op</b>: Stones are summed across the whole worn set
 *       and applied as HARD-CAPPED player-level attribute modifiers by {@link StoneEffectService}. A per-item
 *       modifier can't honour a set-wide total cap (four pieces would each add their own), so sockets never fold
 *       attributes into the item's own modifier set — they only ride the lore pipeline through this bridge.</li>
 *   <li>{@link #runeThresholdLines} supplies the static, set-independent threshold hint lines for a socketed rune's
 *       managed armour lore. The live "Equipped X/4 — ACTIVE/LOCKED" synergy state (which depends on the whole worn
 *       set) is shown by the {@link RuneHud}, not here.</li>
 * </ul>
 */
public final class SocketBridgeImpl implements SocketBridge {

    private static final TextColor RUNE_HINT = TextColor.color(0x9E7BB5);

    @Override
    public void contributeArmorAttributes(ItemMeta meta, Material type,
                                          Multimap<Attribute, AttributeModifier> out, EquipmentSlotGroup group) {
        // Intentionally empty — see the class Javadoc. Stones live in the worn-set recompute (hard-capped),
        // never as per-item attribute modifiers.
    }

    @Override
    public List<Component> runeThresholdLines(String runeId) {
        RuneType rune = RuneType.byId(runeId);
        if (rune == null) return List.of();
        List<Component> lines = new ArrayList<>();
        for (RuneThreshold t : rune.thresholds()) {
            lines.add(Component.text("  ")
                    .append(Component.text("(" + t.pieces() + "/" + RuneType.MAX_PIECES + ") ", RUNE_HINT))
                    .append(Component.text(t.hint(), NamedTextColor.GRAY))
                    .decoration(TextDecoration.ITALIC, false));
        }
        return lines;
    }
}
