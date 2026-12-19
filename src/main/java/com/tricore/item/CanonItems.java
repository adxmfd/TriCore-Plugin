package com.tricore.item;

import com.tricore.item.stat.StatBlock;
import org.bukkit.Material;

import java.util.List;

/**
 * The canon <b>inert</b> item table (materials, keys, class templates, utilities) — physical, tradeable,
 * PDC-identified items long before any system gives them behaviour. Base {@link Material}s follow
 * {@code docs/dungeons/build-and-assets.md} §2; ids follow {@code docs/dungeons/canon/items.md} §B.
 *
 * <p><b>Redesign (2026-09-19):</b> no rarity — items carry no rarity field/PDC; name colour is thematic
 * ({@link ItemColors}) and the footer is {@code [DUNGEON ]TYPE}. {@code util_reroll_token} is repurposed as the
 * <b>Unbinding Catalyst</b> (removes a Tome, R3).
 *
 * <p><b>Vanilla-appearance rule (owner 2026-09-26):</b> except dungeon <b>Keys</b> ({@link #keyItem}, which keep a
 * {@code tricore:<id>} item-model) and <b>Crowns</b> (a separate module), <b>every</b> dungeon reward here carries
 * <b>no</b> custom item-model — materials, boss hearts, class templates, enchant-upgrade books and utilities all render
 * as their plain vanilla {@link Material} with <b>no resource-pack dependency</b>. Their distinctness comes from a
 * distinct vanilla Material per id (audited by {@link com.tricore.item.DungeonItemVisualCollisionTest}); identity is
 * always PDC ({@code item_id}), never the Material or a model. {@link CustomItemFactory} applies a model only when a def
 * declares one, so with only Keys declaring one the pack needs only the key (+ crown) assets — normal loot renders
 * correctly even against a pack that ships nothing else.
 *
 * <p><b>{@code netherite_upgrade_template} is intentionally NOT registered here.</b> It is the real vanilla
 * smithing template (items.md §B.4) — never minted/stamped; the admin command hands out the plain vanilla item.
 */
public final class CanonItems {

    private CanonItems() {}

    /** The real vanilla netherite upgrade template — a known id that gives the vanilla item, never minted. */
    public static final String NETHERITE_TEMPLATE_ID = "netherite_upgrade_template";
    /** The vanilla {@link Material} handed out for {@link #NETHERITE_TEMPLATE_ID}. */
    public static final Material NETHERITE_TEMPLATE_MATERIAL = Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE;

