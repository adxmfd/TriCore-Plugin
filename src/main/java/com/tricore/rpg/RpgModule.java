package com.tricore.rpg;

import com.tricore.item.CustomItemFactory;
import com.tricore.item.CustomItemRegistry;
import com.tricore.item.ItemKeys;
import com.tricore.rpg.ability.AbilityCooldownService;
import com.tricore.rpg.ability.AbilityRegistry;
import com.tricore.rpg.combat.BackstabListener;
import com.tricore.rpg.combat.RpgDamageListener;
import com.tricore.rpg.combat.WatchdogBridge;
import com.tricore.rpg.enchant.EnhancedEnchantService;
import com.tricore.rpg.enchant.GrindstoneGuardListener;
import com.tricore.rpg.feedback.CombatFeedback;
import com.tricore.rpg.feedback.DamageIndicatorListener;
import com.tricore.rpg.feedback.DamageIndicatorService;
import com.tricore.rpg.guard.GuardManager;
import com.tricore.rpg.guard.SummoningRingItem;
import com.tricore.rpg.guard.SummoningRingListener;
import com.tricore.rpg.hud.RpgActionBar;
import com.tricore.rpg.socket.RuneCommand;
import com.tricore.rpg.socket.RuneEffectService;
import com.tricore.rpg.socket.RuneHud;
import com.tricore.rpg.socket.SocketBridgeImpl;
import com.tricore.rpg.socket.SocketService;
import com.tricore.rpg.socket.StoneCombatListener;
import com.tricore.rpg.socket.StoneEffectService;
import com.tricore.rpg.style.ManagedItemRefreshListener;
import com.tricore.rpg.style.WeaponStyleAdminCommand;
import com.tricore.rpg.style.WeaponStyleService;
import com.tricore.rpg.tome.AnvilTomeListener;
import com.tricore.rpg.tome.CanonBossUniques;
import com.tricore.rpg.tome.CanonTomes;
import com.tricore.rpg.tome.SmithingTierListener;
import com.tricore.rpg.tome.SmithingTierRecipes;
import com.tricore.rpg.tome.SmithingTierService;
import com.tricore.rpg.tome.TomeAdminCommand;
import com.tricore.rpg.tome.TomeService;
import com.tricore.rpg.vfx.AbilityVfxService;
import com.tricore.rpg.weapon.BowAbilityListener;
import com.tricore.rpg.weapon.CrossbowAbilityListener;
import com.tricore.rpg.weapon.MaceSmashListener;
import com.tricore.rpg.weapon.WeaponInteractionListener;
import com.tricore.watchdog.WatchdogManager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The RPG combat module (R1 de-rarity + R2 tome dispatch). Constructed only when {@code modules.dungeon} is on;
 * consumes the Phase-1 {@link CustomItemRegistry}. It registers the ability catalog + physical Tomes
 * ({@link CanonTomes}), the ability-keyed dispatcher ({@link WeaponInteractionListener}) and the contextual bow
 * path ({@link BowAbilityListener}), the damage/indicator listeners, and the {@code /tome} dev surface.
 *
 * <p><b>Redesign:</b> there are no custom replacement weapons or their recipes anymore — abilities live in Tomes
 * that graft onto the player's own vanilla gear, dispatched by {@code ability_id}. Cooldowns/windows are RAM;
 * anti-cheat is consulted only through {@link WatchdogBridge}.
 */
public final class RpgModule {

    private final JavaPlugin plugin;
    private final CustomItemRegistry registry;
    private final AbilityCooldownService cooldowns = new AbilityCooldownService();
    private final AbilityRegistry abilities = new AbilityRegistry();
    private final WatchdogBridge watchdogBridge;
    private final RpgActionBar actionBar = new RpgActionBar();
    private final CombatFeedback feedback = new CombatFeedback(actionBar);
    private final DamageIndicatorService indicators;
    private final AbilityVfxService vfx;
    private WeaponStyleService styleService;
    private TomeService tomeService;
    private GuardManager guardManager;
    private StoneEffectService stoneService;   // R8: worn-set Stone recompute + shared ticker
    private RuneEffectService runeEffects;      // R8: Armor Rune proc engine
    private RuneHud runeHud;                    // R8: rune boss-bar HUD

