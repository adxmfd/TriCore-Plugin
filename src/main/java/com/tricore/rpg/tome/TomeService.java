package com.tricore.rpg.tome;

import com.tricore.item.AbilityDescriptor;
import com.tricore.item.CustomItemDef;
import com.tricore.item.CustomItemFactory;
import com.tricore.item.CustomItemRegistry;
import com.tricore.item.ItemKeys;
import com.tricore.item.LoreRenderer;
import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityRegistry;
import com.tricore.rpg.style.WeaponStyle;
import com.tricore.rpg.style.WeaponStyleService;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Applies / removes a Tome's ability on an <b>existing</b> item (REDESIGN-AUTHORITY §4). It stamps the
 * {@code ability_id} (+ {@code tome_id}) PDC and appends a rendered ability section to the item's lore, preserving
 * the item's name, enchantments, durability, and all other metadata. Enforces <b>one Tome per item</b> and vanilla
 * category compatibility.
 *
 * <p><b>R2 scope:</b> this is the logic the R2 dev command drives ({@code /tome apply|remove}). The real
 * Smithing-Table application UX is R3 — this service is the seam both share, so R3 reuses it unchanged.
 */
public final class TomeService {

    /** The outcome of an apply/remove, with a player-facing message. */
    public record Result(boolean ok, String message) {}

    private final ItemKeys keys;
    private final AbilityRegistry abilities;
    private final CustomItemRegistry registry;
    private final WeaponStyleService styles;
    private final LoreRenderer lore = new LoreRenderer();

    public TomeService(ItemKeys keys, AbilityRegistry abilities, CustomItemRegistry registry, WeaponStyleService styles) {
        this.keys = keys;
        this.abilities = abilities;
        this.registry = registry;
        this.styles = styles;
    }

    /** The outcome of a preview/build: whether it's valid, a message, and the produced item (a CLONE) when ok. */
    public record ApplyOutcome(boolean ok, String message, ItemStack result) {}

    /**
     * The <b>pure compatibility decision</b> (unit-tested) for attaching {@code ability} into {@code targetSlot} of an
     * item of vanilla {@code cat} + Weapon {@code style} (R8 two-slot). {@code existing} are the abilities already on
     * the item that are NOT in the target slot (the other tome slot + any inherent baked mechanic). Returns
     * {@code null} when valid, or a player-facing reason. Rules: category + style compatibility; the target slot must
     * be free; no duplicate ability across slots (unless {@link Ability#stackable()}); and <b>no two abilities may
     * share the same activation trigger</b> (so dispatch stays deterministic). Single source of truth the
     * {@code /tome} command, the Anvil listener, and the smithing tier code all consult, so the rules never drift.
     */
    public static String compatibilityError(Ability ability, VanillaWeaponCategory cat, WeaponStyle style,
                                            List<Ability> existing, TomeSlot targetSlot, boolean slotOccupied) {
        if (cat == null || !ability.categories().contains(cat)) {
            return ability.displayName() + " can't attach to that item — it needs a " + categoriesText(ability) + ".";
        }
        if (style != null && !ability.supportsStyle(style)) {
            return ability.displayName() + " isn't compatible with the " + style.displayName() + " style.";
        }
        if (slotOccupied) {
            return "Tome Slot " + targetSlot.number() + " is already filled — remove that slot first (Unbinding Catalyst).";
        }
        if (existing != null) {
            for (Ability e : existing) {
                if (e == null) continue;
                if (e.id().equals(ability.id()) && !ability.stackable()) {
                    return "That weapon already carries " + ability.displayName() + " — it can't be applied twice.";
                }
                if (e.trigger() == ability.trigger()) {
                    return ability.displayName() + " and " + e.displayName() + " both activate the same way ("
                            + triggerText(ability.trigger()) + ") — a weapon can't hold two Tomes that share an activation.";
                }
            }
        }
        return null;
    }