    /**
     * Registers all inert canon ids into {@code reg} (idempotent — re-registering replaces). Called once by
     * TriCore when {@code modules.dungeon} is enabled.
     */
    public static void registerAll(CustomItemRegistry reg) {
        // ---- Materials (items.md §B.2) --------------------------------------------------------------------
        // Bulk (per-dungeon common drops).
        reg.register(mat("mat_grave_dust",       Material.GUNPOWDER,           "Grave Dust"));
        reg.register(mat("mat_chitin_fragment",  Material.PHANTOM_MEMBRANE,    "Chitin Fragment"));
        reg.register(mat("mat_ember_core",       Material.BLAZE_POWDER,        "Ember Core"));
        // Phase-15 visual pass: these carry a DISTINCT vanilla Material per id (they have no custom model, so the
        // vanilla base IS their only visual identity). mat_resonant_shard moved off AMETHYST_SHARD (kept by the
        // mat_astral_crystal tier material) and mat_void_fragment moved off PRISMARINE_CRYSTALS (kept by stone_current).
        reg.register(mat("mat_resonant_shard",   Material.AMETHYST_CLUSTER,     "Resonant Shard"));
        reg.register(mat("mat_void_fragment",    Material.POPPED_CHORUS_FRUIT,  "Void Fragment"));
        // Elite (from elite/mini-boss encounters). The three TIER materials (Forged/Tempered/Masterwork additions —
        // canon/tiers.md) use VANILLA appearances with NO custom item-model (R4 visual pass): Infernal Steel = Netherite
        // Scrap (forge/Nether), Hollow Essence = Echo Shard (sculk), Astral Crystal = Amethyst Shard (astral/endgame).
        // Identity stays PDC (item_id) — a plain vanilla scrap/shard is NEVER a valid tier material (SmithingTierService
        // validates item_id on prepare AND on the atomic take). No resource-pack dependency for these items.
        reg.register(mat("mat_soul_fragment",    Material.GHAST_TEAR,          "Soul Fragment"));
        reg.register(mat("mat_brood_venom",      Material.SPIDER_EYE,          "Brood Venom"));
        reg.register(vanillaMat("mat_infernal_steel",  Material.NETHERITE_SCRAP, "Infernal Steel"));
        reg.register(vanillaMat("mat_hollow_essence",  Material.ECHO_SHARD,      "Hollow Essence"));
        reg.register(vanillaMat("mat_astral_crystal",  Material.AMETHYST_SHARD,  "Astral Crystal"));
        // Boss hearts/cores (one per boss; RNG-meter BOSS MATERIAL targets). Phase-15 visual pass: each boss trophy now
        // carries a DISTINCT, thematically-sensible vanilla Material (they were all PAPER — indistinguishable in-game;
        // they have no custom model, so the vanilla base is their whole visual identity). Identity stays PDC (item_id),
        // so changing the Material is safe (no recipe/dispatch/loot keys off Material — those key off item_id).
        reg.register(mat("mat_gravekeeper_heart", Material.WITHER_SKELETON_SKULL, "Gravekeeper's Heart"));
        reg.register(mat("mat_broodmother_heart", Material.POISONOUS_POTATO,      "Broodmother's Heart"));
        reg.register(mat("mat_warlord_core",      Material.NETHER_STAR,           "Ashen Warlord's Core"));
        reg.register(mat("mat_hollow_heart",      Material.SCULK,                 "Heart of the Hollow"));
        reg.register(mat("mat_voidkeeper_core",   Material.DRAGON_BREATH,         "Voidkeeper's Core"));

        // ---- Keys (items.md §B.3) — base carrier tripwire_hook (key-like silhouette). Keys are the ONE loot family
        // that keeps a custom tricore:<id> item-model (owner rule: only Keys + Crowns are textured); every other
        // dungeon reward below renders as its plain vanilla base with NO pack dependency. -----------------------
        reg.register(keyItem("key_blank",    Material.TRIPWIRE_HOOK, "Blank Dungeon Key"));
        reg.register(keyItem("key_crypt",    Material.TRIPWIRE_HOOK, "Crypt Key"));
        reg.register(keyItem("key_infested", Material.TRIPWIRE_HOOK, "Infested Key"));
        reg.register(keyItem("key_ember",    Material.TRIPWIRE_HOOK, "Ember Key"));
        reg.register(keyItem("key_sculk",    Material.TRIPWIRE_HOOK, "Sculk Key"));
        reg.register(keyItem("key_void",     Material.TRIPWIRE_HOOK, "Void Key"));

        // ---- Reward chests (one per difficulty tier) — the floating chest shown at a boss kill; each opens a
        // per-finisher randomized loot GUI (see com.tricore.dungeon.reward). Base CHEST with NO custom model (owner
        // 2026-09-21: only keys are textured) — they render as a plain vanilla chest; identity stays PDC (item_id).
        // normal=gold, veteran=diamond, nightmare=netherite, torment=bedrock, mythic=crystal (DifficultyDef.order()).
        reg.register(vanillaMat("reward_chest_gold",      Material.CHEST, "Gold Reward Chest"));
        reg.register(vanillaMat("reward_chest_diamond",   Material.CHEST, "Diamond Reward Chest"));
        reg.register(vanillaMat("reward_chest_netherite", Material.CHEST, "Netherite Reward Chest"));
        reg.register(vanillaMat("reward_chest_bedrock",   Material.CHEST, "Bedrock Reward Chest"));
        reg.register(vanillaMat("reward_chest_crystal",   Material.CHEST, "Crystal Reward Chest"));

        // ---- Class templates (items.md §B.4) — vanilla trim templates so they sit in the smithing slot -----
        // (netherite_upgrade_template is the REAL vanilla item — NOT registered here; see NETHERITE_TEMPLATE_ID.)
        reg.register(classItem("template_warrior", Material.SENTRY_ARMOR_TRIM_SMITHING_TEMPLATE,    "Warrior's Smithing Template", "warrior"));
        reg.register(classItem("template_archer",  Material.WAYFINDER_ARMOR_TRIM_SMITHING_TEMPLATE, "Archer's Smithing Template",  "archer"));
        reg.register(classItem("template_tank",    Material.WARD_ARMOR_TRIM_SMITHING_TEMPLATE,      "Tank's Smithing Template",    "tank"));
        reg.register(classItem("template_healer",  Material.RIB_ARMOR_TRIM_SMITHING_TEMPLATE,       "Healer's Smithing Template",  "healer"));
        reg.register(classItem("template_mage",    Material.SPIRE_ARMOR_TRIM_SMITHING_TEMPLATE,     "Mage's Smithing Template",    "mage"));

        // ---- R3 post-Netherite tier templates (Smithing Table; tiers.md §2/§8) — consumed on a tier upgrade -----
        // They use the VANILLA Netherite Upgrade Smithing Template appearance with NO custom item-model (R4 visual pass):
        // name + lore distinguish them, identity is PDC. A plain vanilla netherite_upgrade_template (no item_id) is never
        // mistaken for one of these — SmithingTierService validates item_id on prepare AND on the atomic take, and the
        // smithing recipe's template ExactChoice matches only a genuine TriCore template. No resource-pack dependency.
        reg.register(vanillaMat("template_forging",    Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, "Forging Template"));
        reg.register(vanillaMat("template_tempering",  Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, "Tempering Template"));
        reg.register(vanillaMat("template_masterwork", Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, "Masterwork Template"));

        // ---- R4 Enhanced-enchant upgrade books (canon/enchantments.md §2/§5) — consumed at the ANVIL to raise ONE
        // above-vanilla enchant level one step at a time on a compatible, sufficiently-tiered item. Aqua name
        // (#55C8FF via ItemColors), footer ENCHANT UPGRADE. Identity is PDC (item_id encodes target enchant + level).
        reg.register(enchantBook("enchant_upgrade_sharpness_6",           "Sharpness VI Upgrade",           "Forged"));
        reg.register(enchantBook("enchant_upgrade_sharpness_7",           "Sharpness VII Upgrade",          "Masterwork"));
        reg.register(enchantBook("enchant_upgrade_power_6",               "Power VI Upgrade",               "Forged"));
        reg.register(enchantBook("enchant_upgrade_smite_6",              "Smite VI Upgrade",               "Forged"));
        reg.register(enchantBook("enchant_upgrade_bane_of_arthropods_6", "Bane of Arthropods VI Upgrade",  "Forged"));
        reg.register(enchantBook("enchant_upgrade_efficiency_6",          "Efficiency VI Upgrade",          "Forged"));
        reg.register(enchantBook("enchant_upgrade_efficiency_7",          "Efficiency VII Upgrade",         "Tempered"));
        reg.register(enchantBook("enchant_upgrade_unbreaking_4",          "Unbreaking IV Upgrade",          "Forged"));
        reg.register(enchantBook("enchant_upgrade_unbreaking_5",          "Unbreaking V Upgrade",           "Tempered"));
        reg.register(enchantBook("enchant_upgrade_looting_4",             "Looting IV Upgrade",             "Tempered"));
        reg.register(enchantBook("enchant_upgrade_protection_5",          "Protection V Upgrade",           "Masterwork"));

        // ---- Utility (items.md §B.1) — thematic inert carriers ---------------------------------------------
        // Phase-15 visual pass: util_* carriers get a DISTINCT vanilla Material each (recall crystal off PRISMARINE_CRYSTALS
        // which stone_current keeps; scroll/repair-kit off the shared PAPER). No custom model → vanilla base is their identity.
        reg.register(mat("util_recall_crystal",   Material.QUARTZ,              "Recall Crystal"));
        reg.register(mat("util_soulbound_scroll", Material.WRITABLE_BOOK,       "Soulbound Scroll"));
        reg.register(mat("util_xp_vessel",        Material.GLASS_BOTTLE,        "Vessel of Stored Experience"));
        reg.register(mat("util_repair_kit",       Material.IRON_INGOT,         "Dungeoneer's Repair Kit"));
        reg.register(mat("util_reroll_token",     Material.GOLD_NUGGET,         "Unbinding Catalyst"));
        reg.register(mat("util_treasure_map",     Material.MAP,                 "Cartographer's Treasure Map"));
    }

