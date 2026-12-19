package com.tricore.rpg.tome;

import com.tricore.item.AbilityDescriptor;
import com.tricore.item.AbilityDescriptor.Activation;
import com.tricore.item.CustomItemDef;
import com.tricore.item.CustomItemRegistry;
import com.tricore.item.ItemKeys;
import com.tricore.item.ItemPresentation;
import com.tricore.item.stat.StatBlock;
import com.tricore.rpg.ability.AbilityRegistry;
import com.tricore.rpg.ability.abilities.EchoNovaAbility;
import com.tricore.rpg.ability.abilities.ForgeWardAbility;
import com.tricore.rpg.ability.abilities.GravityWellAbility;
import com.tricore.rpg.ability.abilities.HomingVenomAbility;
import com.tricore.rpg.ability.abilities.SoulHarvestAbility;
import com.tricore.rpg.style.WeaponStyle;
import com.tricore.rpg.weapon.VanillaWeaponCategory;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.List;
import java.util.Locale;

/**
 * The <b>Boss Unique</b> catalog (canon {@code boss-uniques.md} §3) — the three <b>martial</b> boss trophies
 * (SWORD / BOW / SHIELD). A Boss Unique is a <b>custom weapon</b>: a plain vanilla-material {@link org.bukkit.inventory.ItemStack}
 * carrying a <b>baked ability</b> (NOT a Tome). It is minted by {@code CustomItemFactory} from a {@link CustomItemDef}
 * whose {@code abilityId} is set and whose {@code baked()} is true ({@code bossunique_*} id) — the factory stamps the
 * ability onto the dedicated {@code baked_ability_id} PDC key (its own inviolable key, never a Tome slot, never
 * strippable), NOT {@code ability_id}. The existing dispatchers then route it exactly like a tome'd weapon
 * ({@code WeaponInteractionListener} for RIGHT_CLICK/SNEAK_RIGHT_CLICK, {@code BowAbilityListener} for BOW_FULL_DRAW),
 * gated on the item's {@code VanillaWeaponCategory} being in the ability's {@code categories()} — so a Boss Unique
 * needs <b>no</b> new dispatch, just a def + a baked ability. (A pre-R8 unique minted before the key split carries its
 * mechanic on {@code ability_id}; {@code WeaponStyleService#migrateLegacyBossUnique} self-heals it to the R8 model.)
 *
 * <p>Boss Uniques are <b>non-tiered</b> and are <b>not Tomes</b> (canon {@code boss-uniques.md} §1). Their lore is
 * built from the same {@code dungeon.rpg.*} config the abilities read, so it can't drift. Mirrors {@link CanonTomes};
 * re-run on reload. (Soulbinding + RNG-Meter drop sources are PLANNED and out of scope here — the three uniques are
 * obtainable via {@code /tricore item give <id>} for DEV testing.)
 *
 * <p>The two <b>caster</b> boss uniques (Reliquary of the Hollow, Astral Singularity) and the <b>Summoning Ring</b>
 * (§3.4–§3.6) are genuine casters / a new RING artifact class and are specced separately — not part of this martial slice.
 */
public final class CanonBossUniques {

    private CanonBossUniques() {}