    public RpgModule(JavaPlugin plugin, CustomItemRegistry registry, WatchdogManager watchdog) {
        this.plugin = plugin;
        this.registry = registry;
        this.watchdogBridge = new WatchdogBridge(watchdog);
        this.indicators = new DamageIndicatorService(plugin);
        this.vfx = new AbilityVfxService(plugin);
    }

    public void enable() {
        CustomItemFactory factory = registry.factory();
        ItemKeys keys = factory.keys();

        CanonTomes.registerAll(registry, abilities, keys, plugin.getConfig());
        CanonBossUniques.registerAll(registry, abilities, keys, plugin.getConfig()); // R5: 3 martial Boss Unique weapons
        com.tricore.item.CanonItems.registerSockets(registry); // R8: physical rune_*/stone_* socket items
        indicators.setLifespanTicks(plugin.getConfig().getLong("dungeon.rpg.damage-indicator-lifespan-ticks", 18));
        styleService = new WeaponStyleService(plugin, keys, abilities, registry);
        styleService.setSocketBridge(new SocketBridgeImpl()); // R8: fold armor Rune/Stone lore into the shared pipeline
        factory.setStyledMintRefresh(styleService::refresh);  // R8: Boss Uniques get styled attributes + lore at mint
        tomeService = new TomeService(keys, abilities, registry, styleService);
        SmithingTierService tierService = new SmithingTierService(keys, factory, styleService);
        EnhancedEnchantService enchantService = new EnhancedEnchantService(keys, factory, styleService); // R4
        SocketService socketService = new SocketService(keys, registry, styleService);                   // R8

        // Weapon-test admin tool (catalog GUI + /weapontest) — builds every archetype × style × tome × tier.
        var forge = new com.tricore.rpg.testkit.WeaponForge(keys, styleService, tomeService, abilities, registry);
        var wtCmd = plugin.getCommand("weapontest");
        if (wtCmd != null) {
            var wt = new com.tricore.rpg.testkit.WeaponTestCommand(forge);
            wtCmd.setExecutor(wt);
            wtCmd.setTabCompleter(wt);
        }

        PluginManager pm = plugin.getServer().getPluginManager();
        pm.registerEvents(new WeaponInteractionListener(plugin, factory, abilities, cooldowns, watchdogBridge, feedback, styleService, vfx), plugin);
        pm.registerEvents(new BowAbilityListener(plugin, factory, abilities, cooldowns, watchdogBridge, feedback, styleService, vfx), plugin);
        pm.registerEvents(new MaceSmashListener(plugin, factory, abilities, cooldowns, watchdogBridge, feedback, styleService, vfx), plugin); // MACE tomes fire on a real smash
        pm.registerEvents(new CrossbowAbilityListener(plugin, factory, keys, abilities, cooldowns, watchdogBridge, feedback, styleService, vfx), plugin); // CROSSBOW tomes fire on a released bolt (R5)
        pm.registerEvents(new RpgDamageListener(plugin, keys, abilities), plugin);
        pm.registerEvents(new BackstabListener(plugin, styleService, watchdogBridge), plugin); // Dagger inherent Backstab (R3)
        pm.registerEvents(new DamageIndicatorListener(plugin, keys, watchdogBridge, indicators, abilities), plugin);
        // ANVIL = the survival Tome application + R4 Enchantment-Upgrade + R8 Rune/Stone socket + the anti-clamp guard.
        pm.registerEvents(new AnvilTomeListener(plugin, tomeService, enchantService, socketService), plugin);
        pm.registerEvents(new GrindstoneGuardListener(keys), plugin);          // R4: never grind off an enhanced level
        pm.registerEvents(new SmithingTierListener(tierService), plugin);      // SMITHING TABLE = tier upgrades (R3)
        // Register the tier upgrades as real SmithingTransformRecipes so the vanilla Smithing Table GUI ACCEPTS the
        // Netherite base + tier material into its slots (R4 feel-check fix — a listener alone can't; the slots are
        // gated by registered recipes). The listener above still owns the meta-preserving result + atomic take.
        SmithingTierRecipes.register(plugin, registry, factory);
        // Re-derive a managed weapon after vanilla enchant/anvil/grindstone/smithing ops (keeps attributes + the
        // compact enchant block correct after a Diamond→Netherite upgrade or a table enchant — R3 review fixes).
        pm.registerEvents(new ManagedItemRefreshListener(plugin, styleService, keys), plugin);

        // R5 Boss Unique #6: the Summoning Ring + Soul Guard (isolated owner-keyed guard system, PvE-only, gated by
        // modules.dungeon; obtain via /tricore item give bossunique_summoning_ring). reconcile() on disable → no orphans.
        SummoningRingItem.register(registry, plugin.getConfig());
        guardManager = new GuardManager(plugin, keys, feedback);
        pm.registerEvents(guardManager, plugin);
        pm.registerEvents(new SummoningRingListener(factory, guardManager), plugin);

        // R8 Armor Rune + Stone socket systems (com.tricore.rpg.socket). Stones: worn-set recompute → hard-capped
        // player attributes + a combat listener for the non-attribute ones; Runes: PvE-only, re-entrancy-guarded
        // threshold procs + a boss-bar HUD. One shared ticker (in StoneEffectService) drives the Ability-Stone
        // cooldown recovery, the rune PASSIVE effects, and the HUD refresh — no per-player schedulers.
        runeHud = new RuneHud(keys);
        runeEffects = new RuneEffectService(plugin, keys, watchdogBridge);
        stoneService = new StoneEffectService(plugin, keys, cooldowns, abilities);
        stoneService.setRuneHooks(runeEffects, runeHud);
        pm.registerEvents(stoneService, plugin);
        pm.registerEvents(new StoneCombatListener(plugin, stoneService), plugin);
        pm.registerEvents(runeEffects, plugin);
        stoneService.start();
        var runeCmd = plugin.getCommand("rune");
        if (runeCmd != null) {
            RuneCommand exec = new RuneCommand(registry, keys, socketService, runeHud);
            runeCmd.setExecutor(exec);
            runeCmd.setTabCompleter(exec);
        }

        pm.registerEvents(new Listener() {
            @EventHandler
            public void onQuit(PlayerQuitEvent e) {
                // Free only ready cooldowns; keep active ones so relogging can't refund a cooldown (R8 exploit fix,
                // consistent with rune proc cooldowns which now persist across a relog too).
                cooldowns.clearExpired(e.getPlayer().getUniqueId());
            }
        }, plugin);

        var tomeCmd = plugin.getCommand("tome");
        if (tomeCmd != null) {
            TomeAdminCommand exec = new TomeAdminCommand(registry, tomeService);
            tomeCmd.setExecutor(exec);
            tomeCmd.setTabCompleter(exec);
        }
        var styleCmd = plugin.getCommand("wstyle");
        if (styleCmd != null) {
            WeaponStyleAdminCommand exec = new WeaponStyleAdminCommand(styleService);
            styleCmd.setExecutor(exec);
            styleCmd.setTabCompleter(exec);
        }

        plugin.getLogger().info("RPG combat module enabled (R1+R2+R2.7+R3+R4): ability-keyed dispatcher + "
                + abilities.size() + " Tome abilities across SWORD/BOW/MACE families + Weapon Styles (attribute cadence "
                + "+ reach) + Dagger Backstab + post-Netherite tiers (Smithing, weapons+armor) + per-Tome tier "
                + "improvements + enhanced vanilla enchantments (anvil, tier-gated) + compact enchant tooltips + "
                + "centralized VFX.");
    }

