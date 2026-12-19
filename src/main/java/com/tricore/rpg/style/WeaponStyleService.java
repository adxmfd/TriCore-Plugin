package com.tricore.rpg.style;

import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.Multimap;
import com.tricore.item.AbilityDescriptor;
import com.tricore.item.CustomItemDef;
import com.tricore.item.CustomItemRegistry;
import com.tricore.item.ItemKeys;
import com.tricore.item.LoreRenderer;
import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityRegistry;
import com.tricore.rpg.enchant.EnhancedEnchantService;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Applies / removes / reads a {@link WeaponStyle} on the player's <b>existing</b> vanilla weapon (REDESIGN §R2.6 /
 * §R2.7). It writes only the {@code weapon_style} PDC key, a re-derived <b>attribute-modifier set</b> (attack
 * damage / attack speed / reach), and the TriCore-managed <b>identity lore</b> — the material, custom name,
 * enchantments (vanilla + R4 enhanced), durability, trim, other PDC (Tome/tier/bound), and all remaining metadata
 * are preserved untouched. Changing a style <b>never</b> destroys the weapon.
 *
 * <p><b>Scale-safe attributes (R2.7):</b> a Style is a set of fixed <em>multipliers on the weapon's vanilla base</em>,
 * not a baked number. On every apply the service reads the material's own default attack damage/speed
 * ({@link org.bukkit.Material#getDefaultAttributeModifiers}) and recomputes the styled values, so a Diamond and a
 * Netherite (or R3 Forged/Masterwork) Greatsword share the Greatsword identity while still respecting their
 * material/tier baseline: {@code base → style multiplier → enchants → final}. {@link #refresh} re-derives everything
 * from the PDC and is the hook R3 tier upgrades call so Style behaviour is recalculated, never left stale.
 *
 * <p>Attribute changes are <b>MAINHAND-scoped</b> and reach is clamped to the Watchdog ceiling (≤4.2 blocks, spine
 * §3.0), so a styled base swing stays legitimate vanilla combat (it works in PvP like any weapon-attribute
 * difference); the Tome's synthetic AoE/CC remains PvE-only through the sanctioned-ability window.
 */
public final class WeaponStyleService {

    /** The outcome of an apply/remove, with a player-facing message. */
    public record Result(boolean ok, String message) {}

    /** Vanilla player base values the item attribute modifiers add onto (used to convert displayed ↔ modifier). */
    public static final double PLAYER_BASE_ATTACK_DAMAGE = 1.0;
    public static final double PLAYER_BASE_ATTACK_SPEED = 4.0;
    /** Reach envelope: vanilla base 3.0, hard Watchdog ceiling 4.2 (spine §3.0), sane floor 2.0. */
    private static final double BASE_REACH = 3.0, MAX_REACH = 4.2, MIN_REACH = 2.0;

    private final JavaPlugin plugin;
    private final ItemKeys keys;
    private final AbilityRegistry abilities;
    private final CustomItemRegistry registry;
    private final NamespacedKey reachKey;
    private final LoreRenderer loreRenderer = new LoreRenderer();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    /** R8 Rune/Stone socket seam; null until {@code com.tricore.rpg.socket} registers it. */
    private volatile SocketBridge socketBridge;

    public WeaponStyleService(JavaPlugin plugin, ItemKeys keys, AbilityRegistry abilities, CustomItemRegistry registry) {
        this.plugin = plugin;
        this.keys = keys;
        this.abilities = abilities;
        this.registry = registry;
        this.reachKey = new NamespacedKey(plugin, "style_reach");
    }

    /** Register the R8 socket bridge so armor Stone/Rune contributions fold into the shared attribute + lore pipeline. */
    public void setSocketBridge(SocketBridge bridge) {
        this.socketBridge = bridge;
    }

    /**
     * The single "is this a TriCore-managed item?" predicate (R8) — shared by {@link #refresh}, the
     * {@code ManagedItemRefreshListener}, and the damage-indicator listener so a new managed key (Slot II, a socket)
     * can never be forgotten in one copy. Managed = a non-standard style OR any tome slot OR a tier OR any armor
     * socket OR an enhanced-enchant legitimacy marker.
     */
    public static boolean isManagedMeta(ItemMeta meta, ItemKeys keys) {
        if (meta == null) return false;
        var pdc = meta.getPersistentDataContainer();
        return pdc.has(keys.weaponStyle, PersistentDataType.STRING)
                || pdc.has(keys.tomeId, PersistentDataType.STRING)
                || pdc.has(keys.tomeId2, PersistentDataType.STRING)
                || pdc.has(keys.itemTier, PersistentDataType.STRING)
                || pdc.has(keys.socketRune, PersistentDataType.STRING)
                || pdc.has(keys.socketStone1, PersistentDataType.STRING)
                || pdc.has(keys.socketStone2, PersistentDataType.STRING)
                || pdc.has(keys.bakedAbilityId, PersistentDataType.STRING) // R8: a baked Boss Unique is managed
                || isBakedBossUniqueId(pdc, keys)                          // R8: incl. a PRE-R8 unique (ability_id on item_id)
                || EnhancedEnchantService.hasMarker(meta, keys);
    }

    /**
     * True if this item is a Boss Unique by registry id ({@code bossunique_*}) — used so a <b>pre-R8</b> unique (whose
     * inherent mechanic still sits on {@code ability_id}, with no {@code baked_ability_id} key yet) is recognised as a
     * TriCore-managed item and migrated on the next refresh, rather than being ignored and having its baked mechanic
     * silently clobbered by a Tome apply. Post-R8 uniques already match via {@code baked_ability_id}.
     */
    private static boolean isBakedBossUniqueId(org.bukkit.persistence.PersistentDataContainer pdc, ItemKeys keys) {
        String id = pdc.get(keys.itemId, PersistentDataType.STRING);
        return id != null && id.startsWith("bossunique_");
    }

    /**
     * Migrate a <b>pre-R8</b> Boss Unique in place to the R8 baked model (idempotent; safe no-op on anything else):
     * a legacy unique carried its inherent mechanic on {@code ability_id} (with a {@code bossunique_*} item id) and no
     * dedicated {@code weapon_style}. Under the two-slot spine that {@code ability_id} is Tome Slot I, so applying a
     * Tome would overwrite the unique's baked mechanic (the HIGH bug). This moves {@code ability_id → baked_ability_id}
     * (its own inviolable key), clears the stray {@code tome_id}, and stamps the def's dedicated style if absent — so
     * the trophy gets its intended combat identity and its Slot I frees up for a real Tome. Returns true if it changed
     * anything.
     */
    public boolean migrateLegacyBossUnique(ItemMeta meta) {
        if (meta == null) return false;
        var pdc = meta.getPersistentDataContainer();
        if (!isBakedBossUniqueId(pdc, keys)) return false;                       // not a Boss Unique
        if (pdc.has(keys.bakedAbilityId, PersistentDataType.STRING)) return false; // already R8 (post-split) → nothing to do
        String legacyAbility = pdc.get(keys.abilityId, PersistentDataType.STRING);
        if (legacyAbility == null) return false;                                 // nothing to migrate
        pdc.set(keys.bakedAbilityId, PersistentDataType.STRING, legacyAbility);
        pdc.remove(keys.abilityId);
        pdc.remove(keys.tomeId); // defensive — a bossunique_ id never carried tome_id, but never leave a stray slot
        if (!pdc.has(keys.weaponStyle, PersistentDataType.STRING)) {
            CustomItemDef def = registry.get(pdc.get(keys.itemId, PersistentDataType.STRING));
            if (def != null && def.weaponStyleId() != null) {
                pdc.set(keys.weaponStyle, PersistentDataType.STRING, def.weaponStyleId());
            }
        }
        return true;
    }

    /** @return the Weapon Style stamped on {@code item}, or null if it carries none (plain vanilla behaviour). */
    public WeaponStyle styleOf(ItemStack item) {
        if (item == null || item.getType().isAir()) return null;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return null;
        String id = meta.getPersistentDataContainer().get(keys.weaponStyle, PersistentDataType.STRING);
        return WeaponStyle.fromId(id);
    }

    /** Apply {@code style} to the player's held weapon, validating category compatibility. */
    public Result apply(Player player, WeaponStyle style) {
        if (style == null) return new Result(false, "Unknown weapon style (see /wstyle list).");
        ItemStack held = player.getInventory().getItemInMainHand();
        if (held == null || held.getType().isAir()) {
            return new Result(false, "Hold the weapon you want to style in your main hand.");
        }
        VanillaWeaponCategory cat = VanillaWeaponCategory.of(held.getType());
        if (cat == null || !style.appliesTo(cat)) {
            return new Result(false, style.displayName() + " can't be applied to a "
                    + held.getType().name().toLowerCase(Locale.ROOT) + " — it needs a "
                    + style.baseCategory().name().toLowerCase(Locale.ROOT) + ".");
        }
        ItemMeta meta = held.getItemMeta();
        if (meta == null) return new Result(false, "That item can't carry a Weapon Style.");

        // A Boss Unique has its own fixed, dedicated combat style baked in at mint — /wstyle must never overwrite it
        // (that would strip the trophy's identity and could clobber its baked mechanic). Non-destructive rejection.
        if (isBakedBossUniqueId(meta.getPersistentDataContainer(), keys)) {
            return new Result(false, "That's a Boss Unique — it has its own fixed combat style and can't be re-styled.");
        }

        // A standard style = "no specialization": clear the PDC, model, styled attributes + lore → plain vanilla.
        if (style.isStandard()) {
            meta.getPersistentDataContainer().remove(keys.weaponStyle);
            clearModel(meta);
            applyStyledAttributes(held, meta, null);
            rebuildLore(held, meta);
            held.setItemMeta(meta);
            return new Result(true, "Reset your " + held.getType().name().toLowerCase(Locale.ROOT)
                    + " to the standard style. Name, enchants and durability are preserved.");
        }

        // Don't strand an existing Tome: if the item already carries an ability, reject a style that ability can't
        // use (the mirror of TomeService's style check — so the two seams agree and the player is never left with a
        // dead Tome). Non-destructive either way; the weapon is untouched on rejection.
        for (NamespacedKey aKey : new NamespacedKey[]{keys.abilityId, keys.abilityId2}) {
            String abilityId = meta.getPersistentDataContainer().get(aKey, PersistentDataType.STRING);
            if (abilityId == null) continue;
            Ability ability = abilities.get(abilityId);
            if (ability != null && !ability.supportsStyle(style)) {
                return new Result(false, "Your " + held.getType().name().toLowerCase(Locale.ROOT) + " carries the "
                        + ability.displayName() + " Tome, which can't be used with the " + style.displayName()
                        + " style. Remove that Tome first (/tome remove) or choose a compatible style.");
            }
        }

        meta.getPersistentDataContainer().set(keys.weaponStyle, PersistentDataType.STRING, style.id());
        clearModel(meta); // Weapon Styles are visually VANILLA (custom models removed) — behaviour/attributes/lore only.
        applyStyledAttributes(held, meta, style);
        rebuildLore(held, meta);
        held.setItemMeta(meta);
        return new Result(true, "Set your " + held.getType().name().toLowerCase(Locale.ROOT) + " to the "
                + style.displayName() + " style. Name, enchants, durability and any Tome are preserved.");
    }

    /** Remove any Weapon Style from the player's held weapon, restoring plain vanilla attributes + appearance. */
    public Result remove(Player player) {
        ItemStack held = player.getInventory().getItemInMainHand();
        if (held == null || held.getType().isAir()) {
            return new Result(false, "Hold the weapon in your main hand.");
        }
        ItemMeta meta = held.getItemMeta();
        if (meta == null) return new Result(false, "That item can't be modified.");
        if (isBakedBossUniqueId(meta.getPersistentDataContainer(), keys)) {
            return new Result(false, "That's a Boss Unique — its dedicated combat style is part of the trophy and can't be removed.");
        }
        if (styleOf(held) == null) return new Result(false, "That weapon has no Weapon Style to remove.");
        meta.getPersistentDataContainer().remove(keys.weaponStyle);
        clearModel(meta);
        applyStyledAttributes(held, meta, null);
        rebuildLore(held, meta);
        held.setItemMeta(meta);
        return new Result(true, "Removed the Weapon Style from your "
                + held.getType().name().toLowerCase(Locale.ROOT) + " (back to standard).");
    }

    /**
     * Re-derive a styled weapon's attributes + identity lore in place from its current PDC + material — the hook R3
     * tier/material upgrades call after changing the base so Style behaviour is recalculated (never stale). No-op on
     * a non-weapon or a weapon carrying neither a Style, a Tome, nor a tier. Mutates and returns {@code item}.
     */
    public ItemStack refresh(ItemStack item) {
        if (item == null || item.getType().isAir()) return item;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;
        if (!isManagedMeta(meta, keys)) return item; // not a TriCore-managed item → leave it entirely alone
        // Self-heal a PRE-R8 Boss Unique to the R8 baked model (ability_id → baked_ability_id, stamp its dedicated
        // style) BEFORE anything reads the style/ability — otherwise a Tome apply could clobber its inherent mechanic.
        migrateLegacyBossUnique(meta);
        // Self-heal any enhanced level a vanilla path (anvil combine / grindstone slip) clamped or stripped, from the
        // enhanced_<ench> legitimacy markers — canon §6/§7 preservation — BEFORE re-rendering the compact block.
        EnhancedEnchantService.restoreMarkers(meta, keys);
        // Read the style from the (possibly just-migrated) meta, not from the item's pre-migration snapshot.
        WeaponStyle style = WeaponStyle.fromId(meta.getPersistentDataContainer().get(keys.weaponStyle, PersistentDataType.STRING));
        applyStyledAttributes(item, meta, style);
        // Only weapons/armour carry the WeaponStyleService-managed identity lore. A managed item that is NEITHER a
        // weapon NOR armour — e.g. the Summoning Ring Boss Unique (a NAUTILUS_SHELL: its id starts with bossunique_
        // so isManagedMeta catches it, but it has no baked_ability_id key) — owns its lore + glint via its MINT
        // presentation. rebuildLore()'s own managed-check would see nothing and revealVanilla() would wipe the lore and
        // glint. Skip it so a refresh (e.g. the on-held belt-and-suspenders pass) leaves such an item untouched.
        if (VanillaWeaponCategory.of(item.getType()) != null || isArmorMaterial(item.getType())) {
            rebuildLore(item, meta);
        }
        item.setItemMeta(meta);
        return item;
    }

    // =============================================================================================================
    //  Attribute application (scale-safe).
    // =============================================================================================================

    /**
     * The styled modifier amount that yields {@code (playerBase + defaultAmount) * mult} as the displayed value.
     * Pure — the unit-tested heart of Style scaling. Example: a Diamond sword's default attack-damage modifier is
     * {@code +6} (displayed 7); a Greatsword ({@code mult 1.4}) → {@code (1+6)*1.4 - 1 = 8.8} (displayed 9.8).
     */
    public static double styledAmount(double defaultAmount, double playerBase, double mult) {
        return (playerBase + defaultAmount) * mult - playerBase;
    }

    /**
     * Rebuild {@code meta}'s attribute-modifier set from the composed <b>Style × Tier</b> multipliers (REDESIGN
     * §R2.7 / §R3). The Style ({@code style}) and the tier (read from the {@code item_tier} PDC) each contribute
     * config-tunable multipliers on the weapon's <em>own material base</em>; they compose ({@code styleMult × tierMult})
     * so a Forged Greatsword is the Greatsword multiplier stacked on the Forged multiplier, still derived live and never
     * baked. When the composed result is attribute-neutral (a standard style on a base/Netherite tier), the explicit
     * set is cleared so the item reverts to its material's vanilla defaults. Otherwise the material's own defaults are
     * copied verbatim (preserving vanilla keys → clean tooltip lines) except the attack-damage/attack-speed
     * {@code ADD_NUMBER} modifiers, whose amounts are recomputed by {@link #styledAmount} (with the displayed attack
     * damage clamped to the spine §3 band), plus a clamped reach modifier when the style changes reach. MAINHAND-scoped.
     */
    private void applyStyledAttributes(ItemStack item, ItemMeta meta, WeaponStyle style) {
        // Weapons carry attack attributes; armour carries its own armor/toughness/knockback set (R8
        // applyArmorAttributes — tier bumps + Stone/Rune contributions). Any other non-weapon that reaches this via a
        // tier/enhanced refresh is left entirely untouched.
        Material type = item.getType();
        if (VanillaWeaponCategory.of(type) == null) {
            if (isArmorMaterial(type)) applyArmorAttributes(item, meta, type);
            return;
        }
        WeaponTier tier = WeaponTier.fromPdc(
                meta.getPersistentDataContainer().get(keys.itemTier, PersistentDataType.STRING));

        // Style multipliers (config-tunable; enum values are the defaults). Reach is a Style trait only — tiers never
        // change reach (a Masterwork Dagger is still short).
        double dmgMult = 1.0, spdMult = 1.0, reachDelta = 0.0;
        if (style != null && style.modifiesAttributes()) {
            String base = "dungeon.rpg.style." + style.id() + ".";
            dmgMult = plugin.getConfig().getDouble(base + "damage", style.damageMult());
            spdMult = plugin.getConfig().getDouble(base + "speed", style.speedMult());
            reachDelta = plugin.getConfig().getDouble(base + "reach", style.reachDelta());
        }
        // Tier multipliers compose on top (config-tunable; enum values are the defaults).
        if (tier.modifiesAttributes()) {
            String tbase = "dungeon.rpg.tier." + tier.id() + ".";
            dmgMult *= plugin.getConfig().getDouble(tbase + "damage", tier.damageMult());
            spdMult *= plugin.getConfig().getDouble(tbase + "speed", tier.speedMult());
        }

        boolean changesAttributes = dmgMult != 1.0 || spdMult != 1.0 || reachDelta != 0.0;
        if (!changesAttributes) {
            meta.setAttributeModifiers(null); // revert to the material's implicit vanilla defaults
            return;
        }

        double maxDamage = plugin.getConfig().getDouble("dungeon.rpg.style.max-attack-damage", 18.0);
        Multimap<Attribute, AttributeModifier> defaults =
                item.getType().getDefaultAttributeModifiers(EquipmentSlot.HAND);
        Multimap<Attribute, AttributeModifier> out = LinkedHashMultimap.create();
        for (Map.Entry<Attribute, AttributeModifier> e : defaults.entries()) {
            Attribute attr = e.getKey();
            AttributeModifier def = e.getValue();
            double amount = def.getAmount();
            if (attr == Attribute.ATTACK_DAMAGE && def.getOperation() == AttributeModifier.Operation.ADD_NUMBER) {
                amount = styledAmount(def.getAmount(), PLAYER_BASE_ATTACK_DAMAGE, dmgMult);
                // Never let the composed Style × Tier base attack damage breach the spine §3 per-hit band.
                double displayed = Math.min(maxDamage, PLAYER_BASE_ATTACK_DAMAGE + amount);
                amount = displayed - PLAYER_BASE_ATTACK_DAMAGE;
            } else if (attr == Attribute.ATTACK_SPEED && def.getOperation() == AttributeModifier.Operation.ADD_NUMBER) {
                amount = styledAmount(def.getAmount(), PLAYER_BASE_ATTACK_SPEED, spdMult);
            }
            out.put(attr, new AttributeModifier(def.getKey(), amount, def.getOperation(), def.getSlotGroup()));
        }
        if (reachDelta != 0.0) {
            out.put(Attribute.ENTITY_INTERACTION_RANGE, new AttributeModifier(
                    reachKey, clampReachDelta(reachDelta),
                    AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND));
        }
        meta.setAttributeModifiers(out);
    }

    /** Clamp a reach delta so total reach stays within [2.0, 4.2] (the hard Watchdog reach ceiling, spine §3.0). */
    private static double clampReachDelta(double delta) {
        double total = Math.max(MIN_REACH, Math.min(MAX_REACH, BASE_REACH + delta));
        return total - BASE_REACH;
    }

    // =============================================================================================================
    //  Identity lore (Style + Tome compose into one managed block).
    // =============================================================================================================

    /**
     * Rebuild the TriCore-managed identity lore from the item's current PDC (style + tome + tier) and its <b>real</b>
     * enchantments, idempotently: the full lore is always <b>replaced</b> (never appended), so no operation
     * (anvil/smithing/rename/repair/reload/restart/tier upgrade) can accumulate duplicate lore. On a TriCore-managed
     * item the vanilla per-enchant tooltip lines are hidden ({@code HIDE_ENCHANTS}) and re-rendered as the compact
     * block, with the glint kept; a now-unmanaged item has its lore cleared and the flag removed so it reads as a
     * plain vanilla item again. The enchant block is derived from the live enchants — never removed/downgraded/
     * duplicated/fabricated.
     */
    private void rebuildLore(ItemStack item, ItemMeta meta) {
        var pdc = meta.getPersistentDataContainer();
        WeaponStyle style = WeaponStyle.fromId(pdc.get(keys.weaponStyle, PersistentDataType.STRING));
        String tomeId = pdc.get(keys.tomeId, PersistentDataType.STRING);
        String tomeId2 = pdc.get(keys.tomeId2, PersistentDataType.STRING);
        String tierPdc = pdc.get(keys.itemTier, PersistentDataType.STRING);
        String runeId = pdc.get(keys.socketRune, PersistentDataType.STRING);
        String stone1 = pdc.get(keys.socketStone1, PersistentDataType.STRING);
        String stone2 = pdc.get(keys.socketStone2, PersistentDataType.STRING);
        boolean managed = (style != null && !style.isStandard()) || tomeId != null || tomeId2 != null || tierPdc != null
                || runeId != null || stone1 != null || stone2 != null
                || pdc.has(keys.bakedAbilityId, PersistentDataType.STRING)
                || EnhancedEnchantService.hasMarker(meta, keys);
        if (!managed) {
            revealVanilla(meta); // reveal the item's normal vanilla enchant lines again + drop our glint override
            return;
        }
        List<Component> identity;
        if (isArmorMaterial(item.getType())) {
            List<String> stones = new ArrayList<>();
            if (stone1 != null) stones.add(plainName(stone1));
            if (stone2 != null) stones.add(plainName(stone2));
            SocketBridge bridge = this.socketBridge;
            List<Component> runeLines = (bridge != null && runeId != null) ? bridge.runeThresholdLines(runeId) : List.of();
            identity = loreRenderer.renderArmorIdentity(LoreRenderer.tierWord(item.getType(), tierPdc),
                    runeId != null ? plainName(runeId) : null, runeLines, stones,
                    LoreRenderer.enchantLines(meta.getEnchants()));
        } else {
            List<AbilityDescriptor> tomes = new ArrayList<>();
            AbilityDescriptor d1 = tomeDescriptor(tomeId);
            if (d1 != null) tomes.add(d1);
            AbilityDescriptor d2 = tomeDescriptor(tomeId2);
            if (d2 != null) tomes.add(d2);
            String bossId = pdc.get(keys.itemId, PersistentDataType.STRING);
            AbilityDescriptor baked = bakedDescriptor(bossId);
            if (baked != null) { // Boss Unique: keep the baked signature line + flavor + BOSS UNIQUE brand (+ tier) (R8)
                identity = loreRenderer.renderBossUniqueIdentity(style, baked, tomes, bakedFlavor(bossId),
                        tierPdc, LoreRenderer.enchantLines(meta.getEnchants()));
            } else {
                identity = loreRenderer.renderWeaponIdentity(style, LoreRenderer.tierWord(item.getType(), tierPdc), tomes,
                        LoreRenderer.enchantLines(meta.getEnchants()));
            }
        }
        if (identity.isEmpty()) {
            revealVanilla(meta);
            return;
        }
        meta.lore(identity);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS); // compact block replaces the per-enchant lines
        // Keep the glint under HIDE_ENCHANTS when enchanted; a Boss Unique keeps its glint even unenchanted (trophy
        // identity); otherwise reset to default (never a phantom glint on an ordinary weapon).
        boolean bossUnique = pdc.has(keys.bakedAbilityId, PersistentDataType.STRING) || isBakedBossUniqueId(pdc, keys);
        meta.setEnchantmentGlintOverride((bossUnique || meta.hasEnchants()) ? Boolean.TRUE : null);
    }

    /** Revert a no-longer-managed item to plain vanilla presentation: clear our lore, un-hide enchants, drop glint override. */
    private static void revealVanilla(ItemMeta meta) {
        meta.lore(null);
        meta.removeItemFlags(ItemFlag.HIDE_ENCHANTS);
        meta.setEnchantmentGlintOverride(null);
    }

    /** The first ability descriptor of the Tome def with id {@code tomeId}, or null. */
    private AbilityDescriptor tomeDescriptor(String tomeId) {
        if (tomeId == null) return null;
        CustomItemDef def = registry.get(tomeId);
        if (def == null || def.presentation() == null || def.presentation().abilities() == null
                || def.presentation().abilities().isEmpty()) {
            return null;
        }
        return def.presentation().abilities().get(0);
    }

    /** The baked signature ability descriptor of a Boss Unique def (by item id), or null if not a baked unique (R8). */
    private AbilityDescriptor bakedDescriptor(String itemId) {
        if (itemId == null) return null;
        CustomItemDef def = registry.get(itemId);
        if (def == null || !def.baked() || def.presentation() == null
                || def.presentation().abilities() == null || def.presentation().abilities().isEmpty()) {
            return null;
        }
        return def.presentation().abilities().get(0);
    }

    /** The flavor line of a Boss Unique def (by item id), or null — preserved on refresh so the trophy keeps its flavor. */
    private String bakedFlavor(String itemId) {
        if (itemId == null) return null;
        CustomItemDef def = registry.get(itemId);
        return (def != null && def.baked() && def.presentation() != null) ? def.presentation().flavor() : null;
    }

    /**
     * Rebuild an armour piece's attribute set (R8): modest per-tier bumps to its REAL vanilla armor/toughness (plus a
     * small knockback resistance at Masterwork), and any Stone/Rune contributions folded in through the
     * {@link SocketBridge} (the provider enforces per-stone total caps). Copies the material's own defaults verbatim
     * except the armor/toughness ADD_NUMBER modifiers, scoped to the piece's slot. When neither the tier nor the
     * sockets change anything, the explicit set is cleared so the piece reverts to vanilla — identical to the
     * weapon-neutral path, so a plain Netherite piece behaves as pure vanilla armour.
     */
    private void applyArmorAttributes(ItemStack item, ItemMeta meta, Material type) {
        EquipmentSlot slot = armorSlot(type);
        if (slot == null) return;
        EquipmentSlotGroup group = armorGroup(slot);
        WeaponTier tier = WeaponTier.fromPdc(
                meta.getPersistentDataContainer().get(keys.itemTier, PersistentDataType.STRING));

        double armorMult = 1.0, toughMult = 1.0, kbAdd = 0.0;
        boolean tierChanges = tier.modifiesArmor();
        if (tierChanges) {
            String tbase = "dungeon.rpg.tier." + tier.id() + ".";
            armorMult = plugin.getConfig().getDouble(tbase + "armor", tier.armorMult());
            toughMult = plugin.getConfig().getDouble(tbase + "toughness", tier.toughnessMult());
            kbAdd = plugin.getConfig().getDouble(tbase + "knockback-resist", tier.knockbackResistAdd());
            tierChanges = armorMult != 1.0 || toughMult != 1.0 || kbAdd != 0.0;
        }

        Multimap<Attribute, AttributeModifier> out = LinkedHashMultimap.create();
        Multimap<Attribute, AttributeModifier> defaults = type.getDefaultAttributeModifiers(slot);
        for (Map.Entry<Attribute, AttributeModifier> e : defaults.entries()) {
            Attribute attr = e.getKey();
            AttributeModifier def = e.getValue();
            double amount = def.getAmount();
            if (def.getOperation() == AttributeModifier.Operation.ADD_NUMBER) {
                if (attr == Attribute.ARMOR) amount = def.getAmount() * armorMult;
                else if (attr == Attribute.ARMOR_TOUGHNESS) amount = def.getAmount() * toughMult;
            }
            out.put(attr, new AttributeModifier(def.getKey(), amount, def.getOperation(), def.getSlotGroup()));
        }
        if (kbAdd != 0.0) {
            out.put(Attribute.KNOCKBACK_RESISTANCE, new AttributeModifier(
                    new NamespacedKey(plugin, "tier_kbres_" + slot.name().toLowerCase(Locale.ROOT)),
                    kbAdd, AttributeModifier.Operation.ADD_NUMBER, group));
        }

        // Stone/Rune contributions fold into the SAME set (survive every refresh; socket-before/after converge; capped).
        SocketBridge bridge = this.socketBridge;
        boolean socketChanges = false;
        if (bridge != null) {
            int before = out.size();
            bridge.contributeArmorAttributes(meta, type, out, group);
            socketChanges = out.size() != before;
        }

        if (!tierChanges && !socketChanges) {
            meta.setAttributeModifiers(null); // revert to the material's implicit vanilla defaults
            return;
        }
        meta.setAttributeModifiers(out);
    }

    /** The plain display name of a registered item id (for socket lore), or the id if unknown. */
    private String plainName(String id) {
        if (id == null) return null;
        CustomItemDef def = registry.get(id);
        if (def == null) return id;
        try {
            return PLAIN.serialize(MiniMessage.miniMessage().deserialize(def.nameMini()));
        } catch (Throwable t) {
            return id;
        }
    }

    /** True if {@code m} is a wearable armour piece (R8). */
    public static boolean isArmorMaterial(Material m) {
        if (m == null) return false;
        String n = m.name();
        return n.endsWith("_HELMET") || n.endsWith("_CHESTPLATE") || n.endsWith("_LEGGINGS") || n.endsWith("_BOOTS")
                || m == Material.TURTLE_HELMET;
    }

    private static EquipmentSlot armorSlot(Material m) {
        String n = m.name();
        if (n.endsWith("_HELMET") || m == Material.TURTLE_HELMET) return EquipmentSlot.HEAD;
        if (n.endsWith("_CHESTPLATE")) return EquipmentSlot.CHEST;
        if (n.endsWith("_LEGGINGS")) return EquipmentSlot.LEGS;
        if (n.endsWith("_BOOTS")) return EquipmentSlot.FEET;
        return null;
    }

    private static EquipmentSlotGroup armorGroup(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> EquipmentSlotGroup.HEAD;
            case CHEST -> EquipmentSlotGroup.CHEST;
            case LEGS -> EquipmentSlotGroup.LEGS;
            case FEET -> EquipmentSlotGroup.FEET;
            default -> EquipmentSlotGroup.ARMOR;
        };
    }

    /**
     * Clear any custom item-model so the item renders as its plain vanilla self. Weapon Styles are visually vanilla
     * (the custom weapon-style models were removed 2026-09-19); this also scrubs any legacy custom model left on an
     * item styled by an earlier build, so it reverts to its real appearance the next time it's (re)styled.
     */
    private void clearModel(ItemMeta meta) {
        try {
            meta.setItemModel(null);
        } catch (Throwable ignored) {
            // Older API variants may reject null; the PDC state is authoritative regardless.
        }
    }
}