    /** Human-readable activation phrase for a trigger (for collision messages). */
    private static String triggerText(Ability.Trigger t) {
        return switch (t) {
            case RIGHT_CLICK -> "right-click";
            case SNEAK_RIGHT_CLICK -> "sneak + right-click";
            case BOW_FULL_DRAW -> "full-draw shot";
            case MACE_SMASH -> "mace smash";
            case CROSSBOW_SHOOT -> "crossbow shot";
        };
    }

    /** The tome id of a physical Tome item ({@code tome_*}), or null if {@code stack} isn't a Tome. */
    public String tomeIdOf(ItemStack stack) {
        CustomItemFactory f = registry.factory();
        String t = f.tomeId(stack);
        if (t != null) return t;
        String id = f.itemId(stack);
        return (id != null && id.startsWith("tome_")) ? id : null;
    }

    /**
     * Validate + build the result of applying Tome {@code tomeId} to {@code base}, <b>without mutating base</b>: the
     * result is a {@code base.clone()} that preserves the item completely (name, enchants, enhanced enchants,
     * durability, repair cost, components, TriCore PDC, tier) and only adds the Tome PDC + Tome lore. Used by both
     * {@code /tome apply} (held item) and the Anvil listener (output preview + atomic take) — one code path, so the
     * preview and the applied item can never differ.
     */
    public ApplyOutcome tryApply(ItemStack base, String tomeId) {
        return tryApply(base, tomeId, null);
    }

    /**
     * Validate + build the result of applying Tome {@code tomeId} into {@code requested} slot (or the first empty slot
     * when {@code requested} is null) of {@code base}, without mutating base (R8 two-slot). The result is a
     * {@code base.clone()} that preserves the item completely and writes only the target slot's {@code tome_id[_2]} +
     * {@code ability_id[_2]} PDC and re-renders the managed lore. Both abilities remain independently usable with
     * independent cooldowns; the inherent baked mechanic of a Boss Unique is untouched (it lives on its own key).
     */
    public ApplyOutcome tryApply(ItemStack base, String tomeId, TomeSlot requested) {
        CustomItemDef def = registry.get(tomeId);
        if (def == null || tomeId == null || !tomeId.startsWith("tome_") || def.abilityId() == null) {
            return new ApplyOutcome(false, "Unknown tome: " + tomeId + ".", null);
        }
        Ability ability = abilities.get(def.abilityId());
        if (ability == null) {
            return new ApplyOutcome(false, "Tome " + tomeId + " has no ability handler (" + def.abilityId() + ").", null);
        }
        if (base == null || base.getType().isAir()) {
            return new ApplyOutcome(false, "Place the weapon you want to enchant.", null);
        }
        CustomItemFactory f = registry.factory();
        Map<TomeSlot, String> slotTomes = new EnumMap<>(TomeSlot.class);
        String t1 = f.tomeId(base);
        if (t1 != null) slotTomes.put(TomeSlot.I, t1);
        String t2 = f.tomeId2(base);
        if (t2 != null) slotTomes.put(TomeSlot.II, t2);

        TomeSlot target = requested;
        if (target == null) {
            target = !slotTomes.containsKey(TomeSlot.I) ? TomeSlot.I
                    : !slotTomes.containsKey(TomeSlot.II) ? TomeSlot.II : null;
            if (target == null) {
                return new ApplyOutcome(false, "Both Tome slots are full — remove one first (Unbinding Catalyst).", null);
            }
        }
        boolean slotOccupied = slotTomes.containsKey(target);

        // Abilities already present that are NOT in the target slot: the inherent baked mechanic + the other slot.
        List<Ability> existing = new ArrayList<>();
        String baked = f.bakedAbilityId(base);
        if (baked != null) {
            Ability ba = abilities.get(baked);
            if (ba != null) existing.add(ba);
        }
        for (Map.Entry<TomeSlot, String> e : slotTomes.entrySet()) {
            if (e.getKey() == target) continue;
            CustomItemDef od = registry.get(e.getValue());
            if (od != null && od.abilityId() != null) {
                Ability oa = abilities.get(od.abilityId());
                if (oa != null) existing.add(oa);
            }
        }

        VanillaWeaponCategory cat = VanillaWeaponCategory.of(base.getType());
        WeaponStyle style = styles.styleOf(base);
        String err = compatibilityError(ability, cat, style, existing, target, slotOccupied);
        if (err != null) return new ApplyOutcome(false, err, null);

        ItemStack result = base.clone();               // preserve the ACTUAL item — never mint a fresh one
        ItemMeta meta = result.getItemMeta();
        if (meta == null) return new ApplyOutcome(false, "That item can't hold a Tome.", null);
        // If this is a PRE-R8 Boss Unique, its inherent mechanic still sits on ability_id (= Tome Slot I): migrate it to
        // baked_ability_id FIRST so writing a Tome into Slot I can't clobber the trophy's baked mechanic (R8 HIGH fix).
        styles.migrateLegacyBossUnique(meta);
        meta.getPersistentDataContainer().set(target.abilityKey(keys), PersistentDataType.STRING, ability.id());
        meta.getPersistentDataContainer().set(target.tomeKey(keys), PersistentDataType.STRING, tomeId);
        rebuildLore(result, meta); // Style + both Tomes compose into one managed identity block (never two footers)
        result.setItemMeta(meta);
        return new ApplyOutcome(true,
                "Attached " + ability.displayName() + " to Tome Slot " + target.number() + " (" + tomeId + ").", result);
    }