    /** Re-registers tomes/abilities (so lore reflects current config) + refreshes indicator lifespan. */
    public void reload() {
        CanonTomes.registerAll(registry, abilities, factory().keys(), plugin.getConfig());
        CanonBossUniques.registerAll(registry, abilities, factory().keys(), plugin.getConfig()); // R5
        com.tricore.item.CanonItems.registerSockets(registry); // R8: idempotent re-register of rune_*/stone_* defs
        SummoningRingItem.register(registry, plugin.getConfig()); // R5: refresh ring lore from config
        indicators.setLifespanTicks(plugin.getConfig().getLong("dungeon.rpg.damage-indicator-lifespan-ticks", 18));
    }

    public void disable() {
        cooldowns.clearAll();
        indicators.clearAll(); // remove any floating damage numbers still in the world
        if (guardManager != null) guardManager.reconcile(); // despawn ALL Soul Guards — never leave an orphan (R5)
        if (stoneService != null) stoneService.disable();   // strip all keyed Stone modifiers + stop the shared ticker (R8)
        if (runeEffects != null) runeEffects.disable();     // drop transient rune proc cooldowns (R8)
        if (runeHud != null) runeHud.clearAll();            // hide every rune boss bar (R8)
    }

    private CustomItemFactory factory() {
        return registry.factory();
    }
}
