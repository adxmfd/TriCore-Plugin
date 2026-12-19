package com.tricore.rpg.socket;

import com.tricore.item.CustomItemDef;
import com.tricore.item.CustomItemFactory;
import com.tricore.item.CustomItemRegistry;
import com.tricore.item.ItemKeys;
import com.tricore.rpg.style.WeaponStyleService;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.Locale;

/**
 * Applies / removes an Armor Rune (one slot) or an Armor Stone (two slots) on an <b>existing</b> armour piece
 * (R8) — the socket analogue of {@link com.tricore.rpg.tome.TomeService}. It mirrors that service's clone / preserve
 * / anti-dupe discipline exactly: {@link #tryApply} never mutates the input — it returns a {@code base.clone()} that
 * preserves the item completely (name, enchants + enhanced markers, durability, trim, tier, other TriCore PDC) and
 * writes only the target socket PDC key, then {@linkplain WeaponStyleService#refresh re-derives} the piece's armor
 * attributes + managed lore. The socket PDC survives every tier upgrade (SmithingTierService clones all PDC) and
 * every refresh (spine seam). Application happens at the <b>ANVIL</b> (left = armour, right = rune/stone) via
 * {@link com.tricore.rpg.tome.AnvilTomeListener}, which owns the atomic take + XP cost.
 */
public final class SocketService {

    /** Which socket a {@link #remove} clears. */
    public enum RemoveTarget { RUNE, STONE1, STONE2, ALL_STONES }

    /** The outcome of a preview/build: validity, a player-facing message, and the produced item (a CLONE) when ok. */
    public record ApplyOutcome(boolean ok, String message, ItemStack result) {}

    /** The outcome of a mutating operation (remove), with a player-facing message. */
    public record Result(boolean ok, String message) {}

    private final ItemKeys keys;
    private final CustomItemRegistry registry;
    private final WeaponStyleService styles;

    public SocketService(ItemKeys keys, CustomItemRegistry registry, WeaponStyleService styles) {
        this.keys = keys;
        this.registry = registry;
        this.styles = styles;
    }

    /**
     * The socket-item id ({@code rune_*} / {@code stone_*}) carried by {@code stack}, or null if it is neither — the
     * predicate the Anvil listener uses to recognise a socket application (mirrors {@code TomeService#tomeIdOf}).
     */
    public String socketItemIdOf(ItemStack stack) {
        CustomItemFactory f = registry.factory();
        String id = f.itemId(stack);
        if (id == null) return null;
        return (RuneType.isRuneId(id) || StoneStat.isStoneId(id)) ? id : null;
    }

    /**
     * Validate + build the result of socketing {@code socketId} into {@code base}, <b>without mutating base</b>.
     * Rules: {@code base} must be armour; a Rune needs the (single) Rune slot free and is rejected as a duplicate if
     * one is already present; a Stone needs a free Stone slot and its slot-restriction (if any) must match the piece
     * (duplicate Stones are allowed and stack). The result is a preserving {@code base.clone()} with only the socket
     * PDC set and the managed lore/attributes refreshed.
     */
    public ApplyOutcome tryApply(ItemStack base, String socketId) {
        CustomItemDef def = registry.get(socketId);
        if (def == null || socketId == null || !(RuneType.isRuneId(socketId) || StoneStat.isStoneId(socketId))) {
            return new ApplyOutcome(false, "Unknown socket item: " + socketId + ".", null);
        }
        if (base == null || base.getType().isAir()) {
            return new ApplyOutcome(false, "Place the armour piece you want to socket.", null);
        }
        if (!WeaponStyleService.isArmorMaterial(base.getType())) {
            return new ApplyOutcome(false, "Runes and Stones can only be socketed into armour.", null);
        }
        ArmorPiece piece = ArmorPiece.of(base.getType());
        if (piece == null) {
            return new ApplyOutcome(false, "That is not a socketable armour piece.", null);
        }

        if (RuneType.isRuneId(socketId)) {
            RuneType rune = RuneType.byId(socketId);
            if (rune == null) return new ApplyOutcome(false, "Unknown rune: " + socketId + ".", null);
            String existing = SocketItems.runeId(base, keys);
            if (existing != null) {
                return new ApplyOutcome(false, existing.equals(socketId)
                        ? "This piece already carries the " + rune.display() + " Rune."
                        : "This piece already has a Rune socketed — remove it first (/rune remove rune).", null);
            }
            return build(base, keys.socketRune, socketId,
                    "Socketed the " + rune.display() + " Rune into your " + piece.label() + ".");
        }

        // Stone
        StoneStat stone = StoneStat.byId(socketId);
        if (stone == null) return new ApplyOutcome(false, "Unknown stone: " + socketId + ".", null);
        if (!stone.allowsPiece(piece)) {
            return new ApplyOutcome(false, stone.display() + " can only be socketed into " + stone.restrictionLabel()
                    + " (this is a " + piece.label() + ").", null);
        }
        NamespacedKey slot;
        if (SocketItems.stone1(base, keys) == null) slot = keys.socketStone1;
        else if (SocketItems.stone2(base, keys) == null) slot = keys.socketStone2;
        else return new ApplyOutcome(false, "Both Stone slots on this piece are full — remove one first "
                + "(/rune remove stone1|stone2).", null);
        return build(base, slot, socketId, "Socketed a " + stone.display() + " into your " + piece.label() + ".");
    }

