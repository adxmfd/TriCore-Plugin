package com.tricore.rpg.tome;

import com.tricore.item.CustomItemFactory;
import com.tricore.item.ItemKeys;
import com.tricore.rpg.style.WeaponStyleService;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.Locale;

/**
 * Applies a post-Netherite <b>tier upgrade</b> (Forged → Tempered → Masterwork) to a weapon at the <b>Smithing Table</b>
 * (REDESIGN §R3 / {@code canon/tiers.md}). The Smithing Table owns material/tier progression; the anvil owns Tomes +
 * enchants. A tier upgrade is <b>not</b> a new item — it is the same weapon with {@code item_tier} bumped and its
 * Style × Tier attributes + lore recalculated ({@link WeaponStyleService#refresh}) — so a Masterwork Netherite Dagger
 * is the same Dagger you carried at Netherite, grown, never replaced.
 *
 * <p><b>Meta-preserving + scale-safe:</b> the result is {@code base.clone()} (name, enchants incl. enhanced levels,
 * durability, repair cost, trim, components, ALL TriCore PDC — {@code weapon_style}/{@code tome_id}/{@code ability_id}/
 * {@code bound_owner}/… — preserved verbatim); only {@code item_tier} is stamped, then {@code refresh()} re-derives the
 * attributes from the new tier × the current material × the Style (never a baked number). <b>Sequential:</b> a tier can
 * only be applied to a weapon at the immediately-preceding tier (Netherite→Forged→Tempered→Masterwork; no skips). This
 * mirrors {@link TomeService#tryApply} (validate + clone, never mutate the input) so the Smithing preview and the taken
 * item can never differ.
 */
public final class SmithingTierService {

    /** Outcome of a preview/upgrade: validity, a player-facing message, and the produced item (a CLONE) when ok. */
    public record UpgradeOutcome(boolean ok, String message, ItemStack result) {}

    private final ItemKeys keys;
    private final CustomItemFactory factory;
    private final WeaponStyleService styles;

    public SmithingTierService(ItemKeys keys, CustomItemFactory factory, WeaponStyleService styles) {
        this.keys = keys;
        this.factory = factory;
        this.styles = styles;
    }

    /** The tier a template item upgrades TO, or null if {@code template} is not a TriCore tier template. */
    public static WeaponTier targetTierOf(String templateId) {
        if (templateId == null) return null;
        return switch (templateId) {
            case "template_forging" -> WeaponTier.FORGED;
            case "template_tempering" -> WeaponTier.TEMPERED;
            case "template_masterwork" -> WeaponTier.MASTERWORK;
            default -> null;
        };
    }

    /** The dungeon material id that a tier upgrade consumes in the mineral slot (canon/tiers.md §2). */
    public static String mineralFor(WeaponTier target) {
        return switch (target) {
            case FORGED -> "mat_infernal_steel";
            case TEMPERED -> "mat_hollow_essence";
            case MASTERWORK -> "mat_astral_crystal";
            case NETHERITE -> null; // the Diamond→Netherite step is pure vanilla smithing
        };
    }

    /** The tier a weapon must currently be for {@code target} to apply (target's immediate predecessor). */
    public static WeaponTier predecessorOf(WeaponTier target) {
        for (WeaponTier t : WeaponTier.values()) {
            if (t.next() == target) return t;
        }
        return null;
    }

    /**
     * True if {@code materialName} must be brought up to <b>Netherite (via vanilla smithing)</b> before the first custom
     * tier (Forged) may apply — i.e. a material-ladder weapon (sword/axe/spear) that is not yet Netherite. Fixes the R3
     * review gap: a Diamond (or Wooden) weapon carries no {@code item_tier} PDC and so reads as the Netherite baseline,
     * which would otherwise let it skip the canon-required Diamond→Netherite step straight to Forged. Single-material
     * weapons (Mace/Trident/Bow/Crossbow/Shield) have no material ladder, so they are Forge-eligible directly.
     */
    public static boolean needsNetheriteFirst(String materialName, WeaponTier target) {
        if (target != WeaponTier.FORGED || materialName == null) return false;
        boolean tieredMaterial = materialName.endsWith("_SWORD")
                || materialName.endsWith("_AXE") || materialName.endsWith("_SPEAR")
                // Armor has the same material ladder (leather/chain/iron/gold/diamond → netherite) — R4 (Protection V).
                || materialName.endsWith("_HELMET") || materialName.endsWith("_CHESTPLATE")
                || materialName.endsWith("_LEGGINGS") || materialName.endsWith("_BOOTS");
        return tieredMaterial && !materialName.startsWith("NETHERITE_");
    }

