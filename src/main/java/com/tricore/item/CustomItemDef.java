package com.tricore.item;

import org.bukkit.Material;

/**
 * The static, data-driven definition of a custom item (canon ids live in {@code docs/dungeons/canon/items.md}).
 * A def is pure data; {@link CustomItemFactory} turns it into an {@link org.bukkit.inventory.ItemStack} and
 * {@link CustomItemRegistry} resolves it by {@link #id()} for loot, {@code /give}, and recipes.
 *
 * <p><b>Redesign (2026-09-19):</b> the {@code rarity} field is <b>removed</b> — there is no rarity system. Name
 * colour is thematic (derived from the id family by {@link ItemColors}); glint is opt-in (no rarity default). A new
 * optional {@code abilityId} identifies items that carry/grant an ability — Tomes (id {@code tome_*}) and, later,
 * boss-unique weapons — which the RPG dispatcher routes on.
 *
 * <p>Nullable/optional fields: {@code model} (item-model key, applied only when the pack is enabled),
 * {@code customModelData} (legacy CMD fallback), {@code weaponArchetype} (genuine custom weapons/casters),
 * {@code itemClass} (owning class), {@code glint} (opt-in override), {@code presentation} (the structured
 * {@link ItemPresentation} the {@link LoreRenderer} renders lore from), and {@code abilityId} (the ability a Tome
 * grants / a caster has). All values are INITIAL PLAYTEST VALUES / config-editable; the ids/structure are stable.
 */
public record CustomItemDef(
        String id,
        Material material,
        String nameMini,
        String model,
        Integer customModelData,
        String weaponArchetype,
        String itemClass,
        Boolean glint,
        ItemPresentation presentation,
        String abilityId,
        String weaponStyleId
) {
    /**
     * Back-compat constructor without a weapon style (R8) — the common case for every non-boss-unique item. Delegates
     * to the canonical constructor with {@code weaponStyleId = null}, so all existing 10-arg {@code new CustomItemDef}
     * call sites keep compiling unchanged.
     */
    public CustomItemDef(String id, Material material, String nameMini, String model, Integer customModelData,
                         String weaponArchetype, String itemClass, Boolean glint, ItemPresentation presentation,
                         String abilityId) {
        this(id, material, nameMini, model, customModelData, weaponArchetype, itemClass, glint, presentation,
                abilityId, null);
    }
    /** Whether a built stack should carry an enchant glint (def opt-in; no rarity default post-redesign). */
    public boolean glints() {
        return glint != null && glint;
    }

    /**
     * Whether this def's {@link #abilityId()} is a Boss Unique's <b>inherent baked mechanic</b> (R8). A baked
     * ability is stamped on {@code baked_ability_id} (not {@code ability_id}) so it never occupies one of the two
     * Tome slots and can never be stripped by {@code /tome remove} / an Unbinding Catalyst. Convention: any
     * {@code bossunique_*} id that carries an ability. (Physical {@code tome_*} books are NOT baked.)
     */
    public boolean baked() {
        return abilityId != null && id != null && id.startsWith("bossunique_");
    }

    /** Minimal def: a plain thematically-coloured item with no model/archetype/class/presentation/ability. */
    public static CustomItemDef simple(String id, Material material, String nameMini) {
        return new CustomItemDef(id, material, nameMini, null, null, null, null, null, null, null);
    }
}
