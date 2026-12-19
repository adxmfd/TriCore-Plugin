package com.tricore.rpg.testkit;

import com.tricore.item.CustomItemRegistry;
import com.tricore.item.ItemKeys;
import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityRegistry;
import com.tricore.rpg.style.WeaponStyle;
import com.tricore.rpg.style.WeaponStyleService;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.tome.TomeService;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

/**
 * The weapon-test forge ({@code testkit}) — builds a fully-composed styled + tomed + tiered weapon item-based, using
 * the SAME services legitimate play uses so a test weapon is byte-identical to an earned one: stamp the
 * {@code weapon_style}/{@code item_tier} PDC then {@link WeaponStyleService#refresh} (which composes their attributes
 * + lore), then {@link TomeService#tryApply} (which validates style/category compatibility). Boss-unique weapons are
 * minted straight from the registry. No player-hand manipulation, no reflection.
 */
public final class WeaponForge {

    /** Every Tome id (the ability roster). Family/ability are derived live from each tome's {@code ability_id}. */
    public static final List<String> TOMES = List.of(
            "tome_sunder", "tome_cleave", "tome_groundslam", "tome_piercing_line", "tome_fan_of_knives",
            "tome_iaijutsu", "tome_shadowstep", "tome_gravekeeper", "tome_bladerush", "tome_volley",
            "tome_piercing", "tome_venom", "tome_broodmother", "tome_scatterbolt", "tome_siege_bolt",
            "tome_skewer", "tome_tidal_surge", "tome_bulwark", "tome_shield_bash", "tome_impaler",
            "tome_whirl_glaive", "tome_spearfall", "tome_armorshred", "tome_whirlwind", "tome_taunt", "tome_warlord",
            "tome_seismic",
            // ---- R8 roster expansion ----
            "tome_executioner", "tome_reaving_charge", "tome_warcry",          // AXE
            "tome_spear_wall", "tome_pinning_thrust", "tome_spear_flurry",     // SPEAR
            "tome_crashing_leap", "tome_pulverize", "tome_guardian_smash",     // MACE
            "tome_toxic_quarrel", "tome_tanglebolt", "tome_culling_bolt",      // CROSSBOW
            "tome_harpoon", "tome_maelstrom", "tome_tidal_dash",               // TRIDENT
            "tome_shield_charge", "tome_shield_slam", "tome_last_stand",       // SHIELD
            "tome_windrush");                                                  // BOW

    /** Standalone boss-unique weapons (given directly, not applied to a base). */
    public static final List<String> BOSS_UNIQUES = List.of(
            "bossunique_gravekeeper", "bossunique_broodmother", "bossunique_emberwarden", "bossunique_summoning_ring");

    private final ItemKeys keys;
    private final WeaponStyleService styleService;
    private final TomeService tomeService;
    private final AbilityRegistry abilities;
    private final CustomItemRegistry registry;

    public WeaponForge(ItemKeys keys, WeaponStyleService styleService, TomeService tomeService,
                       AbilityRegistry abilities, CustomItemRegistry registry) {
        this.keys = keys;
        this.styleService = styleService;
        this.tomeService = tomeService;
        this.abilities = abilities;
        this.registry = registry;
    }

    /** The best vanilla base item for a family (Netherite where a tier ladder exists). */
    public Material baseMaterial(VanillaWeaponCategory cat) {
        return switch (cat) {
            case SWORD -> Material.NETHERITE_SWORD;
            case AXE -> Material.NETHERITE_AXE;
            case SPEAR -> matchOr("NETHERITE_SPEAR", Material.TRIDENT);
            case BOW -> Material.BOW;
            case CROSSBOW -> Material.CROSSBOW;
            case TRIDENT -> Material.TRIDENT;
            case MACE -> matchOr("MACE", Material.IRON_SWORD);
            case SHIELD -> Material.SHIELD;
        };
    }