    /**
     * Registers the R8 <b>Armor Rune</b> ({@code rune_*}) and <b>Stone</b> ({@code stone_*}) items — physical,
     * PDC-identified dungeon loot socketed into armour at the ANVIL ({@code com.tricore.rpg.socket}). They carry
     * <b>no</b> custom item-model (R8 asset rule): they render as their thematic vanilla base and identity stays PDC
     * ({@code item_id}); the roster (materials, thresholds, caps) is the single source of truth in {@code RuneType} /
     * {@code StoneStat}. Registered separately from {@link #registerAll} (invoked by {@code RpgModule}, gated by
     * {@code modules.dungeon}) so these RPG-only items sit with the rest of the RPG layer. Idempotent. Dungeon loot /
     * RNG-meter wiring is a later wave.
     */
    public static void registerSockets(CustomItemRegistry reg) {
        for (com.tricore.rpg.socket.RuneType rune : com.tricore.rpg.socket.RuneType.values()) {
            reg.register(runeDef(rune));
        }
        for (com.tricore.rpg.socket.StoneStat stone : com.tricore.rpg.socket.StoneStat.values()) {
            reg.register(stoneDef(stone));
        }
    }

    /**
     * An Armor Rune def (R8): a physical rune stone whose lore lists its 1/4…4/4 set-bonus thresholds. No custom
     * model → renders as its thematic vanilla base ({@link com.tricore.rpg.socket.RuneType#material()}); identity is
     * PDC. The live "Equipped X/4 — ACTIVE/LOCKED" state is shown by the socketed-armour lore + the Rune HUD.
     */
    private static CustomItemDef runeDef(com.tricore.rpg.socket.RuneType rune) {
        StringBuilder fl = new StringBuilder("<gray>").append(rune.family().display())
                .append(" Rune. Socket into an armour piece at an anvil.")
                .append("<newline><dark_gray>Wear matching pieces to unlock:");
        for (com.tricore.rpg.socket.RuneThreshold t : rune.thresholds()) {
            fl.append("<newline><yellow>(").append(t.pieces()).append('/')
                    .append(com.tricore.rpg.socket.RuneType.MAX_PIECES)
                    .append(") <gray>").append(t.hint());
        }
        ItemPresentation pres = ItemPresentation.of(StatBlock.empty(), List.of(), fl.toString(), "RUNE", true);
        return new CustomItemDef(rune.id(), rune.material(), rune.display() + " Rune",
                null, null, null, null, null, pres, null);
    }

