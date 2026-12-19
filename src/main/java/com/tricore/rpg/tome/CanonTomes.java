package com.tricore.rpg.tome;

import com.tricore.item.AbilityDescriptor;
import com.tricore.item.AbilityDescriptor.Activation;
import com.tricore.item.CustomItemDef;
import com.tricore.item.CustomItemRegistry;
import com.tricore.item.ItemKeys;
import com.tricore.item.ItemPresentation;
import com.tricore.item.stat.StatBlock;
import com.tricore.rpg.ability.AbilityRegistry;
import com.tricore.rpg.ability.abilities.BladeRushAbility;
import com.tricore.rpg.ability.abilities.BulwarkAbility;
import com.tricore.rpg.ability.abilities.CleaveAbility;
import com.tricore.rpg.ability.abilities.DeadeyeAbility;
import com.tricore.rpg.ability.abilities.FanOfKnivesAbility;
import com.tricore.rpg.ability.abilities.GroundSlamAbility;
import com.tricore.rpg.ability.abilities.IaijutsuAbility;
import com.tricore.rpg.ability.abilities.ImpalerAbility;
import com.tricore.rpg.ability.abilities.PiercingLineAbility;
import com.tricore.rpg.ability.abilities.ScatterboltAbility;
import com.tricore.rpg.ability.abilities.SeismicSlamAbility;
import com.tricore.rpg.ability.abilities.ShadowstepAbility;
import com.tricore.rpg.ability.abilities.ShieldBashAbility;
import com.tricore.rpg.ability.abilities.SiegeBoltAbility;
import com.tricore.rpg.ability.abilities.SkewerAbility;
import com.tricore.rpg.ability.abilities.SoulCleaveAbility;
import com.tricore.rpg.ability.abilities.SunderAbility;
import com.tricore.rpg.ability.abilities.TidalSurgeAbility;
import com.tricore.rpg.ability.abilities.SpearfallAbility;
import com.tricore.rpg.ability.abilities.VenomShotAbility;
import com.tricore.rpg.ability.abilities.VenomVolleyAbility;
import com.tricore.rpg.ability.abilities.VolleyAbility;
import com.tricore.rpg.ability.abilities.WhirlGlaiveAbility;
import com.tricore.rpg.ability.abilities.ArmorShredAbility;
import com.tricore.rpg.ability.abilities.EmberWardAbility;
import com.tricore.rpg.ability.abilities.TauntAbility;
import com.tricore.rpg.ability.abilities.WhirlwindAbility;
// ---- R8 roster expansion (every family to ~5–6 tome choices) ----
import com.tricore.rpg.ability.abilities.ExecutionerAbility;
import com.tricore.rpg.ability.abilities.ReavingChargeAbility;
import com.tricore.rpg.ability.abilities.WarcryAbility;
import com.tricore.rpg.ability.abilities.SpearWallAbility;
import com.tricore.rpg.ability.abilities.PinningThrustAbility;
import com.tricore.rpg.ability.abilities.SpearFlurryAbility;
import com.tricore.rpg.ability.abilities.CrashingLeapAbility;
import com.tricore.rpg.ability.abilities.PulverizeAbility;
import com.tricore.rpg.ability.abilities.GuardianSmashAbility;
import com.tricore.rpg.ability.abilities.ToxicQuarrelAbility;
import com.tricore.rpg.ability.abilities.TangleboltAbility;
import com.tricore.rpg.ability.abilities.CullingBoltAbility;
import com.tricore.rpg.ability.abilities.HarpoonAbility;
import com.tricore.rpg.ability.abilities.MaelstromAbility;
import com.tricore.rpg.ability.abilities.TidalDashAbility;
import com.tricore.rpg.ability.abilities.ShieldChargeAbility;
import com.tricore.rpg.ability.abilities.ShieldSlamAbility;
import com.tricore.rpg.ability.abilities.LastStandAbility;
import com.tricore.rpg.ability.abilities.WindrushAbility;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.List;
import java.util.Locale;

/**
 * The tome catalog: registers the converted ability roster into the {@link AbilityRegistry} and the matching physical
 * Tome items into the {@link CustomItemRegistry}. A Tome item is a {@code tome_*} def whose {@code abilityId} the
 * factory stamps as {@code ability_id}+{@code tome_id} PDC; its lore is built from the same {@code dungeon.rpg.*}
 * config the abilities read, so it can't drift. Re-run on reload.
 *
 * <p>These prove the redesigned pivot across <b>fundamentally different weapon families</b>, each with an activation
 * that suits the weapon: SWORD (right-click melee: Sunder / Cleave / Groundbreaker / Piercing Line / Fan of Knives /
 * Iaijutsu / Shadowstep) + BOW (full-draw: Volley) + MACE (on-smash: Seismic Slam) attach to the player's own vanilla
 * gear via a Tome, dispatched by {@code ability_id} — no custom-weapon archetype and no forced-right-click uniformity.
 */
public final class CanonTomes {

    private CanonTomes() {}

