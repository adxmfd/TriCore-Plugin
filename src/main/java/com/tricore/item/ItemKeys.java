package com.tricore.item;

import org.bukkit.NamespacedKey;
import org.bukkit.plugin.Plugin;

/**
 * Central holder of the {@link org.bukkit.persistence.PersistentDataContainer} keys used by the custom-item
 * framework. PDC is the authoritative identity for every custom item/entity in the Dungeons + RPG system
 * ({@code dungeons-design.md} principle #3): items are recognised by these keys, <b>never</b> by display name,
 * lore, or resource-pack model.
 *
 * <p><b>Redesign (2026-09-19):</b> the old {@code item_rarity} key is <b>removed</b> (there is no rarity system).
 * New keys support the tome / tier model: {@code tome_id} + {@code ability_id} (a Tome grafts one ability onto an
 * item — the dispatcher routes on {@code ability_id}, which may sit on a plain vanilla item), {@code item_tier}
 * (Forged/Tempered/Masterwork post-Netherite tier, arriving in R3), and {@code bound_owner} (soulbind + summoned
 * guards). See {@code REDESIGN-AUTHORITY.md} §3.
 *
 * <p>All keys are namespaced under the plugin, i.e. {@code tricore:<key>}.
 */
public final class ItemKeys {

    private final Plugin plugin;

    /** STRING — the registry id of a custom item (e.g. {@code "mat_soul_fragment"}, {@code "tome_cleave"}). */
    public final NamespacedKey itemId;
    /** STRING — the weapon archetype id (genuine custom weapons/casters only), for caster/boss-unique dispatch. */
    public final NamespacedKey weaponArchetype;
    /** STRING — the class this gear belongs to ({@code warrior/archer/tank/healer/mage}). */
    public final NamespacedKey itemClass;
    /** STRING — the Tome applied to an item (the tome's own id, e.g. {@code "tome_cleave"}); identifies a tome'd item.
     *  This is <b>Tome Slot I</b>. See {@link com.tricore.rpg.tome.TomeSlot}. */
    public final NamespacedKey tomeId;
    /** STRING — the ability granted by Tome Slot I (e.g. {@code "cleave"}); a dispatcher routes on this per trigger. */
    public final NamespacedKey abilityId;
    /** STRING — the Tome applied to <b>Tome Slot II</b> (R8 two-slot model); absent = Slot II empty. */
    public final NamespacedKey tomeId2;
    /** STRING — the ability granted by Tome Slot II (R8). Independent cooldown/state from Slot I. */
    public final NamespacedKey abilityId2;
    /** STRING — a Boss Unique's <b>inherent baked ability</b> (R8). Distinct from the two tome slots so it can never be
     *  stripped by {@code /tome remove} / an Unbinding Catalyst and never blocks applying a Tome. */
    public final NamespacedKey bakedAbilityId;
    /** STRING — the post-Netherite tier ({@code netherite/forged/tempered/masterwork}); absent = plain/vanilla. */
    public final NamespacedKey itemTier;
    /** STRING — the Weapon Style applied to a weapon (e.g. {@code "greatsword"}, {@code "shortbow"}); REDESIGN §R2.6.
     *  Changes how the weapon fights + which model it shows + which Tomes it accepts. Behavioural/visual only — never
     *  a stat package. Absent = plain vanilla behaviour. Survives rename/repair/enchant/tier/tome and restart. */
    public final NamespacedKey weaponStyle;
    /** STRING — the owner UUID an item/entity is bound to (soulbind, summoned guards). */
    public final NamespacedKey boundOwner;
    /** STRING — the dungeon-instance id an entity/item belongs to (for reconcile + cleanup). */
    public final NamespacedKey instance;
    /** BYTE (0/1) — item may not leave a dungeon (the no-smuggle check on exit teleport). */
    public final NamespacedKey dungeonBound;
    /** STRING — the Armor Rune socketed into an armour piece (R8): the rune id (e.g. {@code "rune_bloodpact"}), or absent. */
    public final NamespacedKey socketRune;
    /** STRING — Armor Stone Slot I on an armour piece (R8): the stone id (e.g. {@code "stone_vitality"}), or absent. */
    public final NamespacedKey socketStone1;
    /** STRING — Armor Stone Slot II on an armour piece (R8), or absent. */
    public final NamespacedKey socketStone2;

    public ItemKeys(Plugin plugin) {
        this.plugin = plugin;
        this.itemId = new NamespacedKey(plugin, "item_id");
        this.weaponArchetype = new NamespacedKey(plugin, "weapon_archetype");
        this.itemClass = new NamespacedKey(plugin, "item_class");
        this.tomeId = new NamespacedKey(plugin, "tome_id");
        this.abilityId = new NamespacedKey(plugin, "ability_id");
        this.tomeId2 = new NamespacedKey(plugin, "tome_id_2");
        this.abilityId2 = new NamespacedKey(plugin, "ability_id_2");
        this.bakedAbilityId = new NamespacedKey(plugin, "baked_ability_id");
        this.itemTier = new NamespacedKey(plugin, "item_tier");
        this.weaponStyle = new NamespacedKey(plugin, "weapon_style");
        this.boundOwner = new NamespacedKey(plugin, "bound_owner");
        this.instance = new NamespacedKey(plugin, "dungeon_instance");
        this.dungeonBound = new NamespacedKey(plugin, "dungeon_bound");
        this.socketRune = new NamespacedKey(plugin, "socket_rune");
        this.socketStone1 = new NamespacedKey(plugin, "socket_stone_1");
        this.socketStone2 = new NamespacedKey(plugin, "socket_stone_2");
    }

    /**
     * A per-item data key namespaced as {@code tricore:item_<suffix>}, for archetype-/def-specific data that
     * doesn't warrant a dedicated field (e.g. a weapon's stored charge, a key's target dungeon).
     */
    public NamespacedKey data(String suffix) {
        return new NamespacedKey(plugin, "item_" + suffix);
    }

    /**
     * The <b>enhanced-enchant legitimacy marker</b> for one enchant (REDESIGN §R4 / {@code canon/enchantments.md}
     * §6/§9): {@code tricore:enhanced_<enchantKey>} → the INTEGER above-vanilla level TriCore applied (e.g.
     * {@code tricore:enhanced_sharpness = 7}). Stamped only when an item legitimately holds an above-vanilla level;
     * it travels with the item so any tool can re-verify legitimacy and the refresh pipeline can restore a level a
     * vanilla anvil would otherwise clamp. {@code enchantKey} is the registry key value ({@code "sharpness"}).
     */
    public NamespacedKey enhancedMarker(String enchantKey) {
        return new NamespacedKey(plugin, "enhanced_" + enchantKey.toLowerCase(java.util.Locale.ROOT));
    }
}