    /**
     * True if {@code mat} may be tier-upgraded at all: a combat weapon ({@link VanillaWeaponCategory}) <b>or</b> an
     * armor piece (helmet/chestplate/leggings/boots) — R4 lets armor climb the tiers so it can reach Masterwork and
     * accept Protection V ({@code enchantments.md}). Tools/other items are out of scope.
     */
    public static boolean isTierUpgradeable(Material mat) {
        if (mat == null) return false;
        if (VanillaWeaponCategory.of(mat) != null) return true;
        String n = mat.name();
        return n.endsWith("_HELMET") || n.endsWith("_CHESTPLATE") || n.endsWith("_LEGGINGS") || n.endsWith("_BOOTS");
    }

    /** True if {@code template} is one of the three TriCore tier templates (used to decide whether we own the smithing). */
    public boolean isTierTemplate(ItemStack template) {
        return targetTierOf(factory.itemId(template)) != null;
    }

    /**
     * Validate + build the tier upgrade for {@code base} using {@code template} + {@code mineral}, <b>without mutating
     * base</b>. Returns {@code ok=false} + a reason for any invalid combination (not a template, wrong/absent mineral,
     * non-weapon base, or a non-sequential tier), so the Smithing listener shows no output. On success the result is a
     * fully-preserved clone with {@code item_tier} stamped and Style × Tier attributes/lore refreshed.
     */
    public UpgradeOutcome tryUpgrade(ItemStack base, ItemStack template, ItemStack mineral) {
        // TEMPLATE IDENTITY GATE (PDC, not appearance): the tier templates now share the plain vanilla Netherite Upgrade
        // Smithing Template look, so we match on item_id — a real vanilla template carries none and yields null here.
        WeaponTier target = targetTierOf(factory.itemId(template));
        if (target == null) return fail("Place a tier template (Forging / Tempering / Masterwork).");
        if (base == null || base.getType().isAir()) return fail("Place the item you want to upgrade.");
        if (!isTierUpgradeable(base.getType())) {
            return fail("Only weapons and armor can be tier-upgraded.");
        }
        // R8: Boss Uniques ARE now tier-upgradeable (owner request). Their inherent baked mechanic, flavor and BOSS
        // UNIQUE brand survive the tier rebuild because refresh() renders them through renderBossUniqueIdentity (which
        // preserves the baked signature + flavor + brand and now shows the tier). The non-weapon Summoning Ring is still
        // excluded automatically by isTierUpgradeable (a NAUTILUS_SHELL is neither weapon nor armor).
        WeaponTier current = WeaponTier.fromPdc(
                base.getItemMeta() == null ? null
                        : base.getItemMeta().getPersistentDataContainer().get(keys.itemTier, PersistentDataType.STRING));
        if (current.next() != target) {
            WeaponTier need = predecessorOf(target);
            return fail(cap(target.displayName()) + " can only be forged from a "
                    + (need == null ? "lower-tier" : need.displayName()) + " weapon — this one is "
                    + current.displayName() + ".");
        }
        if (needsNetheriteFirst(base.getType().name(), target)) {
            return fail("Upgrade this item to Netherite (vanilla smithing) before it can be Forged.");
        }
        // MINERAL IDENTITY GATE (PDC, not appearance): the tier materials now share plain vanilla looks (Netherite Scrap
        // / Echo Shard / Amethyst Shard), so we match on item_id — a plain vanilla scrap/shard has none and is rejected.
        // tryUpgrade runs in BOTH the smithing PREVIEW (PrepareSmithingEvent) and the atomic TAKE (InventoryClickEvent),
        // so a look-alike can never produce a result nor be consumed by an upgrade.
        String needMineral = mineralFor(target);
        if (needMineral == null || !needMineral.equals(factory.itemId(mineral))) {
            return fail("The " + target.displayName() + " upgrade needs " + prettyMaterial(needMineral)
                    + " in the addition slot.");
        }

        ItemStack result = base.clone(); // preserve the ACTUAL weapon — name/enchants/durability/PDC/style/tome
        ItemMeta meta = result.getItemMeta();
        if (meta == null) return fail("That item can't be tier-upgraded.");
        meta.getPersistentDataContainer().set(keys.itemTier, PersistentDataType.STRING, target.id());
        result.setItemMeta(meta);
        styles.refresh(result); // recompute Style × Tier attributes + rebuild the identity lore (new tier footer)
        return new UpgradeOutcome(true, "Upgraded to " + target.displayName() + ".", result);
    }

    private static UpgradeOutcome fail(String message) {
        return new UpgradeOutcome(false, message, null);
    }

    private static String cap(String s) {
        return s == null || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String prettyMaterial(String id) {
        if (id == null) return "the correct material";
        return switch (id) {
            case "mat_infernal_steel" -> "Infernal Steel";
            case "mat_hollow_essence" -> "Hollow Essence";
            case "mat_astral_crystal" -> "Astral Crystal";
            default -> id.replace('_', ' ').toLowerCase(Locale.ROOT);
        };
    }
}