    public static void registerAll(CustomItemRegistry reg, AbilityRegistry abilities, ItemKeys keys,
                                   FileConfiguration cfg) {
        // ---- abilities (baked boss mechanics; the dispatcher routes ability_id → these) ----
        abilities.register(new SoulHarvestAbility());       // Gravekeeper's Greatslab (SWORD)
        abilities.register(new HomingVenomAbility(keys));   // Broodmother's Sting (BOW) — needs ItemKeys for arrow tagging
        abilities.register(new ForgeWardAbility());         // Emberwarden's Bulwark (SHIELD)
        abilities.register(new EchoNovaAbility());          // Reliquary of the Hollow (SWORD, Phase-10 caster)
        abilities.register(new GravityWellAbility());       // Astral Singularity (SWORD, Phase-10 caster)

        // ---- Gravekeeper's Greatslab — NETHERITE_SWORD — Soul Harvest (soul-cyan #7FE3D6) ----
        double harvestDmg = Math.min(cfg.getDouble("dungeon.rpg.soul_harvest.damage", 12.0), 18.0);
        double harvestExec = Math.min(cfg.getDouble("dungeon.rpg.soul_harvest.execute-damage", 22.0), 24.0);
        double harvestSteal = cfg.getDouble("dungeon.rpg.soul_harvest.lifesteal-per-hit", 1.5);
        double harvestCap = cfg.getDouble("dungeon.rpg.soul_harvest.lifesteal-cap", 6.0);
        long harvestCd = cfg.getLong("dungeon.rpg.soul_harvest.cooldown-ms", 40000);
        int execPct = (int) Math.round(clamp01(cfg.getDouble("dungeon.rpg.soul_harvest.execute-threshold", 0.30)) * 100);
        reg.register(bossUnique("bossunique_gravekeeper", Material.NETHERITE_SWORD, "Gravekeeper's Greatslab",
                "soul_harvest",
                AbilityDescriptor.of("Soul Harvest", Activation.RIGHT_CLICK, harvestCd,
                        "<gray>A wide soul-cleave: cut every foe in front for",
                        "<gray><red>" + trim(harvestDmg) + " <gray>damage, harvesting their souls to heal",
                        "<gray>you <green>" + trim(harvestSteal) + " <gray>per foe (cap <green>" + trim(harvestCap) + "<gray>, no overheal).",
                        "<gray>A foe below <red>" + execPct + "% <gray>health is executed for <red>" + trim(harvestExec) + "<gray>.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Torn from the Gravekeeper's own soul-harvest.",
                WeaponStyle.GRAVEKEEPER_GREATSLAB));

        // ---- Broodmother's Sting — BOW — Homing Venom (venom-green #7BD64B) ----
        double venomDmg = Math.min(cfg.getDouble("dungeon.rpg.homing_venom.arrow-damage", 7.0), 18.0);
        int venomShards = Math.max(1, cfg.getInt("dungeon.rpg.homing_venom.shards", 5));
        long venomCd = cfg.getLong("dungeon.rpg.homing_venom.cooldown-ms", 45000);
        reg.register(bossUnique("bossunique_broodmother", Material.BOW, "Broodmother's Sting",
                "homing_venom",
                AbilityDescriptor.of("Homing Venom", Activation.FULL_DRAW, venomCd,
                        "<gray>A full-draw release looses <red>" + venomShards + " <gray>venom shards",
                        "<gray>(<red>" + trim(venomDmg) + " <gray>each) that lightly home toward nearby",
                        "<gray>foes and stack <green>Poison <gray>on all struck.",
                        "<dark_gray>The Broodmother's swarm (PvE) · has no effect on players."),
                "<gray>Still writhing with the Broodmother's venom.",
                WeaponStyle.BROODMOTHER_STING));

        // ---- Emberwarden's Bulwark — SHIELD — Forge Ward (ember-orange #FF7A2E) ----
        double emberPulse = Math.min(cfg.getDouble("dungeon.rpg.forge_ward.pulse-damage", 4.0), 18.0);
        long emberCd = cfg.getLong("dungeon.rpg.forge_ward.cooldown-ms", 30000);
        reg.register(bossUnique("bossunique_emberwarden", Material.SHIELD, "Emberwarden's Bulwark",
                "forge_ward",
                AbilityDescriptor.of("Forge Ward", Activation.SNEAK_RIGHT_CLICK, emberCd,
                        "<gray>Raise a forge stance: gain strong <white>Resistance <gray>+",
                        "<gray><white>Absorption<gray>, seize nearby foes' aggro, and pulse",
                        "<gray><red>" + trim(emberPulse) + " <gray>ember damage to all foes around you.",
                        "<dark_gray>The Emberwarden's aegis. (Sneak · right-click)",
                        "<dark_gray>Has no effect on players."),
                "<gray>The Ashen Warlord's forge, bound to a shield.",
                WeaponStyle.EMBERWARDEN_BULWARK));

        // ===================== PHASE 10 CASTER BOSS UNIQUES (SWORD casters; baked spell is the power) =====================
        // Both dispatch RIGHT_CLICK through WeaponInteractionListener (sword right-click has no vanilla side effect),
        // exactly like Soul Harvest on the Gravekeeper's Greatslab. model=null (vanilla appearance — only Keys+Crowns are
        // textured). Astral Singularity shares NETHERITE_SWORD with the Gravekeeper (equipment Material is excepted from
        // the visual-uniqueness rule); identity is the name + baked ability + dedicated caster WeaponStyle + PDC.

        // ---- Reliquary of the Hollow — DIAMOND_SWORD — Echo Nova (echo-violet #B08FE3) ----
        double echoDmg = Math.min(cfg.getDouble("dungeon.rpg.echo_nova.damage", 10.0), 18.0);
        double echoRadius = cfg.getDouble("dungeon.rpg.echo_nova.radius", 6.0);
        long echoCd = cfg.getLong("dungeon.rpg.echo_nova.cooldown-ms", 35000);
        reg.register(bossUnique("bossunique_hollow", Material.DIAMOND_SWORD, "Reliquary of the Hollow",
                "echo_nova",
                AbilityDescriptor.of("Echo Nova", Activation.RIGHT_CLICK, echoCd,
                        "<gray>Loose a sonic nova: every foe within <red>" + trim(echoRadius) + " <gray>blocks",
                        "<gray>is struck for <red>" + trim(echoDmg) + " <gray>and briefly wrapped in <dark_purple>Darkness<gray>.",
                        "<dark_gray>The Hollow's resonant collapse (PvE) · has no effect on players."),
                "<gray>A reliquary that still echoes with the Hollow's silence.",
                WeaponStyle.HOLLOW_RELIQUARY));

        // ---- Astral Singularity — NETHERITE_SWORD — Gravity Well (astral-violet #8C50C8) ----
        double gwDmg = Math.min(cfg.getDouble("dungeon.rpg.gravity_well.damage", 12.0), 18.0);
        double gwRadius = cfg.getDouble("dungeon.rpg.gravity_well.radius", 7.0);
        long gwCd = cfg.getLong("dungeon.rpg.gravity_well.cooldown-ms", 40000);
        reg.register(bossUnique("bossunique_voidkeeper", Material.NETHERITE_SWORD, "Astral Singularity",
                "gravity_well",
                AbilityDescriptor.of("Gravity Well", Activation.RIGHT_CLICK, gwCd,
                        "<gray>Open a collapsing well: over a short windup it drags every foe",
                        "<gray>within <red>" + trim(gwRadius) + " <gray>blocks inward, then detonates for <red>" + trim(gwDmg) + " <gray>and hurls them back.",
                        "<dark_gray>The Voidkeeper's astral pull (PvE) · has no effect on players."),
                "<gray>A shard of the Voidkeeper's collapsing star.",
                WeaponStyle.ASTRAL_SINGULARITY));
    }

    /**
     * Build a martial Boss-Unique def (R8 "actually special"): a vanilla-material weapon that carries
     * <ol>
     *   <li>a <b>baked signature mechanic</b> ({@code abilityId} → {@code baked_ability_id} PDC; never a Tome slot);</li>
     *   <li>its <b>own dedicated {@link WeaponStyle}</b> ({@code style}) — the boss weapon's combat identity + (for the
     *       martial melee unique) its higher-but-balanced base power via the style's fixed attribute multipliers on the
     *       material base (WeaponStyleService clamps displayed attack damage to spine §3 ≤18); and</li>
     *   <li>a <b>bespoke texture</b> via the {@code tricore:<id>} item-model key (the resource-pack agent authors the
     *       asset — see the R8 report for the exact model ids).</li>
     * </ol>
     * Glint on, {@code BOSS UNIQUE} footer, dungeon-sourced. It is canon NON-TIERED (SmithingTierService rejects
     * tiering a {@code bossunique_*}).
     *
     * <p><b>Tome slots:</b> a Boss Unique supports the spine's TWO normal Tome slots <em>on top of</em> the baked
     * mechanic — but slots are still governed by the one-ability-per-trigger rule, so how many are usable depends on
     * the weapon's available triggers. The melee/bow uniques (RIGHT_CLICK / FULL_DRAW baked triggers) leave
     * SNEAK_RIGHT_CLICK (and, on a bow, the sneak path) open for a compatible Tome. The <b>Emberwarden's Bulwark</b>
     * (SHIELD) is the exception: shields dispatch every ability through SNEAK_RIGHT_CLICK, which its baked Forge Ward
     * already occupies, so a shield Tome would always collide and be rejected — its inherent single-trigger stance
     * <em>is</em> its identity (0 effective Tome slots by design, not a bug).
     *
     * <p><b>weapon_style stamping (R8):</b> {@link CustomItemDef} carries a {@code weaponStyleId} field and
     * {@code CustomItemFactory} stamps the {@code weapon_style} PDC at mint from it (then applies the styled attributes
     * + managed lore via the mint-refresh hook), so the boss unique is "actually special" the moment it's minted. This
     * builder passes {@code style.id()} as that def argument below.
     */
    private static CustomItemDef bossUnique(String id, Material material, String name, String abilityId,
                                            AbilityDescriptor desc, String flavor, WeaponStyle style) {
        // Fail-fast wiring guard (dev-time invariant; never trips in a correct catalog): the boss unique's dedicated
        // style MUST belong to its base material's vanilla family, or the dispatcher's supportsStyle gate + the style
        // attribute/lore pipeline would reject it.
        VanillaWeaponCategory family = VanillaWeaponCategory.of(material);
        if (style != null && style.baseCategory() != family) {
            throw new IllegalStateException("Boss unique " + id + " style " + style.id()
                    + " (" + style.baseCategory() + ") does not match its material family " + family);
        }
        ItemPresentation pres = ItemPresentation.of(StatBlock.empty(), List.of(desc), flavor, "BOSS UNIQUE", true);
        String model = null; // owner 2026-09-21: only keys are textured — the boss unique renders as its vanilla base
                             // weapon (netherite sword / bow / shield); its identity is name + lore + glint + PDC.
        // R8: stamp the boss unique's dedicated weapon style at mint (CustomItemFactory writes keys.weaponStyle from it).
        return new CustomItemDef(id, material, name, model, null, null, null, Boolean.TRUE, pres, abilityId,
                style == null ? null : style.id());
    }

    private static String trim(double v) {
        return v == Math.floor(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(v, 1.0);
    }
}