    /** Attach the ability of Tome {@code tomeId} into the first empty slot of the player's held item ({@code /tome apply}). */
    public Result apply(Player player, String tomeId) {
        ItemStack held = player.getInventory().getItemInMainHand();
        ApplyOutcome o = tryApply(held, tomeId);
        if (!o.ok()) return new Result(false, o.message());
        player.getInventory().setItemInMainHand(o.result());
        return new Result(true, o.message() + " Name, enchants and durability are preserved.");
    }

    /**
     * Remove a Tome from the player's held item: the last-applied slot by default (R8). Never touches a Boss Unique's
     * inherent baked mechanic — that lives on {@code baked_ability_id}, not a tome slot, so it is never stripped.
     */
    public Result remove(Player player) {
        return removeSlot(player, null);
    }

    /** Remove the Tome in {@code slot} (or the last-applied slot when {@code slot} is null) from the held item. */
    public Result removeSlot(Player player, TomeSlot slot) {
        ItemStack held = player.getInventory().getItemInMainHand();
        if (held == null || held.getType().isAir()) {
            return new Result(false, "Hold the item in your main hand.");
        }
        CustomItemFactory f = registry.factory();
        String t1 = f.tomeId(held);
        String t2 = f.tomeId2(held);
        if (t1 == null && t2 == null) return new Result(false, "That item has no Tome to remove.");
        TomeSlot target = slot;
        if (target == null) target = (t2 != null) ? TomeSlot.II : TomeSlot.I; // default: remove the last-applied
        String removed = (target == TomeSlot.I) ? t1 : t2;
        if (removed == null) return new Result(false, "Tome Slot " + target.number() + " is empty.");

        ItemMeta meta = held.getItemMeta();
        if (meta == null) return new Result(false, "That item can't be modified.");
        meta.getPersistentDataContainer().remove(target.abilityKey(keys));
        meta.getPersistentDataContainer().remove(target.tomeKey(keys));
        rebuildLore(held, meta); // rebuild from remaining PDC (style + the other slot; baked mechanic untouched)
        held.setItemMeta(meta);
        return new Result(true, "Removed the Tome from Slot " + target.number() + " (" + removed + ") on your "
                + held.getType().name().toLowerCase(Locale.ROOT) + ".");
    }

