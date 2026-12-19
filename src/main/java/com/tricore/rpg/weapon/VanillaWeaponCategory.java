package com.tricore.rpg.weapon;

import org.bukkit.Material;

/**
 * The vanilla item-category vocabulary a Tome targets (REDESIGN-AUTHORITY §3/§6) — the replacement for the old
 * 22 custom archetypes as the tome-compatibility key. A Tome declares which of these categories it may attach to;
 * the dispatcher recognises a tome'd item by its {@code ability_id} PDC and this category (derived live from the
 * held item's {@link Material}), never by a custom-weapon id.
 */
public enum VanillaWeaponCategory {
    SWORD,
    SPEAR,   // real vanilla 26.2 weapon (WOODEN_SPEAR … NETHERITE_SPEAR); Jab/Charge + the LUNGE enchant
    AXE,
    BOW,
    CROSSBOW,
    TRIDENT,
    MACE,
    SHIELD;

    /** True if {@code m} is a vanilla item of this category. */
    public boolean matches(Material m) {
        if (m == null) return false;
        String n = m.name();
        return switch (this) {
            case SWORD -> n.endsWith("_SWORD");
            case SPEAR -> n.endsWith("_SPEAR"); // WOODEN/STONE/COPPER/IRON/GOLDEN/DIAMOND/NETHERITE_SPEAR
            case AXE -> n.endsWith("_AXE");      // "_PICKAXE" ends with "KAXE", not "_AXE" — pickaxes excluded
            case BOW -> m == Material.BOW;
            case CROSSBOW -> m == Material.CROSSBOW;
            case TRIDENT -> m == Material.TRIDENT;
            case MACE -> m == Material.MACE;
            case SHIELD -> m == Material.SHIELD;
        };
    }

    /** The category of {@code m}, or null if it is not a tome-compatible vanilla weapon. */
    public static VanillaWeaponCategory of(Material m) {
        for (VanillaWeaponCategory c : values()) {
            if (c.matches(m)) return c;
        }
        return null;
    }
}