    private static Material matchOr(String name, Material fallback) {
        try {
            return Material.valueOf(name);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    /** The Weapon Styles available for a family (SWORD/BOW only; empty otherwise). */
    public List<WeaponStyle> stylesFor(VanillaWeaponCategory cat) {
        List<WeaponStyle> out = new ArrayList<>();
        for (WeaponStyle s : WeaponStyle.values()) {
            if (s.baseCategory() == cat && !s.isStandard()) out.add(s);
        }
        return out;
    }

    /** The Ability a Tome grants (read live from the minted tome's {@code ability_id}), or null. */
    public Ability abilityOf(String tomeId) {
        ItemStack t = registry.create(tomeId);
        if (t == null) return null;
        String aid = registry.factory().abilityId(t);
        return aid == null ? null : abilities.get(aid);
    }

    /** The families a Tome may attach to (its ability's categories), or empty. */
    public List<VanillaWeaponCategory> familiesOf(String tomeId) {
        Ability a = abilityOf(tomeId);
        return a == null ? List.of() : new ArrayList<>(a.categories());
    }

    /** Tomes compatible with {@code cat}. */
    public List<String> tomesFor(VanillaWeaponCategory cat) {
        List<String> out = new ArrayList<>();
        for (String t : TOMES) if (familiesOf(t).contains(cat)) out.add(t);
        return out;
    }

    /**
     * Build a composed weapon with a single Tome. {@code style}/{@code tier} may be null (or standard/Netherite = no
     * change); {@code tomeId} may be null. Returns null if the combination is invalid (e.g. a style-restricted Tome on
     * the wrong style) so the caller can skip it. Delegates to the two-slot overload.
     */
    public ItemStack build(VanillaWeaponCategory cat, WeaponStyle style, String tomeId, WeaponTier tier) {
        return build(cat, style, tomeId, null, tier);
    }

    /**
     * Build a composed weapon with up to TWO Tomes (R8 two-slot). Applies {@code tomeId} then {@code tomeId2} in
     * sequence through the real {@link TomeService#tryApply} (auto first-empty slot), refreshing lore/attributes after
     * each, so a test weapon is byte-identical to one built at an Anvil. Either tome may be null. Returns null on ANY
     * invalid combo (style-restricted tome on the wrong style, wrong family, a duplicate ability, or two tomes that
     * share the same activation trigger — the last is why a valid pair must use two different triggers).
     */
    public ItemStack build(VanillaWeaponCategory cat, WeaponStyle style, String tomeId, String tomeId2, WeaponTier tier) {
        // A non-standard style whose family doesn't match this weapon is an invalid combo — return null so the
        // caller reports it, rather than silently producing a plain weapon and claiming success.
        if (style != null && !style.isStandard() && style.baseCategory() != cat) return null;
        ItemStack base = new ItemStack(baseMaterial(cat));
        ItemMeta meta = base.getItemMeta();
        if (meta == null) return null;
        if (style != null && !style.isStandard()) {
            meta.getPersistentDataContainer().set(keys.weaponStyle, PersistentDataType.STRING, style.id());
        }
        if (tier != null && tier != WeaponTier.NETHERITE) {
            meta.getPersistentDataContainer().set(keys.itemTier, PersistentDataType.STRING, tier.id());
        }
        base.setItemMeta(meta);
        styleService.refresh(base); // composes style + tier attributes + identity lore

        base = applyTome(base, tomeId);
        if (base == null) return null;              // invalid first-slot combo — skip cleanly
        if (tomeId2 != null) {
            base = applyTome(base, tomeId2);
            if (base == null) return null;          // invalid second-slot combo (dup id / shared trigger / wrong family)
        }
        return base;
    }

    /** Apply one Tome into the first empty slot via the real service, refreshing attributes; null when the combo is invalid. */
    private ItemStack applyTome(ItemStack base, String tomeId) {
        if (tomeId == null) return base;
        TomeService.ApplyOutcome out = tomeService.tryApply(base, tomeId);
        if (!out.ok() || out.result() == null) return null;
        ItemStack result = out.result();
        styleService.refresh(result); // keep attributes consistent after the tome re-render
        return result;
    }

    /** A boss-unique weapon straight from the registry (already carries its baked ability), or null. */
    public ItemStack bossUnique(String id) {
        return registry.create(id);
    }
}