    /**
     * Rebuild the TriCore-managed identity lore (Style + Tome + tier + the compact enchant block) from the item's
     * current PDC and its real enchantments — idempotently (the full lore is always replaced, never appended, so no
     * anvil/smithing/rename/repair/reload cycle accumulates duplicate lore). Mirrors
     * {@code WeaponStyleService#rebuildLore} exactly so the two seams never drift. On a TriCore-managed item the
     * vanilla per-enchant lines are hidden and re-rendered compactly (glint kept); a now-unmanaged item is cleared.
     */
    private void rebuildLore(ItemStack item, ItemMeta meta) {
        var pdc = meta.getPersistentDataContainer();
        WeaponStyle style = WeaponStyle.fromId(pdc.get(keys.weaponStyle, PersistentDataType.STRING));
        String tomeId = pdc.get(keys.tomeId, PersistentDataType.STRING);
        String tomeId2 = pdc.get(keys.tomeId2, PersistentDataType.STRING);
        String tierPdc = pdc.get(keys.itemTier, PersistentDataType.STRING);
        boolean baked = pdc.has(keys.bakedAbilityId, PersistentDataType.STRING);
        boolean managed = (style != null && !style.isStandard()) || tomeId != null || tomeId2 != null
                || tierPdc != null || baked;
        if (!managed) {
            revealVanilla(meta);
            return;
        }
        List<AbilityDescriptor> tomes = new ArrayList<>();
        AbilityDescriptor d1 = tomeId == null ? null : firstDescriptor(registry.get(tomeId));
        if (d1 != null) tomes.add(d1);
        AbilityDescriptor d2 = tomeId2 == null ? null : firstDescriptor(registry.get(tomeId2));
        if (d2 != null) tomes.add(d2);
        // Boss Unique: keep the baked signature ability line + flavor + BOSS UNIQUE brand even after a tome is applied (R8).
        CustomItemDef bdef = baked ? registry.get(pdc.get(keys.itemId, PersistentDataType.STRING)) : null;
        AbilityDescriptor bakedDesc = bdef != null ? firstDescriptor(bdef) : null;
        String bakedFlavor = (bakedDesc != null && bdef.presentation() != null) ? bdef.presentation().flavor() : null;
        List<Component> identity = bakedDesc != null
                ? lore.renderBossUniqueIdentity(style, bakedDesc, tomes, bakedFlavor, tierPdc, LoreRenderer.enchantLines(meta.getEnchants()))
                : lore.renderWeaponIdentity(style, LoreRenderer.tierWord(item.getType(), tierPdc), tomes,
                        LoreRenderer.enchantLines(meta.getEnchants()));
        if (identity.isEmpty()) {
            revealVanilla(meta);
            return;
        }
        meta.lore(identity);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        // Keep the glint under HIDE_ENCHANTS when enchanted; a Boss Unique keeps its glint even unenchanted (trophy
        // identity); otherwise reset to default (never a phantom glint).
        meta.setEnchantmentGlintOverride((baked || meta.hasEnchants()) ? Boolean.TRUE : null);
    }

    /** Revert a no-longer-managed item to plain vanilla presentation: clear our lore, un-hide enchants, drop glint override. */
    private static void revealVanilla(ItemMeta meta) {
        meta.lore(null);
        meta.removeItemFlags(ItemFlag.HIDE_ENCHANTS);
        meta.setEnchantmentGlintOverride(null);
    }

    private static AbilityDescriptor firstDescriptor(CustomItemDef def) {
        if (def != null && def.presentation() != null && def.presentation().abilities() != null
                && !def.presentation().abilities().isEmpty()) {
            return def.presentation().abilities().get(0);
        }
        return null;
    }

    private static String categoriesText(Ability a) {
        return a.categories().stream()
                .map(c -> c.name().toLowerCase(Locale.ROOT))
                .collect(Collectors.joining(" / "));
    }
}