    /** Clone {@code base}, set {@code key = socketId}, refresh the managed armor attributes + lore, and return it. */
    private ApplyOutcome build(ItemStack base, NamespacedKey key, String socketId, String message) {
        ItemStack result = base.clone();                 // preserve the ACTUAL item — never mint a fresh one
        ItemMeta meta = result.getItemMeta();
        if (meta == null) return new ApplyOutcome(false, "That armour piece can't hold a socket.", null);
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, socketId);
        result.setItemMeta(meta);
        styles.refresh(result);                          // re-derive armor attributes + rebuild the socket lore
        return new ApplyOutcome(true, message, result);
    }

    /**
     * Controlled REMOVE (destroys the socketed item — it is not returned, closing any dupe path) on the player's
     * held armour piece: clears the target socket PDC, refreshes the managed lore/attributes, and writes the item
     * back. Mutates the held item directly (the {@code /rune remove} path — there is no anvil ingredient for removal).
     */
    public Result remove(Player player, RemoveTarget target) {
        ItemStack held = player.getInventory().getItemInMainHand();
        if (held == null || held.getType().isAir()) {
            return new Result(false, "Hold the armour piece in your main hand.");
        }
        if (!WeaponStyleService.isArmorMaterial(held.getType())) {
            return new Result(false, "That is not an armour piece.");
        }
        ItemMeta meta = held.getItemMeta();
        if (meta == null) return new Result(false, "That item can't be modified.");
        var pdc = meta.getPersistentDataContainer();
        boolean changed = false;
        String what;
        switch (target) {
            case RUNE -> {
                if (SocketItems.runeId(held, keys) == null) return new Result(false, "That piece has no Rune to remove.");
                pdc.remove(keys.socketRune);
                changed = true;
                what = "Rune";
            }
            case STONE1 -> {
                if (SocketItems.stone1(held, keys) == null) return new Result(false, "Stone Slot I is empty.");
                pdc.remove(keys.socketStone1);
                changed = true;
                what = "Stone Slot I";
            }
            case STONE2 -> {
                if (SocketItems.stone2(held, keys) == null) return new Result(false, "Stone Slot II is empty.");
                pdc.remove(keys.socketStone2);
                changed = true;
                what = "Stone Slot II";
            }
            case ALL_STONES -> {
                if (SocketItems.stone1(held, keys) == null && SocketItems.stone2(held, keys) == null) {
                    return new Result(false, "That piece has no Stones to remove.");
                }
                pdc.remove(keys.socketStone1);
                pdc.remove(keys.socketStone2);
                changed = true;
                what = "all Stones";
            }
            default -> {
                return new Result(false, "Unknown removal target.");
            }
        }
        if (!changed) return new Result(false, "Nothing to remove.");
        held.setItemMeta(meta);
        styles.refresh(held);
        return new Result(true, "Removed the " + what + " from your "
                + held.getType().name().toLowerCase(Locale.ROOT) + " (destroyed).");
    }
}
