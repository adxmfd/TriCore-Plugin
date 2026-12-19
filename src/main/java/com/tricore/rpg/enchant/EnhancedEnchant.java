package com.tricore.rpg.enchant;

import com.tricore.rpg.style.WeaponTier;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The LOCKED registry of the <b>enhanced (above-vanilla) vanilla enchantments</b> — the fourth progression axis
 * (REDESIGN §R4 / {@code canon/enchantments.md} §2). Each entry fixes the enchant's vanilla maximum, its enhanced
 * cap, and the post-Netherite {@link WeaponTier} that gates each above-vanilla step. Everything here is <b>pure</b>
 * (no Bukkit types), so the table + gate rules are deterministically unit-testable; the runtime application (real
 * NBT via {@code addUnsafeEnchantment}) lives in {@link EnhancedEnchantService}.
 *
 * <p><b>Three rules make it safe (canon §1):</b> (1) the item's tier gates the maximum level it may <em>accept</em>
 * — advancing a tier never grants an enchant; (2) each level is earned separately via a consumable
 * <b>Enchantment Upgrade</b> book applied one step at a time at the anvil; (3) balance is per-enchant — anything not
 * in this table stays strictly vanilla. Vanilla {@code max_level} is deliberately NOT raised via datapack, so the
 * ONLY path to an enhanced level is TriCore's controlled anvil application.
 */
public enum EnhancedEnchant {
    // key (registry value)     vanillaMax  enhancedCap   (tier gates resolved in tierGateFor)
    SHARPNESS("sharpness", 5, 7),           // VI = Forged, VII = Masterwork
    POWER("power", 5, 6),                    // VI = Forged
    SMITE("smite", 5, 6),                    // VI = Forged
    BANE_OF_ARTHROPODS("bane_of_arthropods", 5, 6), // VI = Forged
    EFFICIENCY("efficiency", 5, 7),          // VI = Forged, VII = Tempered
    UNBREAKING("unbreaking", 3, 5),          // IV = Forged, V = Tempered
    LOOTING("looting", 3, 4),                // IV = Tempered
    PROTECTION("protection", 4, 5);          // V = Masterwork (never VI)

    private final String key;
    private final int vanillaMax;
    private final int enhancedCap;

    EnhancedEnchant(String key, int vanillaMax, int enhancedCap) {
        this.key = key;
        this.vanillaMax = vanillaMax;
        this.enhancedCap = enhancedCap;
    }

    /** The Minecraft enchantment registry key value (e.g. {@code "sharpness"}, {@code "bane_of_arthropods"}). */
    public String key() { return key; }

    /** The vanilla maximum level (Sharpness 5, Unbreaking 3, …). */
    public int vanillaMax() { return vanillaMax; }

    /** The enhanced cap this enchant may reach (Sharpness 7, Looting 4, …). */
    public int enhancedCap() { return enhancedCap; }

    /**
     * The <b>minimum</b> {@link WeaponTier} an item must be to <em>accept</em> {@code level} of this enchant:
     * {@link WeaponTier#NETHERITE} for any level at or below the vanilla max (no gate), the canon gate tier for an
     * above-vanilla step, or {@code null} if {@code level} exceeds the enhanced cap (illegal). Mirrors canon §3.
     */
    public WeaponTier tierGateFor(int level) {
        if (level <= vanillaMax) return WeaponTier.NETHERITE;   // vanilla levels need no tier
        if (level > enhancedCap) return null;                   // above the cap → never legal
        return switch (this) {
            case SHARPNESS -> level >= 7 ? WeaponTier.MASTERWORK : WeaponTier.FORGED;  // VII Masterwork, VI Forged
            case EFFICIENCY -> level >= 7 ? WeaponTier.TEMPERED : WeaponTier.FORGED;   // VII Tempered, VI Forged
            case UNBREAKING -> level >= 5 ? WeaponTier.TEMPERED : WeaponTier.FORGED;   // V Tempered, IV Forged
            case POWER, SMITE, BANE_OF_ARTHROPODS -> WeaponTier.FORGED;               // VI Forged
            case LOOTING -> WeaponTier.TEMPERED;                                       // IV Tempered
            case PROTECTION -> WeaponTier.MASTERWORK;                                  // V Masterwork
        };
    }

    /** True if an item at {@code itemTier} may accept {@code level} of this enchant (tier ≥ the gate; canon §3). */
    public boolean tierAllows(WeaponTier itemTier, int level) {
        WeaponTier gate = tierGateFor(level);
        if (gate == null) return false;                         // above cap
        WeaponTier t = itemTier == null ? WeaponTier.NETHERITE : itemTier;
        return t.ordinal() >= gate.ordinal();
    }

    /** The canon Enchantment-Upgrade book id for an above-vanilla step, e.g. {@code "enchant_upgrade_sharpness_6"}. */
    public String bookId(int level) {
        return "enchant_upgrade_" + key + "_" + level;
    }

    /** Resolve an enhanced enchant from its registry key value (namespace-tolerant), or null if it isn't enhanceable. */
    public static EnhancedEnchant fromKey(String key) {
        if (key == null) return null;
        String norm = key.trim().toLowerCase(Locale.ROOT);
        int colon = norm.indexOf(':');
        if (colon >= 0) norm = norm.substring(colon + 1);       // tolerate "minecraft:sharpness"
        for (EnhancedEnchant e : values()) {
            if (e.key.equals(norm)) return e;
        }
        return null;
    }

    /** One parsed Enchantment-Upgrade book: its target enchant + the above-vanilla level it applies. */
    public record Upgrade(EnhancedEnchant ench, int level) {}

    /**
     * Parse an Enchantment-Upgrade book id ({@code enchant_upgrade_<ench>_<level>}) into its target enchant + level,
     * or {@code null} if it is not a valid, in-cap, above-vanilla upgrade id. The enchant part may contain
     * underscores ({@code bane_of_arthropods}), so the level is the trailing {@code _<digits>} segment.
     */
    public static Upgrade parseUpgradeBook(String itemId) {
        String prefix = "enchant_upgrade_";
        if (itemId == null || !itemId.startsWith(prefix)) return null;
        String rest = itemId.substring(prefix.length());
        int us = rest.lastIndexOf('_');
        if (us <= 0 || us == rest.length() - 1) return null;    // need "<ench>_<level>"
        EnhancedEnchant e = fromKey(rest.substring(0, us));
        if (e == null) return null;
        int level;
        try {
            level = Integer.parseInt(rest.substring(us + 1));
        } catch (NumberFormatException ex) {
            return null;
        }
        if (level <= e.vanillaMax || level > e.enhancedCap) return null; // must be a real above-vanilla, in-cap step
        return new Upgrade(e, level);
    }

    /** Every canon Enchantment-Upgrade book id (one per above-vanilla step across the whole table). */
    public static List<String> allUpgradeBookIds() {
        List<String> ids = new ArrayList<>();
        for (EnhancedEnchant e : values()) {
            for (int lvl = e.vanillaMax + 1; lvl <= e.enhancedCap; lvl++) ids.add(e.bookId(lvl));
        }
        return ids;
    }
}
