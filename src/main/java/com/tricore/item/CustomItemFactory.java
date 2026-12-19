package com.tricore.item;

import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * The single builder that turns a {@link CustomItemDef} into an {@link ItemStack} and identifies stacks by
 * PDC — the one place custom items are minted, so every module gets identical rendering and identity.
 *
 * <p><b>Redesign (2026-09-19):</b> no rarity. The display name is coloured <b>thematically</b> by
 * {@link ItemColors} (by id family), lore is rendered by {@link LoreRenderer} from the def's presentation, and the
 * glint is opt-in. PDC identity now includes {@code ability_id}/{@code tome_id} for tome items so the RPG
 * dispatcher can route on them.
 *
 * <p>Identity is authoritative and pack-independent: an item is recognised by {@link ItemKeys#itemId} even with
 * the resource pack absent. Its custom model is applied whenever the def declares one (R8 rule — an asset-less item
 * declares a {@code null} model and renders as its vanilla base); the pack-validation test guarantees every non-null
 * model resolves to a real pack asset, so a forced missing-model can never ship.
 */
public final class CustomItemFactory {

    private final MiniMessage mm = MiniMessage.miniMessage();
    private final LoreRenderer loreRenderer = new LoreRenderer();
    private final ItemKeys keys;
    /** Retained for wiring back-compat; no longer gates model assignment (R8 rule below). */
    private volatile boolean useItemModels;
    /** R8 mint hook: applies styled attributes + managed lore to a freshly-minted styled item (e.g. a Boss Unique). */
    private volatile java.util.function.UnaryOperator<ItemStack> styledMintRefresh;

    public CustomItemFactory(ItemKeys keys) {
        this.keys = keys;
    }

    /**
     * Register the styled-mint refresh hook (R8): after a def that declares a {@code weaponStyleId} is minted, this
     * applies its styled attribute modifiers + managed identity lore in one pass (normally {@code WeaponStyleService::refresh}).
     * Only invoked for defs with a non-null {@code weaponStyleId} (Boss Uniques) — Tome books and plain custom items
     * carry no style and are left exactly as rendered here, so their lore is never mangled.
     */
    public void setStyledMintRefresh(java.util.function.UnaryOperator<ItemStack> refresh) {
        this.styledMintRefresh = refresh;
    }

    /**
     * Retained no-op-ish setter (R8): custom models are now assigned whenever a def declares one — an asset-less item
     * declares a {@code null} model and renders as its vanilla base. The pack-validation test guarantees every
     * non-null model resolves to a real pack asset, so a forced missing-model can never ship.
     */
    public void setUseItemModels(boolean useItemModels) {
        this.useItemModels = useItemModels;
    }

    public ItemKeys keys() {
        return keys;
    }

    /** Build a fresh stack (quantity 1) for {@code def}, fully stamped with PDC identity. */
    public ItemStack create(CustomItemDef def) {
        return create(def, 1);
    }

    /** Build a fresh stack of {@code amount} for {@code def}. */
    public ItemStack create(CustomItemDef def, int amount) {
        ItemStack item = new ItemStack(def.material(), Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item; // AIR / metaless material — nothing to stamp

        // Name — thematically coloured (by id family), non-italic. No rarity colouring (redesign).
        meta.displayName(mm.deserialize(def.nameMini())
                .color(ItemColors.forId(def.id(), null))
                .decoration(TextDecoration.ITALIC, false));

        // Lore — rendered from the def's structured presentation (the ONE place item lore is produced).
        meta.lore(loreRenderer.render(def));

        // Glint — opt-in only (no rarity default).
        if (def.glints()) {
            meta.setEnchantmentGlintOverride(true);
        }

        // Custom model (R8 rule): a def is assigned its item_model iff it declares one. "Has a bespoke texture ->
        // show it; otherwise vanilla" — every asset-less item carries a null model (see CanonItems#vanillaMat) and
        // renders as its plain vanilla base. The pack-validation test enforces the invariant that every non-null model
        // resolves to a real asset in the built pack, so a forced missing-model (purple/black) can never ship.
        // require-resource-pack is on, so a pack-absent client never occurs on this server.
        if (def.model() != null && !def.model().isBlank()) {
            NamespacedKey modelKey = NamespacedKey.fromString(def.model());
            if (modelKey != null) meta.setItemModel(modelKey);
        }
        if (def.customModelData() != null) {
            meta.setCustomModelData(def.customModelData());
        }

        // PDC identity — authoritative, pack-independent. (No item_rarity — redesign.)
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(keys.itemId, PersistentDataType.STRING, def.id());
        if (def.weaponArchetype() != null) {
            pdc.set(keys.weaponArchetype, PersistentDataType.STRING, def.weaponArchetype());
        }
        if (def.itemClass() != null) {
            pdc.set(keys.itemClass, PersistentDataType.STRING, def.itemClass());
        }
        if (def.abilityId() != null) {
            if (def.baked()) {
                // A Boss Unique's inherent mechanic — its own key, never a tome slot, never strippable (R8).
                pdc.set(keys.bakedAbilityId, PersistentDataType.STRING, def.abilityId());
            } else {
                // A physical Tome book (or caster) carries its ability on the Slot-I identity keys.
                pdc.set(keys.abilityId, PersistentDataType.STRING, def.abilityId());
                if (def.id().startsWith("tome_")) {
                    pdc.set(keys.tomeId, PersistentDataType.STRING, def.id());
                }
            }
        }
        // A def-declared Weapon Style (R8: Boss Uniques carry their own dedicated style) — stamped at mint so the
        // style attribute/lore pipeline recognises it. (Ordinary weapons get their style via /wstyle or smithing.)
        if (def.weaponStyleId() != null) {
            pdc.set(keys.weaponStyle, PersistentDataType.STRING, def.weaponStyleId());
        }

        item.setItemMeta(meta);

        // R8: a def that declares its own Weapon Style (a Boss Unique) gets its styled attribute modifiers + managed
        // identity lore applied at mint, so it's "actually special" the moment it's created — not only after the first
        // refresh. Gated on weaponStyleId so a Tome book (no style) keeps the presentation lore rendered above.
        if (def.weaponStyleId() != null && styledMintRefresh != null) {
            ItemStack refreshed = styledMintRefresh.apply(item);
            if (refreshed != null) item = refreshed;
        }
        return item;
    }

    // ------------------------------------------------------------------ identity read-back

    /** @return the custom-item registry id carried by {@code stack}, or null if it is not a custom item. */
    public String itemId(ItemStack stack) {
        return read(stack, keys.itemId);
    }

    /** @return the ability id the item grants/dispatches ({@code ability_id} PDC), or null. */
    public String abilityId(ItemStack stack) {
        return read(stack, keys.abilityId);
    }

    /** @return the tome id applied to the item ({@code tome_id} PDC, Tome Slot I), or null. */
    public String tomeId(ItemStack stack) {
        return read(stack, keys.tomeId);
    }

    /** @return the Tome Slot II tome id ({@code tome_id_2} PDC), or null (R8). */
    public String tomeId2(ItemStack stack) {
        return read(stack, keys.tomeId2);
    }

    /** @return the ability granted by Tome Slot II ({@code ability_id_2} PDC), or null (R8). */
    public String abilityId2(ItemStack stack) {
        return read(stack, keys.abilityId2);
    }

    /**
     * @return a Boss Unique's inherent baked ability ({@code baked_ability_id} PDC), or null. Back-compat fallback:
     * a pre-R8 boss unique minted before the key split carries its ability on {@code ability_id} with a
     * {@code bossunique_*} item id — treated as baked here so it still dispatches and is never seen as a Tome.
     */
    public String bakedAbilityId(ItemStack stack) {
        String baked = read(stack, keys.bakedAbilityId);
        if (baked != null) return baked;
        String id = itemId(stack);
        if (id != null && id.startsWith("bossunique_")) return read(stack, keys.abilityId);
        return null;
    }

    /**
     * @return the ability ids to dispatch for {@code stack}, in priority order: inherent baked mechanic (if any),
     * then Tome Slot I, then Tome Slot II — de-duplicated. Slot I is skipped when it equals the baked value (a pre-R8
     * boss unique whose baked ability still sits on {@code ability_id}). Each dispatcher resolves these and fires the
     * one whose {@link com.tricore.rpg.ability.Ability.Trigger} + sneak state matches the event.
     */
    public java.util.List<String> dispatchAbilityIds(ItemStack stack) {
        java.util.List<String> out = new java.util.ArrayList<>(3);
        String baked = bakedAbilityId(stack);
        if (baked != null) out.add(baked);
        String s1 = read(stack, keys.abilityId);
        if (s1 != null && !s1.equals(baked)) out.add(s1);
        String s2 = read(stack, keys.abilityId2);
        if (s2 != null && !out.contains(s2)) out.add(s2);
        return out;
    }

    /** @return the post-Netherite tier ({@code item_tier} PDC), or null. */
    public String itemTier(ItemStack stack) {
        return read(stack, keys.itemTier);
    }

    /** @return the weapon archetype id on {@code stack}, or null. */
    public String weaponArchetype(ItemStack stack) {
        return read(stack, keys.weaponArchetype);
    }

    /** @return the class id on {@code stack}, or null. */
    public String itemClass(ItemStack stack) {
        return read(stack, keys.itemClass);
    }

    /** True if {@code stack} is the custom item with registry id {@code id} (by PDC, not by name/model). */
    public boolean matches(ItemStack stack, String id) {
        return id != null && id.equals(itemId(stack));
    }

    private String read(ItemStack stack, NamespacedKey key) {
        if (stack == null || stack.getType().isAir()) return null;
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) return null;
        return meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }
}