    /**
     * An Armor Stone def (R8): a physical socket stone with a short description + its total cap + slot restriction.
     * No custom model → renders as its thematic vanilla base; identity is PDC.
     */
    private static CustomItemDef stoneDef(com.tricore.rpg.socket.StoneStat stone) {
        String fl = "<gray>Socket into <white>" + stone.restrictionLabel()
                + "<gray> at an anvil (two Stone slots per piece)."
                + "<newline><gray>" + capitalize(stone.desc()) + " <dark_gray>(set caps at "
                + stone.format(stone.defCap()) + ").";
        ItemPresentation pres = ItemPresentation.of(StatBlock.empty(), List.of(), fl, "STONE", true);
        return new CustomItemDef(stone.id(), stone.material(), stone.display(),
                null, null, null, null, null, pres, null);
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /**
     * A plain inert loot def (material / boss heart / utility): <b>no</b> custom item-model (model = {@code null}), so
     * it renders as its plain vanilla {@link Material} with <b>no resource-pack dependency</b> (owner rule 2026-09-26:
     * except Keys + Crowns, all dungeon loot uses vanilla appearances). Distinctness comes from a distinct vanilla
     * Material per id (enforced by {@link com.tricore.item.DungeonItemVisualCollisionTest}); identity stays PDC
     * ({@code item_id}). No pack asset is needed for these to render correctly.
     */
    private static CustomItemDef mat(String id, Material material, String name) {
        return new CustomItemDef(id, material, name, null, null, null, null, null,
                ItemPresentation.inert(typeFor(id), true), null);
    }

    /**
     * A dungeon <b>Key</b> def — the ONLY loot family that keeps a custom {@code tricore:<id>} item-model (owner rule:
     * Keys + Crowns are textured, everything else renders vanilla). The pack ships the six recoloured key textures; the
     * {@link com.tricore.item.ResourcePackValidationTest} + {@code tools/pack_tricore_pack.py} guarantee they resolve.
     */
    private static CustomItemDef keyItem(String id, Material material, String name) {
        return new CustomItemDef(id, material, name, "tricore:" + id, null, null, null, null,
                ItemPresentation.inert(typeFor(id), true), null);
    }

    /**
     * Like {@link #mat} but with <b>no</b> custom item-model (model = null) — the item always renders as its vanilla
     * base material, with <b>no resource-pack dependency</b> (R4 visual pass). Used for the tier templates + tier
     * materials, which deliberately share vanilla appearances (Netherite Upgrade Template / Netherite Scrap / Echo
     * Shard / Amethyst Shard); their name + lore distinguish them and identity stays PDC ({@code item_id}), so a
     * look-alike vanilla item is never a valid TriCore progression ingredient (validated by
     * {@link com.tricore.rpg.tome.SmithingTierService} during smithing prepare AND the atomic take).
     */
    private static CustomItemDef vanillaMat(String id, Material material, String name) {
        return new CustomItemDef(id, material, name, null, null, null, null, null,
                ItemPresentation.inert(typeFor(id), true), null);
    }

    /**
     * A class-tagged def (smithing templates) carrying the {@code CLASS} PDC that later drives class resolution. No
     * custom item-model (model = {@code null}) — it renders as its distinct vanilla trim smithing template
     * (Sentry/Wayfinder/Ward/Rib/Spire), so no pack asset is needed; identity stays PDC.
     */
    private static CustomItemDef classItem(String id, Material material, String name, String itemClass) {
        return new CustomItemDef(id, material, name, null, null, null, itemClass, null,
                ItemPresentation.inert(typeFor(id), true), null);
    }

    /**
     * An <b>Enchantment Upgrade</b> book def (R4): an inert ENCHANTED_BOOK carrier whose id encodes the target
     * enchant + level ({@code enchant_upgrade_<ench>_<level>}). Aqua name (via {@link ItemColors} {@code enchant_}
     * mapping), footer {@code ENCHANT UPGRADE}, and a flavor line naming the enchant + its tier gate. It carries no
     * ability/class/stat — {@link com.tricore.rpg.enchant.EnhancedEnchantService} reads the id at the anvil.
     */
    private static CustomItemDef enchantBook(String id, String displayName, String gateWord) {
        String target = displayName.endsWith(" Upgrade") ? displayName.substring(0, displayName.length() - 8) : displayName;
        String flavor = "<gray>Applies <aqua>" + target + "<gray> at the anvil, one level at a time."
                + " Needs a <white>" + gateWord + "+<gray> item.";
        ItemPresentation pres = ItemPresentation.of(StatBlock.empty(), List.of(), flavor, "ENCHANT UPGRADE", false);
        // No custom item-model (model = null): renders as a plain vanilla ENCHANTED_BOOK (category-uniform, like Tomes),
        // distinguished by name + lore. No pack dependency; identity is PDC (item_id encodes the target enchant+level).
        return new CustomItemDef(id, Material.ENCHANTED_BOOK, displayName, null, null, null, null, null,
                pres, null);
    }

    /** Footer type label for an inert id (materials/keys/templates/utilities are all dungeon-sourced). */
    private static String typeFor(String id) {
        if (id.startsWith("key_")) return "KEY";
        if (id.startsWith("template_")) return "TEMPLATE";
        if (id.startsWith("util_")) return "UTILITY";
        if (id.startsWith("enchant_upgrade_")) return "ENCHANT UPGRADE";
        return "MATERIAL";
    }
}