    public static void registerAll(CustomItemRegistry reg, AbilityRegistry abilities, ItemKeys keys,
                                   FileConfiguration cfg) {
        // ---- abilities (the dispatcher routes ability_id → these) ----
        abilities.register(new SunderAbility());
        abilities.register(new CleaveAbility());
        abilities.register(new GroundSlamAbility());
        abilities.register(new PiercingLineAbility());  // LONGSWORD
        abilities.register(new FanOfKnivesAbility());   // DAGGER
        abilities.register(new IaijutsuAbility());      // KATANA
        abilities.register(new ShadowstepAbility());    // DAGGER (mobility → creates a Backstab opportunity, R3)
        abilities.register(new VolleyAbility(keys));    // BOW
        abilities.register(new SeismicSlamAbility());   // MACE (fires on a real falling SMASH, R3)
        // ---- R5 SWORD additions ----
        abilities.register(new SoulCleaveAbility());    // SWORD signature (Gravekeeper) — arc cleave + capped lifesteal
        abilities.register(new BladeRushAbility());     // SWORD general mobility — forward dash strike
        // ---- R5 CROSSBOW additions ----
        abilities.register(new ScatterboltAbility(keys)); // CROSSBOW — cone of extra bolts
        abilities.register(new SiegeBoltAbility(keys));    // CROSSBOW — one heavy high-pierce bolt
        // ---- R5 BOW additions ----
        abilities.register(new DeadeyeAbility(keys));      // BOW — flat piercing precision bolt
        abilities.register(new VenomShotAbility(keys));    // BOW — stacking-poison arrow
        abilities.register(new VenomVolleyAbility(keys));  // BOW signature (Broodmother) — AoE poison fan
        // ---- R5 TRIDENT additions ----
        abilities.register(new SkewerAbility());           // TRIDENT — reach line thrust
        abilities.register(new TidalSurgeAbility());       // TRIDENT — frontal wave + knockback
        // ---- R5 SHIELD additions ----
        abilities.register(new BulwarkAbility());          // SHIELD — guard stance (Resistance/Absorption + threat)
        abilities.register(new ShieldBashAbility());       // SHIELD — shove + stun
        // ---- R5 SPEAR additions ----
        abilities.register(new ImpalerAbility());          // SPEAR — long narrow thrust
        abilities.register(new WhirlGlaiveAbility());      // SPEAR — wide sweep
        abilities.register(new SpearfallAbility());        // SPEAR — leap + slam
        // ---- R5 AXE additions ----
        abilities.register(new ArmorShredAbility());       // AXE — armour-shred chop
        abilities.register(new WhirlwindAbility());        // AXE — 360° spin cleave
        // ---- R5 MACE additions ----
        abilities.register(new TauntAbility());            // MACE — aggro pull + shove
        abilities.register(new EmberWardAbility());        // MACE signature (Warlord) — ember retaliation aura

        // ============================ R8 ROSTER EXPANSION ============================
        // Bring the six previously style-less families up to ~5–6 tome choices each with a spread of identities
        // (execution / mobility / control / defensive / combo / DoT / utility) — no "another AoE-damage" clones.
        // ---- AXE ----
        abilities.register(new ExecutionerAbility());      // AXE — single-target execution (bonus vs low HP, kill refund)
        abilities.register(new ReavingChargeAbility());    // AXE — mobility charge (dash + reap-through + shove)
        abilities.register(new WarcryAbility());           // AXE — stance/buff (self Strength+Resistance, foes Weakness)
        // ---- SPEAR ----
        abilities.register(new SpearWallAbility());        // SPEAR — defensive/control (brace + frontal repel)
        abilities.register(new PinningThrustAbility());    // SPEAR — single-target control (pin ≈ root)
        abilities.register(new SpearFlurryAbility());      // SPEAR — combo (rapid multi-jab down the line)
        // ---- MACE ----
        abilities.register(new CrashingLeapAbility());     // MACE — mobility (leap up to set up a real smash)
        abilities.register(new PulverizeAbility());        // MACE — single-target burst + stun (no fall needed)
        abilities.register(new GuardianSmashAbility());    // MACE — defensive smash (Absorption + Resistance)
        // ---- CROSSBOW ----
        abilities.register(new ToxicQuarrelAbility(keys)); // CROSSBOW — DoT (stacking venom bolt)
        abilities.register(new TangleboltAbility());       // CROSSBOW — control (hitscan ensnare/root)
        abilities.register(new CullingBoltAbility());      // CROSSBOW — execution (hitscan, bonus vs low HP)
        // ---- TRIDENT ----
        abilities.register(new HarpoonAbility());          // TRIDENT — utility/combo (hitscan pull-in)
        abilities.register(new MaelstromAbility());        // TRIDENT — AoE control (gather-inward + Slow)
        abilities.register(new TidalDashAbility());        // TRIDENT — mobility (water dash, not water-gated)
        // ---- SHIELD ----
        abilities.register(new ShieldChargeAbility());     // SHIELD — mobility/engage (charge + plow)
        abilities.register(new ShieldSlamAbility());       // SHIELD — AoE control (knock + stun ring)
        abilities.register(new LastStandAbility());        // SHIELD — defensive clutch (long-cd survival cooldown)
        // ---- BOW ----
        abilities.register(new WindrushAbility());         // BOW — mobility (kiting hop back off the shot)

        // ---- physical Tome items (lore derived from the same config the abilities read) ----
        // Each Tome states its Style compatibility clearly; the Anvil rejects an incompatible combo before output.
        double sunderDmg = Math.min(cfg.getDouble("dungeon.rpg.sunder.damage", 16.0), 18.0);
        long sunderCd = cfg.getLong("dungeon.rpg.sunder.cooldown-ms", 6000);
        reg.register(tome("tome_sunder", "Sunder Tome", null, "sunder",
                AbilityDescriptor.of("Sunder", Activation.RIGHT_CLICK, sunderCd,
                        "<gray>Crush the foe you're facing for <red>" + trim(sunderDmg) + " <gray>damage,",
                        "<gray>staggering it and breaking its guard.",
                        "<dark_gray>Fast on a Dagger · heavy on a Greatsword.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>any Sword style"));

        double cleaveDmg = Math.min(cfg.getDouble("dungeon.rpg.cleave.damage", 8.0), 18.0);
        long cleaveCd = cfg.getLong("dungeon.rpg.cleave.cooldown-ms", 4000);
        reg.register(tome("tome_cleave", "Cleave Tome", null, "cleave",
                AbilityDescriptor.of("Cleave", Activation.RIGHT_CLICK, cleaveCd,
                        "<gray>Loose a travelling crescent that cuts",
                        "<gray>every foe in front for <red>" + trim(cleaveDmg) + " <gray>damage.",
                        "<dark_gray>Long &amp; narrow on a Longsword · huge on a Greatsword.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Sword · Longsword · Greatsword"));

        double slamDmg = Math.min(cfg.getDouble("dungeon.rpg.groundslam.damage", 6.0), 18.0);
        long slamCd = cfg.getLong("dungeon.rpg.groundslam.cooldown-ms", 12000);
        reg.register(tome("tome_groundslam", "Groundbreaker Tome", null, "groundslam",
                AbilityDescriptor.of("Groundbreaker", Activation.SNEAK_RIGHT_CLICK, slamCd,
                        "<gray>Slam the ground: <red>" + trim(slamDmg) + " <gray>damage + a shockwave",
                        "<gray>that launches all nearby foes.",
                        "<dark_gray>Enormous on a Greatsword.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Sword · Longsword · Greatsword · Axe"));

        double lineDmg = Math.min(cfg.getDouble("dungeon.rpg.piercing_line.damage", 10.0), 18.0);
        long lineCd = cfg.getLong("dungeon.rpg.piercing_line.cooldown-ms", 6000);
        reg.register(tome("tome_piercing_line", "Piercing Line Tome", null, "piercing_line",
                AbilityDescriptor.of("Piercing Line", Activation.RIGHT_CLICK, lineCd,
                        "<gray>Thrust a steel lance forward, piercing",
                        "<gray>every foe on the line for <red>" + trim(lineDmg) + " <gray>damage.",
                        "<dark_gray>A Longsword's reach fantasy.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Longsword"));

        double fanDmg = Math.min(cfg.getDouble("dungeon.rpg.fan_of_knives.damage", 5.0), 18.0);
        long fanCd = cfg.getLong("dungeon.rpg.fan_of_knives.cooldown-ms", 5000);
        reg.register(tome("tome_fan_of_knives", "Fan of Knives Tome", null, "fan_of_knives",
                AbilityDescriptor.of("Fan of Knives", Activation.RIGHT_CLICK, fanCd,
                        "<gray>Spray a fan of spectral daggers, hitting",
                        "<gray>every foe in the cone for <red>" + trim(fanDmg) + " <gray>damage.",
                        "<dark_gray>A Dagger's rapid crowd hit.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Dagger"));

        double iaiDmg = Math.min(cfg.getDouble("dungeon.rpg.iaijutsu.damage", 14.0), 18.0);
        long iaiCd = cfg.getLong("dungeon.rpg.iaijutsu.cooldown-ms", 7000);
        reg.register(tome("tome_iaijutsu", "Iaijutsu Tome", null, "iaijutsu",
                AbilityDescriptor.of("Iaijutsu", Activation.RIGHT_CLICK, iaiCd,
                        "<gray>Draw and unleash one decisive cut,",
                        "<gray>cleaving all in front for <red>" + trim(iaiDmg) + " <gray>damage.",
                        "<dark_gray>A Katana's committed draw-slash.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Katana"));

        double volleyDmg = Math.min(cfg.getDouble("dungeon.rpg.volley.arrow-damage", 6.0), 18.0);
        long volleyCd = cfg.getLong("dungeon.rpg.volley.cooldown-ms", 2000);
        int volleyExtra = Math.max(1, cfg.getInt("dungeon.rpg.volley.extra-arrows", 2));
        reg.register(tome("tome_volley", "Volley Tome", null, "volley",
                AbilityDescriptor.of("Volley", Activation.FULL_DRAW, volleyCd,
                        "<gray>A fully-drawn shot looses <red>+" + volleyExtra + " <gray>extra arrows",
                        "<gray>(<red>" + trim(volleyDmg) + " <gray>damage each) with tracers.",
                        "<dark_gray>Rapid on a Shortbow · piercing on a Greatbow.",
                        "<dark_gray>Extra arrows have no effect on players."),
                "<gray>Compatible: <white>any Bow style"));

        long shadowCd = cfg.getLong("dungeon.rpg.shadowstep.cooldown-ms", 7000);
        reg.register(tome("tome_shadowstep", "Shadowstep Tome", null, "shadowstep",
                AbilityDescriptor.of("Shadowstep", Activation.RIGHT_CLICK, shadowCd,
                        "<gray>Blink through shadow into the rear of the foe",
                        "<gray>you face, setting up a <red>Backstab<gray>.",
                        "<dark_gray>With no target, a forward escape blink.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Dagger"));

        double seismicDmg = Math.min(cfg.getDouble("dungeon.rpg.seismic.damage", 6.0), 18.0);
        long seismicCd = cfg.getLong("dungeon.rpg.seismic.cooldown-ms", 10000);
        reg.register(tome("tome_seismic", "Seismic Slam Tome", null, "seismic",
                AbilityDescriptor.of("Seismic Slam", Activation.ON_SMASH, seismicCd,
                        "<gray>Your mace <white>smash <gray>erupts a shockwave, hitting",
                        "<gray>all nearby foes for <red>" + trim(seismicDmg) + " <gray>and staggering them.",
                        "<dark_gray>Rides a real falling smash, not Density/Breach.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Mace"));

        // ============================ R5 CONTENT EXPANSION ============================
        // ---- SWORD ----
        double soulDmg = Math.min(cfg.getDouble("dungeon.rpg.soul_cleave.damage", 9.0), 18.0);
        long soulCd = cfg.getLong("dungeon.rpg.soul_cleave.cooldown-ms", 7000);
        double soulSteal = cfg.getDouble("dungeon.rpg.soul_cleave.lifesteal-per-hit", 1.5);
        double soulCap = cfg.getDouble("dungeon.rpg.soul_cleave.lifesteal-cap", 6.0);
        reg.register(tome("tome_gravekeeper", "Gravekeeper's Tome", null, "soul_cleave",
                AbilityDescriptor.of("Soul Cleave", Activation.RIGHT_CLICK, soulCd,
                        "<gray>Cleave every foe in front for <red>" + trim(soulDmg) + " <gray>damage,",
                        "<gray>tearing their souls loose to heal you",
                        "<green>" + trim(soulSteal) + " <gray>per foe (per-swing cap <green>" + trim(soulCap) + "<gray>).",
                        "<dark_gray>The Gravekeeper's signature · any Sword style.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>any Sword style"));

        double rushDmg = Math.min(cfg.getDouble("dungeon.rpg.blade_rush.damage", 10.0), 18.0);
        long rushCd = cfg.getLong("dungeon.rpg.blade_rush.cooldown-ms", 8000);
        reg.register(tome("tome_bladerush", "Blade Rush Tome", null, "blade_rush",
                AbilityDescriptor.of("Blade Rush", Activation.RIGHT_CLICK, rushCd,
                        "<gray>Dash forward, cutting every foe you rush",
                        "<gray>through for <red>" + trim(rushDmg) + " <gray>damage.",
                        "<dark_gray>A Sword's charge, not a Dagger's blink.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>any Sword style"));

        // ---- CROSSBOW ----
        double scatterDmg = Math.min(cfg.getDouble("dungeon.rpg.scatterbolt.arrow-damage", 5.0), 18.0);
        long scatterCd = cfg.getLong("dungeon.rpg.scatterbolt.cooldown-ms", 5000);
        int scatterBolts = Math.max(1, cfg.getInt("dungeon.rpg.scatterbolt.extra-bolts", 4));
        reg.register(tome("tome_scatterbolt", "Scatterbolt Tome", null, "scatterbolt",
                AbilityDescriptor.of("Scatterbolt", Activation.CROSSBOW_SHOOT, scatterCd,
                        "<gray>A crossbow shot sprays <red>+" + scatterBolts + " <gray>extra bolts",
                        "<gray>in a cone (<red>" + trim(scatterDmg) + " <gray>damage each).",
                        "<dark_gray>A point-blank scattergun burst.",
                        "<dark_gray>Extra bolts have no effect on players."),
                "<gray>Compatible: <white>Crossbow"));

        double siegeDmg = Math.min(cfg.getDouble("dungeon.rpg.siege_bolt.arrow-damage", 14.0), 18.0);
        long siegeCd = cfg.getLong("dungeon.rpg.siege_bolt.cooldown-ms", 7000);
        reg.register(tome("tome_siege_bolt", "Siege Bolt Tome", null, "siege_bolt",
                AbilityDescriptor.of("Siege Bolt", Activation.CROSSBOW_SHOOT, siegeCd,
                        "<gray>A crossbow shot looses one heavy piercing",
                        "<gray>bolt that punches the line for <red>" + trim(siegeDmg) + " <gray>damage.",
                        "<dark_gray>An anti-line, anti-boss siege round.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Crossbow"));

        // ---- BOW ----
        double deadeyeDmg = Math.min(cfg.getDouble("dungeon.rpg.deadeye.arrow-damage", 12.0), 18.0);
        long deadeyeCd = cfg.getLong("dungeon.rpg.deadeye.cooldown-ms", 6000);
        int deadeyePierce = Math.max(0, cfg.getInt("dungeon.rpg.deadeye.pierce", 4));
        reg.register(tome("tome_piercing", "Deadeye Tome", null, "deadeye",
                AbilityDescriptor.of("Deadeye", Activation.FULL_DRAW, deadeyeCd,
                        "<gray>A fully-drawn shot looses one flat, fast bolt that",
                        "<gray>pierces a line of foes for <red>" + trim(deadeyeDmg) + " <gray>damage each",
                        "<gray>(<red>" + deadeyePierce + " <gray>pierce).",
                        "<dark_gray>A precise single-shot, not a spread.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>any Bow style"));

        double venomShotDmg = Math.min(cfg.getDouble("dungeon.rpg.venom_shot.arrow-damage", 5.0), 18.0);
        long venomShotCd = cfg.getLong("dungeon.rpg.venom_shot.cooldown-ms", 6000);
        reg.register(tome("tome_venom", "Venom Shot Tome", null, "venom_shot",
                AbilityDescriptor.of("Venom Shot", Activation.FULL_DRAW, venomShotCd,
                        "<gray>A fully-drawn shot looses a venom-tipped arrow dealing",
                        "<gray><red>" + trim(venomShotDmg) + " <gray>damage and stacking <green>Poison<gray>.",
                        "<dark_gray>Poison stacks with each hit (PvE).",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>any Bow style"));

        double venomVolleyDmg = Math.min(cfg.getDouble("dungeon.rpg.venom_volley.arrow-damage", 6.0), 18.0);
        long venomVolleyCd = cfg.getLong("dungeon.rpg.venom_volley.cooldown-ms", 35000);
        int venomVolleyExtra = Math.max(1, cfg.getInt("dungeon.rpg.venom_volley.extra-arrows", 4));
        reg.register(tome("tome_broodmother", "Venom Volley Tome", null, "venom_volley",
                AbilityDescriptor.of("Venom Volley", Activation.FULL_DRAW, venomVolleyCd,
                        "<gray>A fully-drawn release looses <red>" + venomVolleyExtra + " <gray>venom arrows",
                        "<gray>(<red>" + trim(venomVolleyDmg) + " <gray>each) that stack <green>Poison <gray>on all struck.",
                        "<dark_gray>The Broodmother's signature venom volley (PvE).",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>any Bow style"));

        // ---- TRIDENT (sneak-activated melee lunge — normal right-click still throws) ----
        double skewerDmg = Math.min(cfg.getDouble("dungeon.rpg.skewer.damage", 10.0), 18.0);
        long skewerCd = cfg.getLong("dungeon.rpg.skewer.cooldown-ms", 6000);
        reg.register(tome("tome_skewer", "Skewering Line Tome", null, "skewer",
                AbilityDescriptor.of("Skewering Line", Activation.SNEAK_RIGHT_CLICK, skewerCd,
                        "<gray>Lunge your trident forward, skewering",
                        "<gray>every foe on the line for <red>" + trim(skewerDmg) + " <gray>damage.",
                        "<dark_gray>A Trident's reach thrust. (Sneak · right-click)",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Trident"));

        double tidalDmg = Math.min(cfg.getDouble("dungeon.rpg.tidal_surge.damage", 7.0), 18.0);
        long tidalCd = cfg.getLong("dungeon.rpg.tidal_surge.cooldown-ms", 9000);
        reg.register(tome("tome_tidal_surge", "Tidal Surge Tome", null, "tidal_surge",
                AbilityDescriptor.of("Tidal Surge", Activation.SNEAK_RIGHT_CLICK, tidalCd,
                        "<gray>Send a wide wave of water rolling forward, dealing <red>" + trim(tidalDmg) + " <gray>damage",
                        "<gray>and washing forward every foe in its path.",
                        "<dark_gray>A Trident's crashing tide. (Sneak · right-click)",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Trident"));

        // ---- SHIELD (sneak-activated — normal right-click still raises the shield) ----
        long bulwarkCd = cfg.getLong("dungeon.rpg.bulwark.cooldown-ms", 12000);
        reg.register(tome("tome_bulwark", "Bulwark Tome", null, "bulwark",
                AbilityDescriptor.of("Bulwark Stance", Activation.SNEAK_RIGHT_CLICK, bulwarkCd,
                        "<gray>Brace: gain <white>Resistance <gray>+ <white>Absorption<gray>,",
                        "<gray>drawing nearby foes' aggro and slowing them.",
                        "<dark_gray>A Shield's guarding stance. (Sneak · right-click)",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Shield"));

        double bashDmg = Math.min(cfg.getDouble("dungeon.rpg.shield_bash.damage", 5.0), 18.0);
        long bashCd = cfg.getLong("dungeon.rpg.shield_bash.cooldown-ms", 9000);
        reg.register(tome("tome_shield_bash", "Shield Bash Tome", null, "shield_bash",
                AbilityDescriptor.of("Shield Bash", Activation.SNEAK_RIGHT_CLICK, bashCd,
                        "<gray>Shove and bash the foe you face for <red>" + trim(bashDmg) + " <gray>damage,",
                        "<gray>stunning it in place.",
                        "<dark_gray>A Shield's crushing bash. (Sneak · right-click)",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Shield"));

        // ---- SPEAR (reach-flavoured; normal right-click's vanilla jab is suppressed only when the ability fires) ----
        double impalerDmg = Math.min(cfg.getDouble("dungeon.rpg.impaler.damage", 14.0), 18.0);
        long impalerCd = cfg.getLong("dungeon.rpg.impaler.cooldown-ms", 7000);
        reg.register(tome("tome_impaler", "Impaler Tome", null, "impaler",
                AbilityDescriptor.of("Impaler", Activation.RIGHT_CLICK, impalerCd,
                        "<gray>Drive one long thrust down a narrow line,",
                        "<gray>impaling the foe you face for <red>" + trim(impalerDmg) + " <gray>damage.",
                        "<dark_gray>A Spear's reach - Masterwork pierces the whole line.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>any Spear"));

        double whirlGlaiveDmg = Math.min(cfg.getDouble("dungeon.rpg.whirl_glaive.damage", 7.0), 18.0);
        long whirlGlaiveCd = cfg.getLong("dungeon.rpg.whirl_glaive.cooldown-ms", 8000);
        reg.register(tome("tome_whirl_glaive", "Whirl-Glaive Tome", null, "whirl_glaive",
                AbilityDescriptor.of("Whirl-Glaive", Activation.SNEAK_RIGHT_CLICK, whirlGlaiveCd,
                        "<gray>Spin the spear in a wide sweeping arc, striking",
                        "<gray>every foe around you for <red>" + trim(whirlGlaiveDmg) + " <gray>damage.",
                        "<dark_gray>The Spear's reach makes the sweep enormous.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>any Spear"));

        double spearfallDmg = Math.min(cfg.getDouble("dungeon.rpg.spearfall.damage", 9.0), 18.0);
        long spearfallCd = cfg.getLong("dungeon.rpg.spearfall.cooldown-ms", 9000);
        reg.register(tome("tome_spearfall", "Spearfall Tome", null, "spearfall",
                AbilityDescriptor.of("Spearfall", Activation.RIGHT_CLICK, spearfallCd,
                        "<gray>Leap forward and drive the spear down,",
                        "<gray>slamming all foes on landing for <red>" + trim(spearfallDmg) + " <gray>damage.",
                        "<dark_gray>A Spear's gap-closer - Masterwork Slows on impact.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>any Spear"));

        // ---- AXE ----
        double armorShredDmg = Math.min(cfg.getDouble("dungeon.rpg.armor_shred.damage", 8.0), 18.0);
        long armorShredCd = cfg.getLong("dungeon.rpg.armor_shred.cooldown-ms", 10000);
        reg.register(tome("tome_armorshred", "Armor Shred Tome", null, "armor_shred",
                AbilityDescriptor.of("Armor Shred", Activation.RIGHT_CLICK, armorShredCd,
                        "<gray>A heavy chop that rends the armour of foes",
                        "<gray>in front for <red>" + trim(armorShredDmg) + " <gray>damage, leaving them",
                        "<gray>exposed to <white>extra damage <gray>for a short time.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Axe"));

        double whirlwindDmg = Math.min(cfg.getDouble("dungeon.rpg.whirlwind.damage", 6.0), 18.0);
        long whirlwindCd = cfg.getLong("dungeon.rpg.whirlwind.cooldown-ms", 8000);
        reg.register(tome("tome_whirlwind", "Whirlwind Tome", null, "whirlwind",
                AbilityDescriptor.of("Whirlwind", Activation.SNEAK_RIGHT_CLICK, whirlwindCd,
                        "<gray>Spin in a full circle, cleaving every foe",
                        "<gray>around you for <red>" + trim(whirlwindDmg) + " <gray>damage.",
                        "<dark_gray>Pure spin, no knock-up. Masterwork spins twice.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Axe"));

        // ---- MACE ----
        long tauntCd = cfg.getLong("dungeon.rpg.taunt.cooldown-ms", 12000);
        reg.register(tome("tome_taunt", "Taunt Tome", null, "taunt",
                AbilityDescriptor.of("Taunt", Activation.ON_SMASH, tauntCd,
                        "<gray>Your mace <white>smash <gray>forces nearby foes to",
                        "<gray>attack <white>you <gray>and shoves them back.",
                        "<dark_gray>Tank aggro control, minimal damage.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Mace"));

        double emberDmg = Math.min(cfg.getDouble("dungeon.rpg.ember_ward.pulse-damage", 3.0), 18.0);
        long emberCd = cfg.getLong("dungeon.rpg.ember_ward.cooldown-ms", 12000);
        reg.register(tome("tome_warlord", "Ember Ward Tome", null, "ember_ward",
                AbilityDescriptor.of("Ember Ward", Activation.ON_SMASH, emberCd,
                        "<gray>Your mace <white>smash <gray>erupts a retaliation aura,",
                        "<gray>pulsing <red>" + trim(emberDmg) + " <gray>ember damage to nearby foes",
                        "<gray>and warding you with brief <white>Resistance<gray>.",
                        "<dark_gray>Signature of the Ashen Warlord · no effect on players."),
                "<gray>Compatible: <white>Mace"));

        // ============================ R8 ROSTER EXPANSION (physical Tomes) ============================
        // ---- AXE ----
        double execDmg = Math.min(cfg.getDouble("dungeon.rpg.executioner.damage", 9.0), 18.0);
        double execFinish = Math.min(cfg.getDouble("dungeon.rpg.executioner.execute-damage", 18.0), 18.0);
        long execCd = cfg.getLong("dungeon.rpg.executioner.cooldown-ms", 8000);
        int execPct = (int) Math.round(clamp01(cfg.getDouble("dungeon.rpg.executioner.execute-threshold", 0.35)) * 100);
        reg.register(tome("tome_executioner", "Executioner's Tome", null, "executioner",
                AbilityDescriptor.of("Executioner's Chop", Activation.RIGHT_CLICK, execCd,
                        "<gray>A committed chop on the foe you face for <red>" + trim(execDmg) + " <gray>damage,",
                        "<gray><red>" + trim(execFinish) + " <gray>against a foe below <red>" + execPct + "% <gray>health. A kill refunds the cooldown.",
                        "<dark_gray>The axe's finisher, not another cleave.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Axe"));

        double reaveDmg = Math.min(cfg.getDouble("dungeon.rpg.reaving_charge.damage", 10.0), 18.0);
        long reaveCd = cfg.getLong("dungeon.rpg.reaving_charge.cooldown-ms", 9000);
        reg.register(tome("tome_reaving_charge", "Reaving Charge Tome", null, "reaving_charge",
                AbilityDescriptor.of("Reaving Charge", Activation.RIGHT_CLICK, reaveCd,
                        "<gray>Charge forward, reaping every foe you rush",
                        "<gray>through for <red>" + trim(reaveDmg) + " <gray>damage and shoving them aside.",
                        "<dark_gray>The axe's gap-closer.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Axe"));

        long warcryCd = cfg.getLong("dungeon.rpg.warcry.cooldown-ms", 16000);
        reg.register(tome("tome_warcry", "Warcry Tome", null, "warcry",
                AbilityDescriptor.of("Warcry", Activation.SNEAK_RIGHT_CLICK, warcryCd,
                        "<gray>A rallying shout: gain <white>Strength <gray>+ <white>Resistance<gray>,",
                        "<gray>while nearby foes are cowed with <white>Weakness<gray>.",
                        "<dark_gray>No damage, a momentum swing.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Axe"));

        // ---- SPEAR ----
        long spearWallCd = cfg.getLong("dungeon.rpg.spear_wall.cooldown-ms", 11000);
        reg.register(tome("tome_spear_wall", "Spear Wall Tome", null, "spear_wall",
                AbilityDescriptor.of("Spear Wall", Activation.SNEAK_RIGHT_CLICK, spearWallCd,
                        "<gray>Brace the spear: gain <white>Resistance <gray>and repel",
                        "<gray>every foe in front, shoving and <white>Slowing <gray>them.",
                        "<dark_gray>Keep them at bay, no damage.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>any Spear"));

        double pinDmg = Math.min(cfg.getDouble("dungeon.rpg.pinning_thrust.damage", 8.0), 18.0);
        long pinCd = cfg.getLong("dungeon.rpg.pinning_thrust.cooldown-ms", 8000);
        reg.register(tome("tome_pinning_thrust", "Pinning Thrust Tome", null, "pinning_thrust",
                AbilityDescriptor.of("Pinning Thrust", Activation.RIGHT_CLICK, pinCd,
                        "<gray>Thrust to <red>" + trim(pinDmg) + " <gray>damage and <white>pin <gray>the foe",
                        "<gray>you face in place (a brief root).",
                        "<dark_gray>The spear's lockdown - hold an elite still.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>any Spear"));

        double flurryDmg = Math.min(cfg.getDouble("dungeon.rpg.spear_flurry.damage-per-jab", 4.0), 18.0);
        int flurryJabs = Math.max(1, cfg.getInt("dungeon.rpg.spear_flurry.jabs", 3));
        long flurryCd = cfg.getLong("dungeon.rpg.spear_flurry.cooldown-ms", 8000);
        reg.register(tome("tome_spear_flurry", "Flurry Tome", null, "spear_flurry",
                AbilityDescriptor.of("Flurry of Thrusts", Activation.RIGHT_CLICK, flurryCd,
                        "<gray>Loose <red>" + flurryJabs + " <gray>rapid jabs down the line,",
                        "<gray>each striking the front for <red>" + trim(flurryDmg) + " <gray>damage.",
                        "<dark_gray>The spear's fencing combo.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>any Spear"));

        // ---- MACE ----
        long crashCd = cfg.getLong("dungeon.rpg.crashing_leap.cooldown-ms", 9000);
        reg.register(tome("tome_crashing_leap", "Crashing Leap Tome", null, "crashing_leap",
                AbilityDescriptor.of("Crashing Leap", Activation.SNEAK_RIGHT_CLICK, crashCd,
                        "<gray>Launch up and forward so you can come down",
                        "<gray>in a real <white>smash attack<gray> on demand.",
                        "<dark_gray>Sets up the mace's own mechanic, no damage itself.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Mace"));

        double pulvDmg = Math.min(cfg.getDouble("dungeon.rpg.pulverize.damage", 12.0), 18.0);
        long pulvCd = cfg.getLong("dungeon.rpg.pulverize.cooldown-ms", 8000);
        reg.register(tome("tome_pulverize", "Pulverize Tome", null, "pulverize",
                AbilityDescriptor.of("Pulverize", Activation.RIGHT_CLICK, pulvCd,
                        "<gray>A heavy overhead crush on the foe you face for",
                        "<gray><red>" + trim(pulvDmg) + " <gray>damage, stunning it. No fall needed.",
                        "<dark_gray>The mace's on-demand single-target nuke.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Mace"));

        long guardSmashCd = cfg.getLong("dungeon.rpg.guardian_smash.cooldown-ms", 12000);
        reg.register(tome("tome_guardian_smash", "Guardian Smash Tome", null, "guardian_smash",
                AbilityDescriptor.of("Guardian Smash", Activation.ON_SMASH, guardSmashCd,
                        "<gray>Your mace <white>smash <gray>hardens you: a wall of",
                        "<gray><white>Absorption <gray>hearts + brief <white>Resistance<gray>.",
                        "<dark_gray>Dive in and come up shielded, no extra damage.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Mace"));

        // ---- CROSSBOW ----
        double toxicDmg = Math.min(cfg.getDouble("dungeon.rpg.toxic_quarrel.arrow-damage", 6.0), 18.0);
        long toxicCd = cfg.getLong("dungeon.rpg.toxic_quarrel.cooldown-ms", 6000);
        reg.register(tome("tome_toxic_quarrel", "Toxic Quarrel Tome", null, "toxic_quarrel",
                AbilityDescriptor.of("Toxic Quarrel", Activation.CROSSBOW_SHOOT, toxicCd,
                        "<gray>A crossbow shot looses a venom quarrel dealing",
                        "<gray><red>" + trim(toxicDmg) + " <gray>damage and stacking <green>Poison<gray>.",
                        "<dark_gray>The crossbow's attrition round (PvE).",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Crossbow"));

        double tangleDmg = Math.min(cfg.getDouble("dungeon.rpg.tanglebolt.damage", 4.0), 18.0);
        long tangleCd = cfg.getLong("dungeon.rpg.tanglebolt.cooldown-ms", 8000);
        reg.register(tome("tome_tanglebolt", "Tanglebolt Tome", null, "tanglebolt",
                AbilityDescriptor.of("Tanglebolt", Activation.CROSSBOW_SHOOT, tangleCd,
                        "<gray>A net-bolt down the aim line <white>ensnares <gray>the foe it",
                        "<gray>strikes for <red>" + trim(tangleDmg) + " <gray>damage and a brief root.",
                        "<dark_gray>The crossbow's lockdown from range.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Crossbow"));

        double cullDmg = Math.min(cfg.getDouble("dungeon.rpg.culling_bolt.damage", 8.0), 18.0);
        double cullFinish = Math.min(cfg.getDouble("dungeon.rpg.culling_bolt.execute-damage", 18.0), 18.0);
        long cullCd = cfg.getLong("dungeon.rpg.culling_bolt.cooldown-ms", 7000);
        int cullPct = (int) Math.round(clamp01(cfg.getDouble("dungeon.rpg.culling_bolt.execute-threshold", 0.35)) * 100);
        reg.register(tome("tome_culling_bolt", "Culling Bolt Tome", null, "culling_bolt",
                AbilityDescriptor.of("Culling Bolt", Activation.CROSSBOW_SHOOT, cullCd,
                        "<gray>One aimed shot for <red>" + trim(cullDmg) + " <gray>damage,",
                        "<gray><red>" + trim(cullFinish) + " <gray>against a foe below <red>" + cullPct + "% <gray>health. A kill refunds the cooldown.",
                        "<dark_gray>The crossbow's precision execute.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Crossbow"));

        // ---- TRIDENT ----
        double harpoonDmg = Math.min(cfg.getDouble("dungeon.rpg.harpoon.damage", 5.0), 18.0);
        long harpoonCd = cfg.getLong("dungeon.rpg.harpoon.cooldown-ms", 7000);
        reg.register(tome("tome_harpoon", "Harpoon Tome", null, "harpoon",
                AbilityDescriptor.of("Harpoon", Activation.SNEAK_RIGHT_CLICK, harpoonCd,
                        "<gray>Hook the foe you face for <red>" + trim(harpoonDmg) + " <gray>damage",
                        "<gray>and <white>reel it in <gray>toward you.",
                        "<dark_gray>The trident's reposition tool. (Sneak · right-click)",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Trident"));

        double maelDmg = Math.min(cfg.getDouble("dungeon.rpg.maelstrom.damage", 5.0), 18.0);
        long maelCd = cfg.getLong("dungeon.rpg.maelstrom.cooldown-ms", 10000);
        reg.register(tome("tome_maelstrom", "Maelstrom Tome", null, "maelstrom",
                AbilityDescriptor.of("Maelstrom", Activation.SNEAK_RIGHT_CLICK, maelCd,
                        "<gray>A vortex drags nearby foes <white>inward <gray>for <red>" + trim(maelDmg),
                        "<gray>damage and briefly <white>Slows <gray>them - gathers the pack.",
                        "<dark_gray>The inverse of Tidal Surge. (Sneak · right-click)",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Trident"));

        long tidalDashCd = cfg.getLong("dungeon.rpg.tidal_dash.cooldown-ms", 8000);
        reg.register(tome("tome_tidal_dash", "Tidal Dash Tome", null, "tidal_dash",
                AbilityDescriptor.of("Tidal Dash", Activation.SNEAK_RIGHT_CLICK, tidalDashCd,
                        "<gray>Surge forward on a wave, a gap-closer that works",
                        "<gray><white>anywhere<gray> (not water-gated like Riptide).",
                        "<dark_gray>The trident's mobility. (Sneak · right-click)",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Trident"));

        // ---- SHIELD ----
        double chargeDmg = Math.min(cfg.getDouble("dungeon.rpg.shield_charge.damage", 4.0), 18.0);
        long chargeCd = cfg.getLong("dungeon.rpg.shield_charge.cooldown-ms", 9000);
        reg.register(tome("tome_shield_charge", "Shield Charge Tome", null, "shield_charge",
                AbilityDescriptor.of("Shield Charge", Activation.SNEAK_RIGHT_CLICK, chargeCd,
                        "<gray>Barrel forward, plowing foes in your path for",
                        "<gray><red>" + trim(chargeDmg) + " <gray>damage, knocking them back and stunning them.",
                        "<dark_gray>The tank's engage. (Sneak · right-click)",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Shield"));

        double slamDmg2 = Math.min(cfg.getDouble("dungeon.rpg.shield_slam.damage", 4.0), 18.0);
        long slamCd2 = cfg.getLong("dungeon.rpg.shield_slam.cooldown-ms", 10000);
        reg.register(tome("tome_shield_slam", "Shield Slam Tome", null, "shield_slam",
                AbilityDescriptor.of("Shield Slam", Activation.SNEAK_RIGHT_CLICK, slamCd2,
                        "<gray>Slam the ground: knock back and stun <white>all <gray>nearby",
                        "<gray>foes for <red>" + trim(slamDmg2) + " <gray>damage.",
                        "<dark_gray>AoE control, the party's breather. (Sneak · right-click)",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Shield"));

        long lastStandCd = cfg.getLong("dungeon.rpg.last_stand.cooldown-ms", 40000);
        reg.register(tome("tome_last_stand", "Last Stand Tome", null, "last_stand",
                AbilityDescriptor.of("Last Stand", Activation.SNEAK_RIGHT_CLICK, lastStandCd,
                        "<gray>Brace for a desperate hold: strong <white>Resistance<gray>,",
                        "<gray>a wall of <white>Absorption<gray>, and <white>Regeneration<gray>.",
                        "<dark_gray>The panic button - no aggro, no damage.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>Shield"));

        // ---- BOW ----
        long windrushCd = cfg.getLong("dungeon.rpg.windrush.cooldown-ms", 7000);
        reg.register(tome("tome_windrush", "Windrush Tome", null, "windrush",
                AbilityDescriptor.of("Windrush", Activation.FULL_DRAW, windrushCd,
                        "<gray>A fully-drawn shot rides a gust that launches you",
                        "<gray><white>backward<gray>, a kiting hop off the shot.",
                        "<dark_gray>The archer's mobility, no damage itself.",
                        "<dark_gray>Has no effect on players."),
                "<gray>Compatible: <white>any Bow style"));
    }

    private static CustomItemDef tome(String id, String name, String model, String abilityId, AbilityDescriptor desc,
                                      String flavor) {
        ItemPresentation pres = ItemPresentation.of(StatBlock.empty(), List.of(desc), flavor, "TOME", true);
        return new CustomItemDef(id, Material.ENCHANTED_BOOK, name, model, null, null, null, null,
                pres, abilityId);
    }

    private static String trim(double v) {
        return v == Math.floor(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : Math.min(v, 1.0);
    }
}
