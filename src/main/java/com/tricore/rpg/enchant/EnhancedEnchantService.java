package com.tricore.rpg.enchant;

import com.tricore.item.CustomItemFactory;
import com.tricore.item.ItemKeys;
import com.tricore.item.LoreRenderer;
import com.tricore.rpg.style.WeaponStyleService;
import com.tricore.rpg.style.WeaponTier;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * Applies a consumable <b>Enchantment Upgrade</b> book (an {@code enchant_upgrade_<ench>_<level>} custom item) to a
 * compatible, sufficiently-tiered item — the enhanced-enchant axis (REDESIGN §R4 / {@code canon/enchantments.md}).
 * It mirrors {@link com.tricore.rpg.tome.TomeService#tryApply} and {@link com.tricore.rpg.tome.SmithingTierService}:
 * validate + clone (never mutate the input), apply <b>real above-vanilla NBT</b> ({@link ItemMeta#addEnchant} with
 * {@code ignoreLevelRestriction=true}), stamp the {@code enhanced_<ench>} legitimacy marker, then re-derive the
 * managed presentation via {@link WeaponStyleService#refresh} so the compact enchant block shows the new level
 * (Sharpness VII, …). Applied at the anvil (weapon LEFT + book RIGHT + XP), one step at a time, tier-checked.
 *
 * <p>The levels are <b>genuine NBT</b> — vanilla computes effects from the level value, so they function, render with
 * roman numerals, and persist through storage/trade/death/restart natively. Vanilla {@code max_level} is NOT raised
 * (canon §1), so this controlled anvil handler is the only path to an enhanced level; a raw vanilla combine cannot
 * apply these PDC-only books (they carry no stored enchantment) and cannot fabricate a level.
 */
public final class EnhancedEnchantService {

    /** The outcome of a preview/apply: validity, a player-facing message, and the produced item (a CLONE) when ok. */
    public record ApplyOutcome(boolean ok, String message, ItemStack result) {}

    private final ItemKeys keys;
    private final CustomItemFactory factory;
    private final WeaponStyleService styles;

    public EnhancedEnchantService(ItemKeys keys, CustomItemFactory factory, WeaponStyleService styles) {
        this.keys = keys;
        this.factory = factory;
        this.styles = styles;
    }

    /** The Enchantment-Upgrade book id ({@code enchant_upgrade_*}) carried by {@code stack}, or null. */
    public String upgradeBookIdOf(ItemStack stack) {
        String id = factory.itemId(stack);
        return (id != null && id.startsWith("enchant_upgrade_")) ? id : null;
    }

    /**
     * Validate + build the result of applying the Enchantment-Upgrade book {@code bookId} to {@code base}, without
     * mutating base. Enforces: known/in-cap book, the enchant is applicable to the item (or already present),
     * <b>one step at a time</b> (the item must already hold the immediately-preceding level), and the item's
     * {@code item_tier} is high enough to accept the level (canon §3, re-checked atomically at apply time).
     */
    public ApplyOutcome tryApply(ItemStack base, String bookId) {
        EnhancedEnchant.Upgrade up = EnhancedEnchant.parseUpgradeBook(bookId);
        if (up == null) return fail("That is not a valid Enchantment Upgrade.");
        EnhancedEnchant ench = up.ench();
        int level = up.level();
        Enchantment bukkit = resolve(ench);
        if (bukkit == null) return fail("This server has no " + pretty(ench) + " enchantment.");
        if (base == null || base.getType().isAir()) return fail("Place the item you want to upgrade.");

        ItemMeta meta = base.getItemMeta();
        if (meta == null) return fail("That item can't hold an enchantment.");
        if (!bukkit.canEnchantItem(base) && !meta.hasEnchant(bukkit)) {
            return fail(pretty(ench) + " can't be applied to that item.");
        }
        int current = meta.getEnchantLevel(bukkit);
        if (current != level - 1) {
            return fail("Apply " + pretty(ench) + " " + LoreRenderer.roman(level - 1) + " first — one level at a time.");
        }
        WeaponTier itemTier = WeaponTier.fromPdc(factory.itemTier(base));
        if (!ench.tierAllows(itemTier, level)) {
            WeaponTier gate = ench.tierGateFor(level);
            return fail(pretty(ench) + " " + LoreRenderer.roman(level) + " needs a "
                    + (gate == null ? "higher-tier" : gate.displayName()) + " item — this one is "
                    + itemTier.displayName() + ".");
        }

        ItemStack result = base.clone();               // preserve the ACTUAL item — never mint a fresh one
        ItemMeta rmeta = result.getItemMeta();
        rmeta.addEnchant(bukkit, level, true);         // REAL above-vanilla NBT (ignoreLevelRestriction)
        rmeta.getPersistentDataContainer().set(keys.enhancedMarker(ench.key()), PersistentDataType.INTEGER, level);
        result.setItemMeta(rmeta);
        styles.refresh(result);                        // rebuild the compact enchant block + HIDE_ENCHANTS + glint
        return new ApplyOutcome(true, "Applied " + pretty(ench) + " " + LoreRenderer.roman(level) + ".", result);
    }

    /**
     * The anvil anti-clamp guard (canon §6): if {@code vanillaResult} is a TriCore-enhanced item (carries an
     * {@code enhanced_<ench>} marker), return a clone with any clamped/stripped enhanced level restored and the
     * managed presentation rebuilt (so a vanilla rename/repair/book combine can never clamp Sharpness VII back to V
     * or hide it). Returns the input unchanged when it is not an enhanced item, or null for a null result.
     */
    public ItemStack protectEnhanced(ItemStack vanillaResult) {
        if (vanillaResult == null) return null;
        ItemMeta meta = vanillaResult.getItemMeta();
        if (meta == null || !hasMarker(meta, keys)) return vanillaResult; // not an enhanced item → leave vanilla alone
        ItemStack out = vanillaResult.clone();
        styles.refresh(out); // restores clamped markers + rebuilds the compact block + attributes (enhanced = Forged+)
        return out;
    }

    // ------------------------------------------------------------------ static preservation helpers

    /**
     * Re-apply any enhanced level a vanilla path may have clamped back to the vanilla maximum, reading the
     * {@code enhanced_<ench>} markers as the source of truth (canon §6/§7 preservation). Called from the managed
     * refresh pipeline ({@link WeaponStyleService#refresh}) and the anvil clamp guard, so an enhanced level is never
     * lost to a vanilla anvil combine, grindstone slip, or any other path. Mutates {@code meta} in place. Never
     * lowers a level and never fabricates one beyond its marker.
     */
    public static void restoreMarkers(ItemMeta meta, ItemKeys keys) {
        if (meta == null) return;
        for (EnhancedEnchant ench : EnhancedEnchant.values()) {
            Integer marked = meta.getPersistentDataContainer()
                    .get(keys.enhancedMarker(ench.key()), PersistentDataType.INTEGER);
            if (marked == null) continue;
            if (marked <= ench.vanillaMax() || marked > ench.enhancedCap()) continue; // ignore a bogus marker
            Enchantment bukkit = resolve(ench);
            if (bukkit == null) continue;
            if (meta.getEnchantLevel(bukkit) < marked) {
                meta.addEnchant(bukkit, marked, true); // restore the clamped/stripped level from the legitimacy marker
            }
        }
    }

    /** True if {@code meta} carries any {@code enhanced_<ench>} legitimacy marker (an enhanced item to protect). */
    public static boolean hasMarker(ItemMeta meta, ItemKeys keys) {
        if (meta == null) return false;
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        for (EnhancedEnchant ench : EnhancedEnchant.values()) {
            if (pdc.has(keys.enhancedMarker(ench.key()), PersistentDataType.INTEGER)) return true;
        }
        return false;
    }

    private static Enchantment resolve(EnhancedEnchant ench) {
        try {
            return Registry.ENCHANTMENT.get(NamespacedKey.minecraft(ench.key()));
        } catch (Throwable t) {
            return Enchantment.getByKey(NamespacedKey.minecraft(ench.key())); // fallback for older API shapes
        }
    }

    private static String pretty(EnhancedEnchant ench) {
        return LoreRenderer.enchantDisplayName(ench.key());
    }

    private static ApplyOutcome fail(String message) {
        return new ApplyOutcome(false, message, null);
    }
}
